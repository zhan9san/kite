import { randomUUID } from "node:crypto";
import type {
  CanUseTool,
  Options,
  PermissionResult,
  PermissionUpdate,
  Query,
  SDKUserMessage,
  SessionMessage,
} from "@anthropic-ai/claude-agent-sdk";
import type { Log } from "./log.ts";
import type { Pictures } from "./pictures.ts";
import type { Ask, AskAnswer, EventBody, Question, Status } from "./protocol.ts";
import { toolDetail, toolTitle, Transcript } from "./transcript.ts";

export type QueryFn = (params: { prompt: AsyncIterable<SDKUserMessage>; options: Options }) => Query;

export interface SessionDeps {
  query: QueryFn;
  /** Options shared by every session: Claude Code's path, settings, environment. */
  baseOptions: () => Options;
  history: (id: string, cwd: string) => Promise<SessionMessage[]>;
  log: Log;
  approvals: Log;
  /** Pictures of every session. */
  pictures: Pictures;
  /** Called when the status changes. */
  changed: (session: Session) => void;
}

export type Subscriber = (session: string, seq: number, body: EventBody) => void;

/** How many recent transcript entries the phone gets when it opens a session. */
export const HISTORY_ENTRIES = 300;
/** How many events are kept for a phone that reconnects. */
export const RING_SIZE = 2000;

/** An input stream for query() that stays open until ended. */
export class InputQueue implements AsyncIterable<SDKUserMessage> {
  private readonly queue: SDKUserMessage[] = [];
  private wake: (() => void) | undefined;
  private ended = false;

  push(message: SDKUserMessage): void {
    this.queue.push(message);
    this.wake?.();
  }

  end(): void {
    this.ended = true;
    this.wake?.();
  }

  async *[Symbol.asyncIterator](): AsyncIterator<SDKUserMessage> {
    while (true) {
      const next = this.queue.shift();
      if (next) {
        yield next;
        continue;
      }
      if (this.ended) return;
      await new Promise<void>((resolve) => (this.wake = resolve));
      this.wake = undefined;
    }
  }
}

/** The label for an "always allow" button, from Claude Code's suggested permission updates. */
export function alwaysLabel(suggestions: PermissionUpdate[] | undefined): string | undefined {
  const first = suggestions?.[0];
  if (!first) return undefined;
  switch (first.type) {
    case "addRules":
    case "replaceRules":
      if (first.behavior !== "allow") return undefined;
      return `Always allow ${first.rules.map((r) => (r.ruleContent ? `${r.toolName}(${r.ruleContent})` : r.toolName)).join(", ")}`;
    case "setMode":
      return first.mode === "acceptEdits" ? "Allow all edits this session" : `Allow and switch to ${first.mode}`;
    case "addDirectories":
      return `Always allow ${first.directories.join(", ")}`;
    default:
      return "Always allow";
  }
}

export function buildAsk(
  tool: string,
  input: Record<string, unknown>,
  options: { toolUseID: string; title?: string; decisionReason?: string; suggestions?: PermissionUpdate[]; autoModeUnchecked?: true },
): Ask {
  const questions = tool === "AskUserQuestion" && Array.isArray(input.questions) ? (input.questions as Question[]) : undefined;
  const reasons = [options.decisionReason, options.autoModeUnchecked ? "Auto mode could not check this call." : undefined];
  const reason = reasons.filter(Boolean).join(" ") || undefined;
  return {
    id: options.toolUseID,
    kind: questions ? "question" : "permission",
    tool,
    title: questions ? "Claude has a question" : (options.title ?? toolTitle(tool, input)),
    detail: questions ? "" : toolDetail(tool, input),
    reason,
    always: questions ? undefined : alwaysLabel(options.suggestions),
    questions: questions?.map((q) => ({
      question: q.question,
      header: q.header,
      multiSelect: q.multiSelect === true,
      options: (q.options ?? []).map((o) => ({ label: o.label, description: o.description })),
    })),
  };
}

