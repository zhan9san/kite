import { randomUUID } from "node:crypto";
import { readdir, realpath, stat } from "node:fs/promises";
import { homedir } from "node:os";
import { isAbsolute, join, relative, sep } from "node:path";
import type { SDKSessionInfo } from "@anthropic-ai/claude-agent-sdk";
import type { Log } from "./log.ts";
import { tilde } from "./paths.ts";
import { PICTURE_CHUNK, Pictures } from "./pictures.ts";
import type { EventBody, SessionSummary, Snapshot } from "./protocol.ts";
import { Session, type SessionDeps, type Subscriber } from "./session.ts";

/** A session changed this recently, and not by Kite, may be open in the terminal. */
export const RECENT_MS = 10 * 60 * 1000;
/** How many items a snapshot carries at most. */
export const SNAPSHOT_ITEMS = 400;

/** macOS's own folders in the home folder, which hold no projects; the folder picker leaves them out. */
const HOME_HIDDEN = new Set(["Applications", "Library", "Movies", "Music", "Pictures", "Public"]);
/**
 * Home folders macOS guards: looking inside one makes the Mac ask whether Kite may,
 * while its owner is probably on the phone. The picker shows them without checking for .git.
 */
const HOME_GUARDED = new Set(["Desktop", "Documents", "Downloads"]);

export interface ManagerDeps extends Omit<SessionDeps, "changed" | "pictures"> {
  root: string;
  /** The home folder, for the picker's [HOME_HIDDEN] and [HOME_GUARDED]; the user's own by default. */
  home?: string;
  listSessions: () => Promise<SDKSessionInfo[]>;
  idleMs: number;
  log: Log;
  /** Called when a session's summary changes. */
  changed: (summary: SessionSummary) => void;
  /** Called when the number of running sessions changes. */
  busy: (running: number) => void;
}

export interface FolderList {
  path: string;
  dirs: { name: string; path: string; git: boolean }[];
  recent: string[];
}

/** True when `child` is `parent` or inside it. Both must already be real paths. */
export function isInside(parent: string, child: string): boolean {
  if (child === parent) return true;
  const rel = relative(parent, child);
  return rel !== "" && rel !== ".." && !rel.startsWith(".." + sep) && !isAbsolute(rel);
}

export class Manager {
  readonly sessions = new Map<string, Session>();
  private readonly deps: ManagerDeps;
  private readonly pictures = new Pictures();
  /** When Kite last touched each session, to tell its own changes from the terminal's. */
  private readonly touched = new Map<string, number>();
  /** Each session's git branch from the last list, for open sessions' summaries. */
  private readonly branches = new Map<string, string>();
  private realRoot: string | undefined;
  private readonly loading = new Map<string, Promise<Session>>();
  private timer: NodeJS.Timeout | undefined;
  private runningCount = 0;

  constructor(deps: ManagerDeps) {
    this.deps = deps;
  }

  start(): void {
    this.timer = setInterval(() => this.closeIdle(), 60_000);
    this.timer.unref();
  }

  stop(): void {
    if (this.timer) clearInterval(this.timer);
    for (const session of this.sessions.values()) session.close();
  }

  /** The root's real path. Fails while the root is missing, and finds it once it appears. */
  async root(): Promise<string> {
    this.realRoot ??= await realpath(this.deps.root).catch((error: NodeJS.ErrnoException) => {
      if (error.code === "ENOENT") throw new Error(`the root folder ${tilde(this.deps.root)} does not exist on this computer`);
      throw error;
    });
    return this.realRoot;
  }

  /** Resolves a folder the phone named, relative to the root, refusing anything outside it. */
  async resolveFolder(path: string): Promise<string> {
    const root = await this.root();
    if (path.includes("\0")) throw new Error("bad folder name");
    const real = await realpath(join(root, path));
    if (!isInside(root, real)) throw new Error("that folder is outside the root");
    if (!(await stat(real)).isDirectory()) throw new Error("not a folder");
    return real;
  }

  async list(): Promise<SessionSummary[]> {
    const root = await this.root();
    const infos = await this.deps.listSessions();
    const byId = new Map<string, SessionSummary>();
    for (const info of infos) {
      if (!info.cwd || !isInside(root, info.cwd)) continue;
      if (info.gitBranch) this.branches.set(info.sessionId, info.gitBranch);
      byId.set(info.sessionId, this.summaryOf(info, root));
    }
    for (const session of this.sessions.values()) {
      const known = byId.get(session.id);
      byId.set(
        session.id,
        known ? { ...known, status: session.status, recent: known.recent && !session.open } : this.summary(session, root),
      );
    }
    return [...byId.values()].sort((a, b) => b.updated - a.updated).slice(0, 200);
  }

  async folders(path: string): Promise<FolderList> {
    const root = await this.root();
    const dir = await this.resolveFolder(path);
    const entries = await readdir(dir, { withFileTypes: true });
    const home = await realpath(this.deps.home ?? homedir()).catch(() => undefined);
    const atHome = dir === home;
    const dirs: FolderList["dirs"] = [];
    for (const entry of entries) {
      if (entry.name.startsWith(".") || !entry.isDirectory()) continue;
      if (atHome && HOME_HIDDEN.has(entry.name)) continue;
      const full = join(dir, entry.name);
      const git =
        !(atHome && HOME_GUARDED.has(entry.name)) &&
        (await stat(join(full, ".git")).then(
          () => true,
          () => false,
        ));
      dirs.push({ name: entry.name, path: relative(root, full), git });
    }
    dirs.sort((a, b) => a.name.localeCompare(b.name));
    const recent: string[] = [];
    for (const summary of await this.list()) {
      if (!recent.includes(summary.folder)) recent.push(summary.folder);
      if (recent.length >= 8) break;
    }
    return { path: relative(root, dir), dirs, recent };
  }

