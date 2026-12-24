import assert from "node:assert/strict";
import { test } from "node:test";
import type { Options, PermissionResult, Query, SDKUserMessage } from "@anthropic-ai/claude-agent-sdk";
import { NullLog } from "../src/log.ts";
import { Pictures } from "../src/pictures.ts";
import type { EventBody } from "../src/protocol.ts";
import { alwaysLabel, buildAsk, InputQueue, Session, type SessionDeps, toPermissionResult } from "../src/session.ts";

/** A stand-in for query(): the test pushes Claude Code's messages. */
function fakeClaude() {
  const calls: { options: Options; prompts: SDKUserMessage[] }[] = [];
  let feed = new InputQueue() as unknown as InputQueue & { push(m: unknown): void };
  const query = (params: { prompt: AsyncIterable<SDKUserMessage>; options: Options }) => {
    const call = { options: params.options, prompts: [] as SDKUserMessage[] };
    calls.push(call);
    void (async () => {
      for await (const p of params.prompt) call.prompts.push(p);
    })();
    feed = new InputQueue() as typeof feed;
    const messages = feed;
    const q = {
      [Symbol.asyncIterator]: () => (messages as unknown as AsyncIterable<unknown>)[Symbol.asyncIterator](),
      interrupt: async () => {},
      close: () => messages.end(),
    };
    return q as unknown as Query;
  };
  return {
    calls,
    query,
    emit: (m: Record<string, unknown>) => feed.push(m),
    end: () => feed.end(),
  };
}

function makeSession(started = false) {
  const claude = fakeClaude();
  const changes: string[] = [];
  const deps: SessionDeps = {
    query: claude.query,
    baseOptions: () => ({ permissionMode: "auto" }),
    history: async () => [],
    log: new NullLog(),
    approvals: new NullLog(),
    pictures: new Pictures(),
    changed: (s) => changes.push(s.status),
  };
  const session = new Session(deps, "11111111-1111-4111-8111-111111111111", "/work", "Test", started);
  const events: EventBody[] = [];
  session.subscribers.add((_id, _seq, body) => events.push(body));
  return { session, claude, events, changes };
}

const tick = () => new Promise((r) => setImmediate(r));

test("the first message starts a new session with its own ID", async () => {
  const { session, claude, events } = makeSession(false);
  session.send("hello");
  await tick();
  assert.equal(claude.calls.length, 1);
  assert.equal(claude.calls[0]!.options.sessionId, session.id);
  assert.equal(claude.calls[0]!.options.resume, undefined);
  assert.equal(claude.calls[0]!.options.cwd, "/work");
  assert.equal(claude.calls[0]!.prompts[0]!.message.content, "hello");
  assert.equal(events[0]?.kind, "item");
  assert.deepEqual(events[1], { kind: "status", status: "running" });
  assert.equal(session.status, "running");
});

test("an existing session is resumed, and a result ends the turn", async () => {
  const { session, claude, changes } = makeSession(true);
  session.send("again");
  await tick();
  assert.equal(claude.calls[0]!.options.resume, session.id);
  assert.equal(claude.calls[0]!.options.sessionId, undefined);
  claude.emit({ type: "result", subtype: "success", is_error: false });
  await tick();
  assert.equal(session.status, "idle");
  assert.deepEqual(changes, ["running", "idle"]);
});