export function toPermissionResult(
  answer: AskAnswer | "aborted",
  input: Record<string, unknown>,
  suggestions: PermissionUpdate[] | undefined,
): PermissionResult {
  if (answer === "aborted") return { behavior: "deny", message: "The turn was stopped." };
  if (answer.decision === "deny") return { behavior: "deny", message: "The user denied this from the Kite app." };
  if (answer.answers) return { behavior: "allow", updatedInput: { ...input, answers: answer.answers } };
  if (answer.decision === "always" && suggestions?.length) {
    return { behavior: "allow", updatedInput: input, updatedPermissions: suggestions };
  }
  return { behavior: "allow", updatedInput: input };
}

interface PendingAsk {
  ask: Ask;
  resolve: (answer: AskAnswer | "aborted") => void;
}

/** One Claude Code session: its chat, its open query() if any, and the phones watching it. */
export class Session {
  readonly id: string;
  readonly cwd: string;
  readonly transcript: Transcript;
  title: string;
  /** On disk already, so the next query resumes it. */
  started: boolean;
  running = false;
  seq = 0;
  lastActivity = Date.now();
  truncated = false;
  readonly subscribers = new Set<Subscriber>();
  private readonly deps: SessionDeps;
  private readonly asks = new Map<string, PendingAsk>();
  private readonly ring: { seq: number; body: EventBody }[] = [];
  private query: Query | undefined;
  private input: InputQueue | undefined;
  private history: Promise<void> | undefined;
  private rereading: Promise<Map<string, Buffer>> | undefined;

  constructor(deps: SessionDeps, id: string, cwd: string, title: string, started: boolean) {
    this.deps = deps;
    this.id = id;
    this.transcript = new Transcript((picture, data) => deps.pictures.put(id, picture, data));
    this.cwd = cwd;
    this.title = title;
    this.started = started;
    // A new session has no history on disk; everything arrives live.
    if (!started) this.history = Promise.resolve();
  }

  get status(): Status {
    if (this.asks.size > 0) return "waiting";
    return this.running ? "running" : "idle";
  }

  get open(): boolean {
    return this.query !== undefined;
  }

  get pendingAsks(): Ask[] {
    return [...this.asks.values()].map((p) => p.ask);
  }

  /** Loads the transcript from disk once; later calls wait for the same load. */
  loadHistory(): Promise<void> {
    this.history ??= this.deps.history(this.id, this.cwd).then((entries) => {
      this.truncated = entries.length > HISTORY_ENTRIES;
      this.transcript.loadHistory(entries.slice(-HISTORY_ENTRIES));
    });
    return this.history;
  }

  /** A picture's bytes: from memory, or from the transcript when they are no longer kept. */
  async picture(id: string): Promise<Buffer> {
    const kept = this.deps.pictures.get(this.id, id);
    if (kept) return kept;
    // Several pictures asked for at once share one read.
    this.rereading ??= this.deps
      .history(this.id, this.cwd)
      .then((entries) => {
        const found = new Map<string, Buffer>();
        new Transcript((picture, data) => found.set(picture, data)).loadHistory(entries);
        return found;
      })
      .finally(() => (this.rereading = undefined));
    const data = (await this.rereading).get(id);
    if (!data) throw new Error("that picture is no longer on this computer");
    this.deps.pictures.put(this.id, id, data);
    return data;
  }

  /** Events after `after`, or undefined when they are no longer kept. */
  since(after: number): { seq: number; body: EventBody }[] | undefined {
    if (after >= this.seq) return [];
    const first = this.ring[0];
    if (!first || first.seq > after + 1) return undefined;
    return this.ring.filter((e) => e.seq > after);
  }

  send(text: string): void {
    this.lastActivity = Date.now();
    const uuid = randomUUID();
    this.emit(this.transcript.put({ kind: "user", id: uuid, text }));
    this.ensureQuery();
    this.input!.push({ type: "user", message: { role: "user", content: text }, parent_tool_use_id: null, uuid } as SDKUserMessage);
    this.setRunning(true);
  }

