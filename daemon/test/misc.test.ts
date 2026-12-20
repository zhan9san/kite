import assert from "node:assert/strict";
import { test } from "node:test";
import { driftWarning, parseClaudeVersion } from "../src/claude.ts";
import { parseEnvOutput } from "../src/env.ts";
import { encodeFrame, parseFrame } from "../src/protocol.ts";
import { serveArgs } from "../src/tailcat.ts";

test("the environment is read after whatever the shell printed first", () => {
  const out = "Welcome!\n\0__KITE_ENV__\0PATH=/opt/bin:/usr/bin\0TOKEN=a=b\0CLAUDECODE=1\0SHLVL=2\0EMPTY=\0";
  assert.deepEqual(parseEnvOutput(Buffer.from(out)), { PATH: "/opt/bin:/usr/bin", TOKEN: "a=b", EMPTY: "" });
  assert.throws(() => parseEnvOutput("no marker"), /no environment/);
});

test("Claude Code versions and drift", () => {
  assert.equal(parseClaudeVersion("2.1.353 (Claude Code)\n"), "2.1.353");
  assert.equal(parseClaudeVersion("nothing"), undefined);
  assert.equal(driftWarning("0.3.353", "2.1.353"), undefined);
  assert.match(driftWarning("0.3.353", "2.1.360") ?? "", /built for Claude Code 2.1.353, but yours is 2.1.360/);
  assert.equal(driftWarning("0.3.353", undefined), undefined);
});

test("tailcat serve never gets an empty allow list", () => {
  assert.deepEqual(serveArgs({ key: "kite", allow: [], command: ["kite", "pipe"] }), [
    "serve",
    "--key=kite",
    "--json",
    "--full-address",
    "--allow=none",
    "--",
    "kite",
    "pipe",
  ]);
  assert.ok(serveArgs({ key: "kite", allow: ["nodekey:a", "nodekey:b"], command: ["x"] }).includes("--allow=nodekey:a,nodekey:b"));
  assert.ok(!serveArgs({ key: "new", allow: undefined, command: ["x"] }).some((a) => a.startsWith("--allow")));
});

test("frames round-trip as single lines", () => {
  const line = encodeFrame({ v: 1, type: "event", session: "s", seq: 3, body: { kind: "delta", text: "a\nb" } });
  assert.equal(line.split("\n").length, 2);
  assert.deepEqual(parseFrame(line.trim()), { v: 1, type: "event", session: "s", seq: 3, body: { kind: "delta", text: "a\nb" } });
  assert.throws(() => parseFrame("[]"));
});
