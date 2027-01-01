import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { EventEmitter } from "node:events";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import type { Socket } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, test } from "node:test";
import { fileURLToPath } from "node:url";
import { driftWarning, parseClaudeVersion } from "../src/claude.ts";
import { Answers } from "../src/daemon.ts";
import { parseEnvOutput } from "../src/env.ts";
import { Log } from "../src/log.ts";
import { fromHomebrew, kitePaths, LAUNCH_AGENT_LABEL, loadedService, servicePid, servicePlist, stablePath, startedBy } from "../src/paths.ts";
import { encodeFrame, parseFrame } from "../src/protocol.ts";
import { inService, unitFile } from "../src/systemd.ts";
import { redactAddresses, serveArgs } from "../src/tailcat.ts";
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
    "--log",
    "--allow=none",
    "--",
    "kite",
    "pipe",
  ]);
  assert.ok(serveArgs({ key: "kite", allow: ["nodekey:a", "nodekey:b"], command: ["x"] }).includes("--allow=nodekey:a,nodekey:b"));
  assert.ok(!serveArgs({ key: "new", allow: undefined, command: ["x"] }).some((a) => a.startsWith("--allow")));
});

const ADDRESS = "tcp" + "Ab_-9".repeat(49);

test("Tailcat addresses never reach the log", () => {
  assert.equal(
    redactAddresses(`# 🐈 Server listening with saved key "kite": ${ADDRESS}`),
    '# 🐈 Server listening with saved key "kite": tc…(address hidden)',
  );
  assert.equal(redactAddresses("# Selected bootstrap relay region 304, Tokyo"), "# Selected bootstrap relay region 304, Tokyo");
});

test("addresses an earlier version logged are hidden", () => {
  const scratch = mkdtempSync(join(tmpdir(), "kite-log-"));
  after(() => rmSync(scratch, { recursive: true, force: true }));
  const file = join(scratch, "kite.log");
  writeFileSync(file, `a info main tailcat: # listening: ${ADDRESS}\nb info paired Pixel\n`);
  const log = new Log(file, false);
  log.scrub(redactAddresses);
  assert.equal(readFileSync(file, "utf8"), "a info main tailcat: # listening: tc…(address hidden)\nb info paired Pixel\n");
  new Log(join(scratch, "missing.log"), false).scrub(redactAddresses);
});

test("a CLI's answers go to the question waiting for them", async () => {
  const socket = new EventEmitter() as unknown as Socket;
  const answers = new Answers(socket);
  answers.put("dropped: nobody asked");
  const first = answers.next();
  answers.put('{"confirm":true}');
  assert.equal(await first, '{"confirm":true}');
  const second = answers.next();
  socket.emit("close");
  assert.equal(await second, undefined);
  assert.equal(await answers.next(), undefined);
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

test("kite restart finds the LaunchAgent that runs the daemon", () => {
  assert.equal(loadedService((label) => label === "sh.brew.kite"), "sh.brew.kite");
  assert.equal(loadedService((label) => label === "homebrew.mxcl.kite"), "homebrew.mxcl.kite");
  assert.equal(loadedService((label) => label === LAUNCH_AGENT_LABEL), LAUNCH_AGENT_LABEL);
  assert.equal(loadedService(() => false), undefined);
});

test("kite start finds the LaunchAgent to load", () => {
  assert.match(servicePlist((path) => path.endsWith("/sh.brew.kite.plist")) ?? "", /\/Library\/LaunchAgents\/sh\.brew\.kite\.plist$/);
  assert.ok(servicePlist((path) => path.endsWith(`/${LAUNCH_AGENT_LABEL}.plist`)));
  assert.equal(servicePlist(() => false), undefined);
});

test("kite stop knows when the daemon started it", () => {
  assert.equal(servicePid("gui/501/sh.brew.kite = {\n\tstate = running\n\n\tpid = 200\n\tlast exit code = 0\n}"), 200);
  assert.equal(servicePid("gui/501/sh.brew.kite = {\n\tstate = not running\n}"), undefined);
  const processes = "    1     0\n  200     1\n  210   200\n  220   210\n  300     1\n";
  assert.ok(startedBy(220, 200, processes));
  assert.ok(!startedBy(300, 200, processes));
  assert.ok(!startedBy(999, 200, processes));
  assert.ok(!startedBy(5, 200, "5 6\n6 5\n"));
});

test("each system keeps Kite's files where its programs do, unless KITE_HOME is set", () => {
  const mac = kitePaths({}, "darwin");
  assert.match(mac.config, /\/Library\/Application Support\/Kite\/config\.json$/);
  assert.match(mac.log, /\/Library\/Logs\/Kite\/kite\.log$/);
  const linux = kitePaths({ XDG_STATE_HOME: "/elsewhere" }, "linux");
  assert.match(linux.socket, /\/\.local\/state\/kite\/kite\.sock$/);
  assert.match(linux.log, /\/\.local\/state\/kite\/logs\/kite\.log$/);
  assert.match(linux.config, /\/\.config\/kite\/config\.json$/);
  for (const platform of ["darwin", "linux"] as const) {
    const custom = kitePaths({ KITE_HOME: "/k" }, platform);
    assert.deepEqual([custom.socket, custom.config, custom.log], ["/k/kite.sock", "/k/config.json", "/k/logs/kite.log"]);
  }
});

test("the systemd unit quotes paths", () => {
  const unit = unitFile("/home/me/100% $x/node", '/home/me/a "b" $x/cli.js', "/k %h");
  assert.match(unit, /^ExecStart="\/home\/me\/100%% \$x\/node" "\/home\/me\/a \\"b\\" \$\$x\/cli\.js" daemon$/m);
  assert.match(unit, /^Environment="KITE_HOME=\/k %%h"$/m);
  assert.doesNotMatch(unitFile("/n", "/c"), /Environment/);
});

test("kite stop knows a chat's commands by their control group", () => {
  assert.ok(inService("0::/user.slice/user-1000.slice/user@1000.service/app.slice/kite.service\n"));
  assert.ok(!inService("0::/user.slice/user-1000.slice/session-3.scope\n"));
  assert.ok(!inService("0::/system.slice/not-kite.service\n"));
});

test("a command says so when the daemon is not running, without a stack trace", () => {
  const home = mkdtempSync(join(tmpdir(), "kite-"));
  after(() => rmSync(home, { recursive: true, force: true }));
  const cli = fileURLToPath(new URL("../src/cli.ts", import.meta.url));
  const result = spawnSync(process.execPath, [cli, "status"], { encoding: "utf8", env: { ...process.env, KITE_HOME: home } });
  assert.equal(result.stderr, "The Kite daemon is not running. Start it with: kite start\n");
  assert.equal(result.status, 1);
});