  async interrupt(): Promise<void> {
    if (!this.query) return;
    for (const pending of this.asks.values()) pending.resolve("aborted");
    this.transcript.stopRequested = true;
    await this.query.interrupt();
  }

  answer(id: string, answer: AskAnswer, device: string): boolean {
    const pending = this.asks.get(id);
    if (!pending) return false;
    const label = pending.ask.kind === "question" ? "answered" : answer.decision;
    this.deps.approvals.info(`${device} ${this.id.slice(0, 8)} ${pending.ask.tool} ${label} ${pending.ask.title.replace(/\s+/g, " ")}`);
    pending.resolve(answer);
    return true;
  }

  /** Ends the query; the next send resumes the session. */
  close(): void {
    for (const pending of this.asks.values()) pending.resolve("aborted");
    this.input?.end();
    this.query?.close();
    this.query = undefined;
    this.input = undefined;
    this.setRunning(false);
  }

  emit(body: EventBody): void {
    this.seq += 1;
    this.ring.push({ seq: this.seq, body });
    if (this.ring.length > RING_SIZE) this.ring.splice(0, this.ring.length - RING_SIZE);
    for (const subscriber of this.subscribers) subscriber(this.id, this.seq, body);
  }

  private setRunning(running: boolean): void {
    const before = this.status;
    this.running = running;
    this.afterChange(before);
  }

  private afterChange(before: Status): void {
    if (this.status === before) return;
    this.emit({ kind: "status", status: this.status });
    this.deps.changed(this);
  }

  private ensureQuery(): void {
    if (this.query) return;
    const input = new InputQueue();
    const options: Options = {
      ...this.deps.baseOptions(),
      cwd: this.cwd,
      canUseTool: this.canUseTool,
    };
    if (this.started) options.resume = this.id;
    else options.sessionId = this.id;
    this.started = true;
    this.input = input;
    this.query = this.deps.query({ prompt: input, options });
    void this.consume(this.query);
  }

  private async consume(query: Query): Promise<void> {
    try {
      for await (const message of query) {
        this.lastActivity = Date.now();
        const m = message as unknown as Record<string, unknown>;
        if (m.type === "result") {
          for (const body of this.transcript.apply(m)) this.emit(body);
          this.setRunning(false);
          continue;
        }
        if (!this.running && (m.type === "stream_event" || m.type === "assistant" || (m.type === "system" && m.subtype === "init"))) {
          this.setRunning(true);
        }
        for (const body of this.transcript.apply(m)) this.emit(body);
      }
    } catch (error) {
      if (this.query === query) {
        this.deps.log.error(`session ${this.id.slice(0, 8)} stopped`, error);
        const text = error instanceof Error ? error.message : String(error);
        this.emit(this.transcript.put({ kind: "notice", id: `error:${randomUUID()}`, text: `Claude Code stopped: ${text}`, level: "error" }));
      }
    } finally {
      if (this.query === query) {
        for (const pending of this.asks.values()) pending.resolve("aborted");
        this.query = undefined;
        this.input = undefined;
        if (this.transcript.draft !== null) {
          this.transcript.draft = null;
          this.emit({ kind: "draft", text: null });
        }
        this.setRunning(false);
      }
    }
  }

  private readonly canUseTool: CanUseTool = async (tool, input, options) => {
    const ask = buildAsk(tool, input, options);
    const answer = await new Promise<AskAnswer | "aborted">((resolve) => {
      const before = this.status;
      const done = (value: AskAnswer | "aborted") => {
        if (!this.asks.has(ask.id)) return;
        const prior = this.status;
        this.asks.delete(ask.id);
        this.emit({ kind: "ask-done", id: ask.id });
        this.afterChange(prior);
        resolve(value);
      };
      this.asks.set(ask.id, { ask, resolve: done });
      this.emit({ kind: "ask", ask });
      this.afterChange(before);
      options.signal.addEventListener("abort", () => done("aborted"), { once: true });
    });
    this.lastActivity = Date.now();
    return toPermissionResult(answer, input, options.suggestions);
  };
}
