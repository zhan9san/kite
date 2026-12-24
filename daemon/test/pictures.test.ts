import assert from "node:assert/strict";
import { test } from "node:test";
import type { SessionMessage } from "@anthropic-ai/claude-agent-sdk";
import { NullLog } from "../src/log.ts";
import { Manager } from "../src/manager.ts";
import { MAX_PICTURE, PICTURE_CHUNK, pictureOf, Pictures } from "../src/pictures.ts";
import { Transcript } from "../src/transcript.ts";

const block = (data: Buffer, type = "image/png") => ({
  type: "image",
  source: { type: "base64", media_type: type, data: data.toString("base64") },
});
const readCall = { content: [{ type: "tool_use", id: "tu", name: "Read", input: { file_path: "/a.png" } }] };

test("a tool's pictures are listed on its card, without their bytes", () => {
  const kept = new Map<string, Buffer>();
  const t = new Transcript((id, data) => kept.set(id, data));
  t.apply({ type: "assistant", uuid: "a", message: readCall });
  const content = [{ type: "text", text: "Two" }, block(Buffer.from("one")), block(Buffer.from("four"), "image/jpeg")];
  t.apply({ type: "user", uuid: "u", message: { content: [{ type: "tool_result", tool_use_id: "tu", content }] } });
  const tool = t.get("tu");
  assert.ok(tool?.kind === "tool");
  assert.deepEqual(tool.pictures, [
    { id: "tu:1", type: "image/png", size: 3 },
    { id: "tu:2", type: "image/jpeg", size: 4 },
  ]);
  // Apps without picture support still say something was there.
  assert.equal(tool.output, "Two\n[image]\n[image]");
  assert.equal(kept.get("tu:2")?.toString(), "four");
});

test("a picture you sent from the terminal is listed on your message", () => {
  const t = new Transcript();
  const content = [{ type: "text", text: "Look" }, block(Buffer.from("one"))];
  t.loadHistory([{ type: "user", uuid: "u", message: { content }, parent_tool_use_id: null }]);
  assert.deepEqual(t.items, [
    { kind: "user", id: "u", text: "Look\n[image]", pictures: [{ id: "u:1", type: "image/png", size: 3 }] },
  ]);
});

test("what the phone cannot show stays [image]", () => {
  assert.equal(pictureOf(block(Buffer.from("<svg/>"), "image/svg+xml"), "x"), undefined);
  assert.equal(pictureOf(block(Buffer.alloc(0)), "x"), undefined);
  assert.equal(pictureOf(block(Buffer.alloc(MAX_PICTURE + 1)), "x"), undefined);
  assert.equal(pictureOf({ type: "image", source: { type: "url", url: "https://example.com/a.png" } }, "x"), undefined);
  assert.equal(pictureOf(block(Buffer.alloc(MAX_PICTURE)), "x")?.picture.size, MAX_PICTURE);
});

test("the pictures used longest ago are dropped first", () => {
  const p = new Pictures(10);
  p.put("s", "a", Buffer.alloc(4));
  p.put("s", "b", Buffer.alloc(4));
  p.get("s", "a");
  p.put("s", "c", Buffer.alloc(4));
  assert.equal(p.get("s", "b"), undefined);
  assert.ok(p.get("s", "a"));
  assert.equal(p.get("other", "a"), undefined);
  // One larger than the limit is still kept until the next.
  p.put("s", "big", Buffer.alloc(20));
  assert.ok(p.get("s", "big"));
  assert.equal(p.get("s", "a"), undefined);
});

test("a picture arrives in pieces, read from the transcript once", async () => {
  const data = Buffer.alloc(PICTURE_CHUNK + 5, 7);
  let reads = 0;
  const entries = [
    { type: "assistant", uuid: "a", message: readCall, parent_tool_use_id: null },
    { type: "user", uuid: "u", message: { content: [{ type: "tool_result", tool_use_id: "tu", content: [block(data)] }] }, parent_tool_use_id: null },
  ] as unknown as SessionMessage[];
  const m = new Manager({
    root: process.cwd(),
    idleMs: 1000,
    query: () => {
      throw new Error("not used");
    },
    listSessions: async () => [{ sessionId: "s1", summary: "One", lastModified: 0, cwd: process.cwd() }],
    history: async () => {
      reads += 1;
      return entries;
    },
    baseOptions: () => ({}),
    log: new NullLog(),
    approvals: new NullLog(),
    changed: () => {},
    busy: () => {},
  });
  const [first, again] = await Promise.all([m.picture("s1", "tu:0", 0), m.picture("s1", "tu:0", 0)]);
  const last = await m.picture("s1", "tu:0", PICTURE_CHUNK);
  assert.equal(reads, 1);
  assert.deepEqual(first, again);
  assert.equal(first.size, data.length);
  assert.deepEqual(Buffer.concat([first, last].map((c) => Buffer.from(c.data, "base64"))), data);
  await assert.rejects(m.picture("s1", "tu:0", data.length), /bad offset/);
  await assert.rejects(m.picture("s1", "tu:0", -1), /bad offset/);
  await assert.rejects(m.picture("s1", "/etc/passwd", 0), /no longer/);
  await assert.rejects(m.picture("other", "tu:0", 0), /no such session/);
});
