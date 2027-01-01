import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, realpathSync, rmSync, symlinkSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, test } from "node:test";
import type { SDKSessionInfo } from "@anthropic-ai/claude-agent-sdk";
import { NullLog } from "../src/log.ts";
import { isInside, Manager, type ManagerDeps, RECENT_MS } from "../src/manager.ts";

const scratch = realpathSync(mkdtempSync(join(tmpdir(), "kite-test-")));
after(() => rmSync(scratch, { recursive: true, force: true }));

const root = join(scratch, "github");
mkdirSync(join(root, "kite", ".git"), { recursive: true });
mkdirSync(join(root, "group", "app"), { recursive: true });
mkdirSync(join(root, ".hidden"), { recursive: true });
mkdirSync(join(scratch, "outside"), { recursive: true });
symlinkSync(join(scratch, "outside"), join(root, "escape"));

function manager(sessions: SDKSessionInfo[], deps: Partial<ManagerDeps> = {}) {
  return new Manager({
    root,
    idleMs: 1000,
    query: () => {
      throw new Error("not used");
    },
    listSessions: async () => sessions,
    history: async () => [],
    baseOptions: () => ({}),
    log: new NullLog(),
    approvals: new NullLog(),
    changed: () => {},
    busy: () => {},
    ...deps,
  });
}

test("isInside", () => {
  assert.equal(isInside("/a/b", "/a/b"), true);
  assert.equal(isInside("/a/b", "/a/b/c"), true);
  assert.equal(isInside("/a/b", "/a/bc"), false);
  assert.equal(isInside("/a/b", "/a"), false);
  assert.equal(isInside("/a/b", "/a/b/..c"), true);
});

test("folders stay under the root, even through symlinks", async () => {
  const m = manager([]);
  assert.equal(await m.resolveFolder(""), root);
  assert.equal(await m.resolveFolder("group/app"), join(root, "group", "app"));
  await assert.rejects(m.resolveFolder(".."), /outside the root/);
  await assert.rejects(m.resolveFolder("escape"), /outside the root/);
  await assert.rejects(m.resolveFolder("../outside"), /outside the root/);
  await assert.rejects(m.resolveFolder("missing"));
});

test("the folder picker lists visible folders and marks git repos", async () => {
  const now = Date.now();
  const m = manager([
    { sessionId: "s1", summary: "One", lastModified: now, cwd: join(root, "group", "app") },
    { sessionId: "s2", summary: "Two", lastModified: now - 1000, cwd: join(root, "kite") },
  ]);
  const top = await m.folders("");
  assert.deepEqual(
    top.dirs.map((d) => [d.name, d.git]),
    [
      ["group", false],
      ["kite", true],
    ],
  );
  assert.deepEqual(top.recent, ["group/app", "kite"]);
  const group = await m.folders("group");
  assert.deepEqual(group.dirs, [{ name: "app", path: "group/app", git: false }]);
});

test("in the home folder, the picker leaves out macOS's own folders and doesn't look inside guarded ones", async () => {
  const home = join(scratch, "home");
  for (const dir of ["Desktop/.git", "Documents", "Library", "Movies", "Pictures", "code/kite/.git", "code/Library"]) {
    mkdirSync(join(home, dir), { recursive: true });
  }
  const m = manager([], { root: home, home });
  const top = await m.folders("");
  assert.deepEqual(
    top.dirs.map((d) => [d.name, d.git]),
    [
      ["code", false],
      ["Desktop", false],
      ["Documents", false],
    ],
  );
  const code = await m.folders("code");
  assert.deepEqual(
    code.dirs.map((d) => [d.name, d.git]),
    [
      ["kite", true],
      ["Library", false],
    ],
  );
});

test("a missing root fails with its name, and is found once it appears", async () => {
  const later = join(scratch, "later");
  const m = manager([], { root: later });
  await assert.rejects(m.list(), /the root folder .*later does not exist on this computer/);
  mkdirSync(later);
  assert.deepEqual(await m.list(), []);
});

test("sessions outside the root are hidden, and recent outside changes are flagged", async () => {
  const now = Date.now();
  const m = manager([
    { sessionId: "a", summary: "In root, just changed", lastModified: now - 1000, cwd: join(root, "kite") },
    { sessionId: "b", summary: "In root, old", lastModified: now - RECENT_MS - 1000, cwd: join(root, "kite") },
    { sessionId: "c", summary: "Elsewhere", lastModified: now, cwd: join(scratch, "outside") },
    { sessionId: "d", customTitle: "Named", summary: "x", lastModified: now - 5000 },
  ]);
  const list = await m.list();
  assert.deepEqual(
    list.map((s) => [s.id, s.title, s.folder, s.recent, s.status]),
    [
      ["a", "In root, just changed", "kite", true, "idle"],
      ["b", "In root, old", "kite", false, "idle"],
    ],
  );
});

test("opening an unknown session fails", async () => {
  const m = manager([]);
  await assert.rejects(m.open("nope", () => {}), /no such session/);
});

test("two opens at once share one session, and history loads once", async () => {
  let loads = 0;
  const now = Date.now();
  const m = new Manager({
    root,
    idleMs: 1000,
    query: () => {
      throw new Error("not used");
    },
    listSessions: async () => [{ sessionId: "s", summary: "S", lastModified: now, cwd: join(root, "kite"), gitBranch: "main" }],
    history: async () => {
      loads += 1;
      return [{ type: "user" as const, uuid: "u", session_id: "s", parent_tool_use_id: null, parent_agent_id: null, message: { content: "hi" } }];
    },
    baseOptions: () => ({}),
    log: new NullLog(),
    approvals: new NullLog(),
    changed: () => {},
    busy: () => {},
  });
  await m.list();
  const [a, b] = await Promise.all([m.open("s", () => {}), m.open("s", () => {})]);
  assert.equal(m.sessions.size, 1);
  assert.equal(loads, 1);
  assert.equal(m.sessions.get("s")!.subscribers.size, 2);
  assert.deepEqual(a.snapshot?.items, [{ kind: "user", id: "u", text: "hi" }]);
  assert.deepEqual(b.snapshot?.items, a.snapshot?.items);
  assert.equal(a.snapshot?.session.branch, "main");
});
