import { pictureOf } from "./pictures.ts";
import type { EventBody, Item, Picture } from "./protocol.ts";

/** Longest tool output or detail kept for the phone. */
export const MAX_OUTPUT = 4000;

export function clip(text: string, max = MAX_OUTPUT): string {
  if (text.length <= max) return text;
  const half = Math.floor((max - 20) / 2);
  return `${text.slice(0, half)}\n… ${text.length - 2 * half} characters …\n${text.slice(-half)}`;
}

type Json = Record<string, unknown>;

function str(value: unknown): string | undefined {
  return typeof value === "string" ? value : undefined;
}

function firstLine(text: string, max = 120): string {
  const line = text.split("\n", 1)[0] ?? "";
  return line.length > max ? line.slice(0, max - 1) + "…" : line;
}

/** A one-line title for a tool call, such as "Bash: npm test". */
export function toolTitle(name: string, input: Json): string {
  if (name === "AskUserQuestion" && Array.isArray(input.questions)) {
    const first = (input.questions as Json[])[0];
    const question = first ? str(first.question) : undefined;
    if (question) return `Question: ${firstLine(question)}`;
  }
  const pick =
    str(input.command) ??
    str(input.file_path) ??
    str(input.notebook_path) ??
    str(input.path) ??
    str(input.pattern) ??
    str(input.url) ??
    str(input.query) ??
    str(input.description) ??
    str(input.prompt) ??
    str(input.skill);
  return pick ? `${name}: ${firstLine(pick)}` : name;
}

/** The body of a tool card: the command, a small diff, or the input as JSON. */
export function toolDetail(name: string, input: Json): string {
  const command = str(input.command);
  if (name === "Bash" && command !== undefined) return clip(command);
  if (name === "Edit" && str(input.old_string) !== undefined) {
    const minus = (str(input.old_string) ?? "").split("\n").map((l) => `- ${l}`);
    const plus = (str(input.new_string) ?? "").split("\n").map((l) => `+ ${l}`);
    return clip([str(input.file_path) ?? "", ...minus, ...plus].join("\n"));
  }
  if (name === "Write" && str(input.content) !== undefined) {
    return clip(`${str(input.file_path) ?? ""}\n${str(input.content)}`);
  }
  if (name === "ExitPlanMode" && str(input.plan) !== undefined) return clip(str(input.plan) ?? "");
  return clip(JSON.stringify(input, null, 2));
}

/** Text of a tool_result's content, which is a string or a list of blocks. */
export function resultText(content: unknown): string {
  if (typeof content === "string") return content;
  if (!Array.isArray(content)) return "";
  return content
    .map((block: Json) => (block.type === "text" ? (str(block.text) ?? "") : `[${String(block.type)}]`))
    .join("\n");
}

const COMMAND = /<command-name>([\s\S]*?)<\/command-name>/;
const ARGS = /<command-args>([\s\S]*?)<\/command-args>/;
const STDOUT = /<local-command-stdout>([\s\S]*?)<\/local-command-stdout>/;
const STDERR = /<local-command-stderr>([\s\S]*?)<\/local-command-stderr>/;
const TASK_SUMMARY = /<summary>([\s\S]*?)<\/summary>/;

/**
 * How a user entry from the transcript should appear: your own words, a
 * slash command you typed, a command's output, a background task's summary,
 * or nothing (bookkeeping).
 */
export function classifyUserText(text: string): { kind: "user" | "notice" | "skip"; text: string } {
  const trimmed = text.trim();
  if (!trimmed) return { kind: "skip", text: "" };
  if (trimmed.includes("<local-command-caveat>")) return { kind: "skip", text: "" };
  const command = COMMAND.exec(trimmed);
  if (command) {
    const name = command[1]!.trim();
    const args = ARGS.exec(trimmed)?.[1]?.trim();
    return { kind: "user", text: args ? `${name.startsWith("/") ? name : "/" + name} ${args}` : name.startsWith("/") ? name : "/" + name };
  }
  const out = STDOUT.exec(trimmed) ?? STDERR.exec(trimmed);
  if (out) return out[1]!.trim() ? { kind: "notice", text: clip(out[1]!.trim()) } : { kind: "skip", text: "" };
  if (trimmed.startsWith("[Request interrupted by user")) return { kind: "notice", text: "Interrupted" };
  // Claude Code tells Claude that a background task finished in a user entry of its own.
  if (trimmed.startsWith("<task-notification>")) {
    const summary = TASK_SUMMARY.exec(trimmed)?.[1]?.trim();
    return summary ? { kind: "notice", text: clip(summary) } : { kind: "skip", text: "" };
  }
  if (trimmed.startsWith("<system-reminder>") || trimmed.startsWith("Caveat:")) return { kind: "skip", text: "" };
  return { kind: "user", text: trimmed };
}