test("an approval waits for the phone and returns its answer", async () => {
  const { session, claude, events } = makeSession();
  session.send("run it");
  await tick();
  const canUseTool = claude.calls[0]!.options.canUseTool!;
  const suggestions = [
    { type: "addRules" as const, rules: [{ toolName: "Bash", ruleContent: "npm test:*" }], behavior: "allow" as const, destination: "localSettings" as const },
  ];
  const pending = canUseTool("Bash", { command: "npm test" }, { signal: new AbortController().signal, toolUseID: "tu1", requestId: "r1", suggestions });
  await tick();
  assert.equal(session.status, "waiting");
  const ask = events.find((e) => e.kind === "ask");
  assert.ok(ask?.kind === "ask");
  assert.equal(ask.ask.always, "Always allow Bash(npm test:*)");
  assert.equal(ask.ask.detail, "npm test");
  assert.equal(session.pendingAsks.length, 1);

  assert.equal(session.answer("tu1", { decision: "always" }, "Pixel"), true);
  const result = (await pending) as PermissionResult & { updatedPermissions?: unknown };
  assert.equal(result.behavior, "allow");
  assert.deepEqual(result.updatedPermissions, suggestions);
  assert.equal(session.status, "running");
  assert.ok(events.some((e) => e.kind === "ask-done" && e.id === "tu1"));
  assert.equal(session.answer("tu1", { decision: "allow" }, "Pixel"), false);
});

test("a stopped turn denies the open question", async () => {
  const { session, claude } = makeSession();
  session.send("go");
  await tick();
  const controller = new AbortController();
  const pending = claude.calls[0]!.options.canUseTool!("Write", { file_path: "/a", content: "x" }, { signal: controller.signal, toolUseID: "w", requestId: "r2" });
  await tick();
  controller.abort();
  const result = await pending;
  assert.equal(result?.behavior, "deny");
  assert.equal(session.pendingAsks.length, 0);
});

test("questions are answered with the chosen labels", async () => {
  const { session, claude, events } = makeSession();
  session.send("ask me");
  await tick();
  const input = {
    questions: [{ question: "Which?", header: "Pick", multiSelect: false, options: [{ label: "A", description: "a" }, { label: "B", description: "b" }] }],
  };
  const pending = claude.calls[0]!.options.canUseTool!("AskUserQuestion", input, { signal: new AbortController().signal, toolUseID: "q", requestId: "r3" });
  await tick();
  const ask = events.find((e) => e.kind === "ask");
  assert.ok(ask?.kind === "ask");
  assert.equal(ask.ask.kind, "question");
  assert.equal(ask.ask.questions?.[0]?.options.length, 2);
  session.answer("q", { decision: "allow", answers: { "Which?": "B" } }, "Pixel");
  const result = await pending;
  assert.ok(result?.behavior === "allow");
  assert.deepEqual((result.updatedInput as { answers: unknown }).answers, { "Which?": "B" });
});

test("a reconnecting phone gets the events it missed, or nothing when too old", async () => {
  const { session } = makeSession();
  session.send("one");
  await tick();
  const seq = session.seq;
  session.emit({ kind: "delta", text: "x" });
  assert.deepEqual(session.since(seq), [{ seq: seq + 1, body: { kind: "delta", text: "x" } }]);
  assert.deepEqual(session.since(session.seq), []);
  for (let i = 0; i < 2100; i++) session.emit({ kind: "delta", text: "y" });
  assert.equal(session.since(seq), undefined);
});

test("Claude Code stopping adds a notice and ends the turn", async () => {
  const { session, claude, events } = makeSession();
  session.send("x");
  await tick();
  claude.end();
  await tick();
  assert.equal(session.status, "idle");
  assert.equal(session.open, false);
  assert.ok(events.some((e) => e.kind === "status" && e.status === "idle"));
});

test("ask labels and results", () => {
  assert.equal(alwaysLabel(undefined), undefined);
  assert.equal(alwaysLabel([{ type: "setMode", mode: "acceptEdits", destination: "session" }]), "Allow all edits this session");
  const ask = buildAsk("Edit", { file_path: "/f", old_string: "a", new_string: "b" }, { toolUseID: "e", autoModeUnchecked: true });
  assert.equal(ask.detail, "/f\n- a\n+ b");
  assert.equal(ask.reason, "Auto mode could not check this call.");
  assert.deepEqual(toPermissionResult({ decision: "deny" }, {}, undefined), {
    behavior: "deny",
    message: "The user denied this from the Kite app.",
  });
  assert.deepEqual(toPermissionResult({ decision: "always" }, { a: 1 }, undefined), { behavior: "allow", updatedInput: { a: 1 } });
});
