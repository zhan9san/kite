import assert from "node:assert/strict";
import { test } from "node:test";
import { classifyUserText, clip, toolTitle, Transcript } from "../src/transcript.ts";

test("a live turn streams a draft, then a tool card, its result and the final text", () => {
  const t = new Transcript();
  assert.deepEqual(t.apply({ type: "system", subtype: "init", model: "claude-opus-5-5", permissionMode: "auto" }), [
    { kind: "meta", model: "claude-opus-5-5", mode: "auto" },
  ]);
  assert.deepEqual(t.apply({ type: "stream_event", event: { type: "content_block_start", content_block: { type: "text" } } }), [
    { kind: "draft", text: "" },
  ]);
  assert.deepEqual(
    t.apply({ type: "stream_event", event: { type: "content_block_delta", delta: { type: "text_delta", text: "Let me " } } }),
    [{ kind: "delta", text: "Let me " }],
  );
  t.apply({ type: "stream_event", event: { type: "content_block_delta", delta: { type: "text_delta", text: "check." } } });
  assert.equal(t.draft, "Let me check.");

  const text = t.apply({ type: "assistant", uuid: "a1", message: { content: [{ type: "text", text: "Let me check." }] } });
  assert.deepEqual(text, [
    { kind: "draft", text: null },
    { kind: "item", item: { kind: "text", id: "a1:0", text: "Let me check." } },
  ]);

  t.apply({
    type: "assistant",
    uuid: "a2",
    message: { content: [{ type: "tool_use", id: "tu1", name: "Bash", input: { command: "npm test", description: "Run tests" } }] },
  });
  assert.deepEqual(t.get("tu1"), {
    kind: "tool",
    id: "tu1",
    name: "Bash",
    title: "Bash: npm test",
    detail: "npm test",
    description: "Run tests",
    status: "running",
  });

  t.apply({ type: "user", uuid: "u1", message: { content: [{ type: "tool_result", tool_use_id: "tu1", content: "ok 3 tests" }] } });
  const tool = t.get("tu1");
  assert.ok(tool?.kind === "tool");
  assert.equal(tool.status, "done");
  assert.equal(tool.output, "ok 3 tests");

  const end = t.apply({ type: "result", subtype: "success", is_error: false, duration_ms: 1200, total_cost_usd: 0.01 });
  assert.deepEqual(end, [{ kind: "turn", ok: true, ms: 1200, cost: 0.01 }]);
  assert.deepEqual(
    t.items.map((i) => i.id),
    ["a1:0", "tu1"],
  );
});

test("a failed tool result is marked as an error", () => {
  const t = new Transcript();
  t.apply({ type: "assistant", uuid: "a", message: { content: [{ type: "tool_use", id: "x", name: "Read", input: { file_path: "/a" } }] } });
  t.apply({
    type: "user",
    uuid: "u",
    message: { content: [{ type: "tool_result", tool_use_id: "x", is_error: true, content: [{ type: "text", text: "no such file" }] }] },
  });
  const tool = t.get("x");
  assert.ok(tool?.kind === "tool");
  assert.equal(tool.status, "error");
  assert.equal(tool.output, "no such file");
});

test("an error result adds a notice", () => {
  const t = new Transcript();
  const events = t.apply({ type: "result", uuid: "r", subtype: "error_during_execution", is_error: true, errors: ["boom"] });
  assert.equal(events[0]?.kind, "item");
  assert.deepEqual(t.items[0], { kind: "notice", id: "result:r", text: "boom", level: "error" });
  assert.deepEqual(events[1], { kind: "turn", ok: false, ms: undefined, cost: undefined });
});

test("messages from subagents are left out", () => {
  const t = new Transcript();
  const events = t.apply({ type: "assistant", uuid: "s", parent_tool_use_id: "task", message: { content: [{ type: "text", text: "inner" }] } });
  assert.deepEqual(events, []);
  assert.equal(t.items.length, 0);
});

test("live user text is not shown again, but command output is", () => {
  const t = new Transcript();
  assert.deepEqual(t.apply({ type: "user", uuid: "p", message: { content: "hello" } }), []);
  const out = t.apply({ type: "user", uuid: "o", message: { content: "<local-command-stdout>Done</local-command-stdout>" } });
  assert.deepEqual(out, [{ kind: "item", item: { kind: "notice", id: "o", text: "Done", level: "info" } }]);
});