/**
 * The chat as the phone sees it, built from Claude Code's messages: history
 * read from the transcript, then live messages from the SDK.
 */
export class Transcript {
  items: Item[] = [];
  draft: string | null = null;
  model: string | undefined;
  mode: string | undefined;
  /** Set when you pressed Stop, so the turn's end is not shown as a failure. */
  stopRequested = false;
  private readonly index = new Map<string, number>();
  private readonly keep: (id: string, data: Buffer) => void;

  /** `keep` is given the bytes of each picture; items carry only its ID, type and size. */
  constructor(keep: (id: string, data: Buffer) => void = () => {}) {
    this.keep = keep;
  }

  /** Adds or replaces an item, returning the event that tells the phone. */
  put(item: Item): EventBody {
    const at = this.index.get(item.id);
    if (at === undefined) {
      this.index.set(item.id, this.items.length);
      this.items.push(item);
    } else {
      this.items[at] = item;
    }
    return { kind: "item", item };
  }

  get(id: string): Item | undefined {
    const at = this.index.get(id);
    return at === undefined ? undefined : this.items[at];
  }

  /** Loads entries from getSessionMessages(). */
  loadHistory(entries: { type: string; uuid: string; message: unknown; parent_tool_use_id: string | null }[]): void {
    for (const entry of entries) {
      if (entry.parent_tool_use_id) continue;
      const message = entry.message as Json | undefined;
      if (!message) continue;
      if (entry.type === "assistant") {
        // The model that wrote the latest reply; error replies are marked "<synthetic>".
        const model = str(message.model);
        if (model && !model.startsWith("<")) this.model = model;
        this.assistantBlocks(entry.uuid, message.content);
      } else if (entry.type === "user") this.userContent(entry.uuid, message.content, false);
    }
    this.draft = null;
  }

  /** Applies one live SDK message, returning events for the phone. */
  apply(message: Json): EventBody[] {
    const events: EventBody[] = [];
    if (message.parent_tool_use_id) return events;
    switch (message.type) {
      case "stream_event":
        return this.streamEvent(message.event as Json);
      case "assistant": {
        const inner = message.message as Json;
        if (this.draft !== null) {
          this.draft = null;
          events.push({ kind: "draft", text: null });
        }
        events.push(...this.assistantBlocks(str(message.uuid) ?? cryptoId(), inner.content));
        return events;
      }
      case "user": {
        if (message.isSynthetic) return events;
        const inner = message.message as Json;
        return this.userContent(str(message.uuid) ?? cryptoId(), inner.content, true);
      }
      case "system":
        return this.system(message);
      case "result": {
        if (this.draft !== null) {
          this.draft = null;
          events.push({ kind: "draft", text: null });
        }
        const ok = message.subtype === "success" && !message.is_error;
        const stopped = this.stopRequested;
        this.stopRequested = false;
        // A turn you stopped already shows Claude Code's own "Interrupted".
        if (!ok && !stopped) {
          const errors = Array.isArray(message.errors) ? (message.errors as unknown[]).map(String).join("\n") : "";
          const text = errors || str(message.result) || `The turn ended: ${String(message.subtype)}`;
          events.push(this.put({ kind: "notice", id: `result:${String(message.uuid)}`, text: clip(text), level: "error" }));
        }
        const cost = typeof message.total_cost_usd === "number" ? message.total_cost_usd : undefined;
        const ms = typeof message.duration_ms === "number" ? message.duration_ms : undefined;
        events.push({ kind: "turn", ok, ms, cost });
        return events;
      }
      default:
        return events;
    }
  }

