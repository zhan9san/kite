import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { driftWarning, parseClaudeVersion } from "../src/claude.ts";
import { parseEnvOutput } from "../src/env.ts";
import { fromHomebrew, stablePath } from "../src/paths.ts";
import { encodeFrame, parseFrame } from "../src/protocol.ts";
import { serveArgs } from "../src/tailcat.ts";
import { VERSION } from "../src/version.ts";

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

test("stablePath goes through Homebrew's opt link when it exists", () => {
  const exists = (p: string) => p === "/usr/local/opt/node/bin/node";
  assert.equal(stablePath("/usr/local/Cellar/node/26.12.0/bin/node", exists), "/usr/local/opt/node/bin/node");
  assert.equal(stablePath("/opt/homebrew/Cellar/kite/0.1.0/libexec/cli.js", () => false), "/opt/homebrew/Cellar/kite/0.1.0/libexec/cli.js");
  assert.equal(stablePath("/Users/me/.local/share/mise/installs/node/24.15.0/bin/node", () => true), "/Users/me/.local/share/mise/installs/node/24.15.0/bin/node");
  assert.ok(fromHomebrew("/opt/homebrew/opt/kite/libexec/lib/node_modules/kite-daemon/dist/cli.js"));
  assert.ok(!fromHomebrew("/Users/me/src/github/kite/daemon/src/cli.ts"));
});

test("VERSION comes from package.json", () => {
  const pkg = JSON.parse(readFileSync(new URL("../package.json", import.meta.url), "utf8")) as { version: string };
  assert.equal(VERSION, pkg.version);
});