  /** Starts a new session in a folder under the root with its first message. */
  async create(folder: string, text: string): Promise<string> {
    const cwd = await this.resolveFolder(folder);
    const id = randomUUID();
    const session = this.make(id, cwd, firstLine(text), false);
    this.touch(id);
    session.send(text);
    return id;
  }

  /** Subscribes to a session: a full snapshot, or the events missed since `after`. */
  async open(
    id: string,
    subscriber: Subscriber,
    after?: number,
  ): Promise<{ snapshot?: Snapshot; replay?: { seq: number; body: EventBody }[] }> {
    const session = await this.get(id);
    session.subscribers.add(subscriber);
    if (after !== undefined) {
      const replay = session.since(after);
      if (replay) return { replay };
    }
    await session.loadHistory();
    const root = await this.root();
    const items = session.transcript.items;
    return {
      snapshot: {
        session: this.summary(session, root),
        items: items.slice(-SNAPSHOT_ITEMS),
        draft: session.transcript.draft,
        asks: session.pendingAsks,
        seq: session.seq,
        model: session.transcript.model,
        mode: session.transcript.mode,
        truncated: session.truncated || items.length > SNAPSHOT_ITEMS,
      },
    };
  }

  unsubscribe(subscriber: Subscriber, id?: string): void {
    for (const session of this.sessions.values()) {
      if (id === undefined || session.id === id) session.subscribers.delete(subscriber);
    }
  }

  async send(id: string, text: string): Promise<void> {
    const session = await this.get(id);
    await session.loadHistory();
    this.touch(id);
    session.send(text);
  }

  /** One piece of a picture in a chat, from `offset`. Only pictures in that chat can be asked for, never a path. */
  async picture(id: string, picture: string, offset: number): Promise<{ size: number; data: string }> {
    const data = await (await this.get(id)).picture(picture);
    if (!Number.isInteger(offset) || offset < 0 || offset >= data.length) throw new Error("bad offset");
    return { size: data.length, data: data.subarray(offset, offset + PICTURE_CHUNK).toString("base64") };
  }

  async interrupt(id: string): Promise<void> {
    await this.sessions.get(id)?.interrupt();
  }

  answer(id: string, ask: string, answer: Parameters<Session["answer"]>[1], device: string): boolean {
    this.touch(id);
    return this.sessions.get(id)?.answer(ask, answer, device) ?? false;
  }

  /** Closes sessions that have been quiet for a while. Their chat stays in memory. */
  closeIdle(now = Date.now()): void {
    for (const session of this.sessions.values()) {
      if (session.open && session.status === "idle" && now - session.lastActivity > this.deps.idleMs) {
        this.deps.log.info(`session ${session.id.slice(0, 8)} closed after being idle`);
        this.touch(session.id);
        session.close();
      }
    }
  }

  /** The live session, or one loaded from disk; two calls at once share the load. */
  private get(id: string): Promise<Session> {
    const live = this.sessions.get(id);
    if (live) return Promise.resolve(live);
    let loading = this.loading.get(id);
    if (!loading) {
      loading = (async () => {
        const root = await this.root();
        const info = (await this.deps.listSessions()).find((s) => s.sessionId === id);
        if (!info?.cwd || !isInside(root, info.cwd)) throw new Error("no such session under the root");
        return this.make(id, info.cwd, titleOf(info), true);
      })().finally(() => this.loading.delete(id));
      this.loading.set(id, loading);
    }
    return loading;
  }

  private make(id: string, cwd: string, title: string, started: boolean): Session {
    const session = new Session({ ...this.deps, pictures: this.pictures, changed: (s) => this.onChanged(s) }, id, cwd, title, started);
    this.sessions.set(id, session);
    return session;
  }

  private onChanged(session: Session): void {
    this.touch(session.id);
    let running = 0;
    for (const s of this.sessions.values()) if (s.status === "running") running += 1;
    if (running !== this.runningCount) {
      this.runningCount = running;
      this.deps.busy(running);
    }
    void this.root().then((root) => this.deps.changed(this.summary(session, root)));
  }

  private touch(id: string): void {
    this.touched.set(id, Date.now());
  }

  private summaryOf(info: SDKSessionInfo, root: string): SessionSummary {
    const kite = this.touched.get(info.sessionId);
    const changedByOthers = kite === undefined || info.lastModified > kite + 5_000;
    return {
      id: info.sessionId,
      title: titleOf(info),
      cwd: info.cwd!,
      folder: relative(root, info.cwd!),
      updated: info.lastModified,
      branch: info.gitBranch,
      status: "idle",
      recent: changedByOthers && Date.now() - info.lastModified < RECENT_MS,
    };
  }

  private summary(session: Session, root: string): SessionSummary {
    return {
      id: session.id,
      title: session.title,
      cwd: session.cwd,
      folder: relative(root, session.cwd),
      updated: session.lastActivity,
      branch: this.branches.get(session.id),
      status: session.status,
      recent: false,
    };
  }
}

function firstLine(text: string): string {
  const line = text.trim().split("\n", 1)[0] ?? "";
  return line.length > 80 ? line.slice(0, 79) + "…" : line || "New session";
}

function titleOf(info: SDKSessionInfo): string {
  return info.customTitle || info.summary || firstLine(info.firstPrompt ?? "") || "Untitled";
}