  private streamEvent(event: Json | undefined): EventBody[] {
    if (!event) return [];
    if (event.type === "content_block_start" && (event.content_block as Json | undefined)?.type === "text") {
      this.draft = "";
      return [{ kind: "draft", text: "" }];
    }
    if (event.type === "content_block_delta") {
      const delta = event.delta as Json | undefined;
      if (delta?.type === "text_delta" && typeof delta.text === "string") {
        if (this.draft === null) {
          this.draft = delta.text;
          return [{ kind: "draft", text: delta.text }];
        }
        this.draft += delta.text;
        return [{ kind: "delta", text: delta.text }];
      }
    }
    return [];
  }

  private assistantBlocks(uuid: string, content: unknown): EventBody[] {
    const events: EventBody[] = [];
    if (typeof content === "string") {
      if (content.trim()) events.push(this.put({ kind: "text", id: `${uuid}:0`, text: content }));
      return events;
    }
    if (!Array.isArray(content)) return events;
    content.forEach((block: Json, i) => {
      if (block.type === "text" && typeof block.text === "string" && block.text.trim()) {
        events.push(this.put({ kind: "text", id: `${uuid}:${i}`, text: block.text }));
      } else if (block.type === "tool_use") {
        const name = str(block.name) ?? "tool";
        const input = (block.input as Json | undefined) ?? {};
        const description = str(input.description)?.trim();
        events.push(
          this.put({
            kind: "tool",
            id: str(block.id) ?? `${uuid}:${i}`,
            name,
            title: toolTitle(name, input),
            detail: toolDetail(name, input),
            ...(description ? { description: firstLine(description) } : {}),
            status: "running",
          }),
        );
      }
    });
    return events;
  }

  /** The pictures among a message's blocks, whose bytes go to `keep`. */
  private pictures(owner: string, content: unknown): { pictures?: Picture[] } {
    if (!Array.isArray(content)) return {};
    const pictures: Picture[] = [];
    content.forEach((block: Json, i) => {
      const found = pictureOf(block, `${owner}:${i}`);
      if (!found) return;
      this.keep(found.picture.id, found.data);
      pictures.push(found.picture);
    });
    return pictures.length > 0 ? { pictures } : {};
  }

  private userContent(uuid: string, content: unknown, live: boolean): EventBody[] {
    const events: EventBody[] = [];
    const texts: string[] = [];
    if (typeof content === "string") texts.push(content);
    else if (Array.isArray(content)) {
      for (const block of content as Json[]) {
        if (block.type === "text" && typeof block.text === "string") texts.push(block.text);
        else if (block.type === "image") texts.push("[image]");
        else if (block.type === "tool_result") {
          const id = str(block.tool_use_id);
          const tool = id ? this.get(id) : undefined;
          if (tool?.kind === "tool") {
            events.push(
              this.put({
                ...tool,
                status: block.is_error ? "error" : "done",
                output: clip(resultText(block.content)),
                ...this.pictures(tool.id, block.content),
              }),
            );
          }
        }
      }
    }
    const text = texts.join("\n");
    if (text) {
      const shown = classifyUserText(text);
      // Live prompts are added when sent, so a live user entry is not shown again.
      if (shown.kind === "user") {
        if (!live) events.push(this.put({ kind: "user", id: uuid, text: shown.text, ...this.pictures(uuid, content) }));
      } else if (shown.kind === "notice") {
        events.push(this.put({ kind: "notice", id: uuid, text: shown.text, level: "info" }));
      }
    }
    return events;
  }

  private system(message: Json): EventBody[] {
    switch (message.subtype) {
      case "init": {
        this.model = str(message.model);
        this.mode = str(message.permissionMode);
        return [{ kind: "meta", model: this.model, mode: this.mode }];
      }
      case "compact_boundary":
        return [this.put({ kind: "notice", id: `compact:${String(message.uuid)}`, text: "Conversation compacted", level: "info" })];
      case "api_retry": {
        const attempt = typeof message.attempt === "number" ? ` (attempt ${message.attempt})` : "";
        return [this.put({ kind: "notice", id: `retry:${String(message.uuid)}`, text: `Retrying the API request${attempt}`, level: "info" })];
      }
      default:
        return [];
    }
  }
}

let counter = 0;
function cryptoId(): string {
  counter += 1;
  return `local-${Date.now()}-${counter}`;
}
