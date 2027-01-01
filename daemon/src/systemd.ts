import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { userInfo } from "node:os";
import { dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { type Paths, stablePath, SYSTEMD_UNIT, tilde } from "./paths.ts";

/** Quotes one word for a unit file, where % starts a specifier. */
function quote(text: string): string {
  return `"${text.replace(/[\\"]/g, "\\$&").replace(/%/g, "%%")}"`;
}

/**
 * The user service that runs the daemon. Stopping it ends every chat, as on a
 * Mac. OOMPolicy keeps the daemon and the other chats running when the kernel
 * kills one memory-hungry build that a chat started.
 */
export function unitFile(node: string, cli: string, kiteHome?: string): string {
  return `[Unit]
Description=Kite, Claude Code from your phone

[Service]
ExecStart=${quote(node)} ${quote(cli).replace(/\$/g, "$$$$")} daemon
${kiteHome ? `Environment=${quote(`KITE_HOME=${kiteHome}`)}\n` : ""}Restart=always
RestartSec=5
TimeoutStopSec=15
OOMPolicy=continue

[Install]
WantedBy=default.target
`;
}

/** True when a process with this /proc/<pid>/cgroup was started by the service, such as a command in a chat. */
export function inService(cgroup: string): boolean {
  return cgroup.split("\n").some((line) => line.split("/").includes(SYSTEMD_UNIT));
}

function fail(message: string): void {
  console.error(message);
  process.exitCode = 1;
}

/** Runs `systemctl --user` and returns what went wrong, or undefined when it worked. */
function systemctl(...args: string[]): string | undefined {
  // A chat's environment, and a shell from su or sudo, lack the variable systemctl finds the user's systemd by.
  const env = { ...process.env, XDG_RUNTIME_DIR: process.env.XDG_RUNTIME_DIR || `/run/user/${process.getuid!()}` };
  const result = spawnSync("systemctl", ["--user", ...args], { encoding: "utf8", env });
  if (result.error) return `systemctl could not run: ${result.error.message}. Without systemd, run kite daemon yourself.`;
  if (result.status === 0) return undefined;
  return `systemctl --user ${args.join(" ")} failed: ${result.stderr.trim() || `exit code ${result.status}`}`;
}

const isActive = () => systemctl("is-active", "--quiet", SYSTEMD_UNIT) === undefined;

export function install(paths: Paths): void {
  const cli = stablePath(fileURLToPath(new URL(import.meta.url.endsWith(".ts") ? "./cli.ts" : "./cli.js", import.meta.url)));
  mkdirSync(dirname(paths.unit), { recursive: true });
  mkdirSync(dirname(paths.config), { recursive: true, mode: 0o700 });
  writeFileSync(paths.unit, unitFile(stablePath(process.execPath), cli, process.env.KITE_HOME));
  const problem = systemctl("daemon-reload") ?? systemctl("enable", "--quiet", SYSTEMD_UNIT) ?? systemctl("restart", SYSTEMD_UNIT);
  if (problem) return fail(problem);
  console.log(`Installed ${tilde(paths.unit)}. The daemon runs now.`);
  // Without lingering, systemd stops a user's services at logout and starts them only at login.
  const user = userInfo().username;
  const linger = spawnSync("loginctl", ["--no-ask-password", "enable-linger", user], { stdio: "ignore" });
  if (linger.status === 0 || existsSync(`/var/lib/systemd/linger/${user}`)) {
    console.log("It keeps running after you log out, and starts when this computer does.");
  } else {
    console.log(`It stops when you log out. To keep it running, run: sudo loginctl enable-linger ${user}`);
  }
}

export function uninstall(paths: Paths): void {
  if (!existsSync(paths.unit)) return fail("Kite is not installed as a service.");
  const problem = systemctl("disable", "--quiet", SYSTEMD_UNIT);
  if (problem) return fail(problem);
  rmSync(paths.unit, { force: true });
  console.log("Removed the service. The daemon stops now.");
  // Last, since in a chat it ends this command too.
  const stopping = systemctl("stop", SYSTEMD_UNIT) ?? systemctl("daemon-reload");
  if (stopping) fail(stopping);
}

export function start(paths: Paths): void {
  if (!existsSync(paths.unit)) return fail("Kite is not set up as a service. Set it up with: kite install");
  if (isActive()) return console.log("Kite is already running.");
  const problem = systemctl("start", SYSTEMD_UNIT);
  if (problem) return fail(problem);
  console.log("Started.");
}

export function stop(force: boolean): void {
  if (!isActive()) return fail("Kite is not running as a service, so there is nothing to stop.");
  if (!force && inService(readFileSync("/proc/self/cgroup", "utf8"))) {
    return fail(
      "This chat runs through Kite, so stopping Kite ends it, and only this computer can start Kite again. To stop it anyway: kite stop --force",
    );
  }
  console.log("Stopping the Kite daemon and its chats. It starts again when this computer does, or with: kite start");
  const problem = systemctl("stop", SYSTEMD_UNIT);
  if (problem) return fail(problem);
  console.log("Stopped.");
}

/** systemd does both steps itself, so the restart finishes even when it ends the chat that ran this. */
export function restart(): void {
  if (!isActive()) return fail("Kite is not running as a service. Start it with: kite start");
  console.log("Restarting the Kite daemon. A phone reconnects on its own; a chat that ran this command stops here.");
  const problem = systemctl("restart", SYSTEMD_UNIT);
  if (problem) return fail(problem);
  console.log("Restarted.");
}
