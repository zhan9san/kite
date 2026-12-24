/**
 * The contract between the daemon and the phone: NDJSON frames over one
 * Tailcat stream. See docs/design.md, "Protocol".
 */

export const PROTOCOL_VERSION = 1;

export interface Frame {
  v: number;
  type: "call" | "reply" | "event" | "session";
  id?: string;
  session?: string;
  seq?: number;
  body?: unknown;
}

export type Status = "idle" | "running" | "waiting";

/** A picture in a chat. The phone fetches its bytes with `picture` when it comes into view. */
export interface Picture {
  id: string;
  /** Its media type, such as "image/png". */
  type: string;
  /** In bytes. */
  size: number;
}

/** One entry in a chat, as the phone draws it. */
export type Item =
  | { kind: "user"; id: string; text: string; pictures?: Picture[] }
  | { kind: "text"; id: string; text: string }
  | {
      kind: "tool";
      id: string;
      name: string;
      title: string;
      detail: string;
      /** Claude's own words for what the call does, such as "Show working tree status", when it gave them. */
      description?: string;
      status: "running" | "done" | "error";
      output?: string;
      pictures?: Picture[];
    }
  | { kind: "notice"; id: string; text: string; level: "info" | "error" };

export interface Question {
  question: string;
  header: string;
  multiSelect: boolean;
  options: { label: string; description: string }[];
}

/** Something Claude Code is waiting on the phone for. */
export interface Ask {
  id: string;
  kind: "permission" | "question";
  tool: string;
  title: string;
  detail: string;
  reason?: string;
  /** Label for an "always allow" button, when Claude Code suggested a rule. */
  always?: string;
  questions?: Question[];
}

export type EventBody =
  | { kind: "item"; item: Item }
  | { kind: "draft"; text: string | null }
  | { kind: "delta"; text: string }
  | { kind: "status"; status: Status }
  | { kind: "ask"; ask: Ask }
  | { kind: "ask-done"; id: string }
  | { kind: "meta"; model?: string; mode?: string }
  | { kind: "turn"; ok: boolean; ms?: number; cost?: number };

export interface SessionSummary {
  id: string;
  title: string;
  cwd: string;
  /** The folder relative to the root, "" for the root itself. */
  folder: string;
  updated: number;
  branch?: string;
  status: Status;
  /** Changed in the last 10 minutes by something other than Kite, such as the terminal. */
  recent: boolean;
}

export interface Snapshot {
  session: SessionSummary;
  items: Item[];
  draft: string | null;
  asks: Ask[];
  seq: number;
  model?: string;
  mode?: string;
  /** Older items were left out. */
  truncated: boolean;
}

export interface AskAnswer {
  decision: "allow" | "always" | "deny";
  /** For questions: question text → chosen label(s) or typed answer. */
  answers?: Record<string, string>;
}

export function encodeFrame(frame: Frame): string {
  return JSON.stringify(frame) + "\n";
}

export function parseFrame(line: string): Frame {
  const value = JSON.parse(line) as Partial<Frame>;
  if (typeof value !== "object" || value === null || typeof value.type !== "string") {
    throw new Error("not a frame");
  }
  return { v: value.v ?? PROTOCOL_VERSION, ...value } as Frame;
}