test("history shows prompts, slash commands and tool results", () => {
  const t = new Transcript();
  t.loadHistory([
    { type: "user", uuid: "1", parent_tool_use_id: null, message: { content: "Fix the build" } },
    { type: "assistant", uuid: "2", parent_tool_use_id: null, message: { content: [{ type: "tool_use", id: "t", name: "Bash", input: { command: "make" } }] } },
    { type: "user", uuid: "3", parent_tool_use_id: null, message: { content: [{ type: "tool_result", tool_use_id: "t", content: "built" }] } },
    { type: "assistant", uuid: "4", parent_tool_use_id: null, message: { model: "claude-opus-5-5", content: [{ type: "text", text: "Fixed." }] } },
    { type: "assistant", uuid: "4b", parent_tool_use_id: null, message: { model: "<synthetic>", content: [] } },
    { type: "user", uuid: "5", parent_tool_use_id: null, message: { content: "<local-command-caveat>Caveat</local-command-caveat>" } },
    {
      type: "user",
      uuid: "6",
      parent_tool_use_id: null,
      message: { content: "<command-name>/compact</command-name>\n<command-message>compact</command-message>\n<command-args></command-args>" },
    },
    { type: "system", uuid: "7", parent_tool_use_id: null, message: {} },
  ]);
  assert.deepEqual(
    t.items.map((i) => [i.kind, "text" in i ? i.text : i.id]),
    [
      ["user", "Fix the build"],
      ["tool", "t"],
      ["text", "Fixed."],
      ["user", "/compact"],
    ],
  );
  const tool = t.get("t");
  assert.ok(tool?.kind === "tool");
  assert.equal(tool.status, "done");
  assert.equal(tool.description, undefined);
  assert.equal(t.model, "claude-opus-5-5");
});

test("a tool call carries Claude's description of it", () => {
  const t = new Transcript();
  t.loadHistory([
    {
      type: "assistant",
      uuid: "1",
      parent_tool_use_id: null,
      message: { content: [{ type: "tool_use", id: "t", name: "Bash", input: { command: "git status", description: " Show working tree status " } }] },
    },
  ]);
  const tool = t.get("t");
  assert.ok(tool?.kind === "tool");
  assert.equal(tool.description, "Show working tree status");
  assert.equal(tool.title, "Bash: git status");
});

test("user text is classified", () => {
  assert.deepEqual(classifyUserText("<command-name>review</command-name><command-args>42</command-args>"), {
    kind: "user",
    text: "/review 42",
  });
  assert.deepEqual(classifyUserText("[Request interrupted by user]"), { kind: "notice", text: "Interrupted" });
  assert.equal(classifyUserText("<system-reminder>x</system-reminder>").kind, "skip");
  assert.deepEqual(classifyUserText("  plain  "), { kind: "user", text: "plain" });
  assert.deepEqual(
    classifyUserText(
      "<task-notification>\n<task-id>b1</task-id>\n<status>completed</status>\n" +
        '<summary>Background command "Wait for CI" completed (exit code 0)</summary>\n</task-notification>',
    ),
    { kind: "notice", text: 'Background command "Wait for CI" completed (exit code 0)' },
  );
  assert.equal(classifyUserText("<task-notification><task-id>b1</task-id></task-notification>").kind, "skip");
});

test("long output keeps its start and end", () => {
  const long = "a".repeat(3000) + "b".repeat(3000);
  const short = clip(long, 100);
  assert.ok(short.length < 130);
  assert.ok(short.startsWith("aaa"));
  assert.ok(short.endsWith("bbb"));
  assert.equal(clip("short"), "short");
});

test("tool titles name the most useful input", () => {
  assert.equal(toolTitle("Read", { file_path: "/x/y.ts" }), "Read: /x/y.ts");
  assert.equal(toolTitle("Grep", { pattern: "TODO" }), "Grep: TODO");
  assert.equal(toolTitle("Bash", { command: "a\nb" }), "Bash: a");
  assert.equal(toolTitle("Mystery", {}), "Mystery");
  assert.equal(toolTitle("AskUserQuestion", { questions: [{ question: "Which word?" }] }), "Question: Which word?");
});

test("a turn you stopped is not shown as a failure", () => {
  const t = new Transcript();
  t.stopRequested = true;
  const events = t.apply({ type: "result", uuid: "r", subtype: "error_during_execution", is_error: true });
  assert.deepEqual(events, [{ kind: "turn", ok: false, ms: undefined, cost: undefined }]);
  assert.equal(t.items.length, 0);
  assert.equal(t.stopRequested, false);
});
