import { existsSync } from "node:fs";
import { homedir } from "node:os";
import { join } from "node:path";

/** Where the daemon keeps its state and logs. KITE_HOME moves both, for development. */
export interface Paths {
  state: string;
  logs: string;
  socket: string;
  config: string;
  devices: string;
  hostId: string;
  log: string;
  approvals: string;
  launchAgent: string;
  /** The systemd user service, on Linux. */
  unit: string;
}

export const LAUNCH_AGENT_LABEL = "io.github.zhan9san.kite";
export const SYSTEMD_UNIT = "kite.service";

/** The LaunchAgents that can run the daemon: Homebrew's, under its current and its older name, and kite install's. */
export const SERVICE_LABELS = ["sh.brew.kite", "homebrew.mxcl.kite", LAUNCH_AGENT_LABEL];

/** The first of [SERVICE_LABELS] that launchd has loaded, if any. */
export function loadedService(isLoaded: (label: string) => boolean): string | undefined {
  return SERVICE_LABELS.find(isLoaded);
}

/** The plist of the first of [SERVICE_LABELS] set up to run at login, if any, loaded or not. */
export function servicePlist(exists: (path: string) => boolean = existsSync): string | undefined {
  return SERVICE_LABELS.map((label) => join(homedir(), "Library", "LaunchAgents", `${label}.plist`)).find(exists);
}

/** The process ID of a running service, from what `launchctl print` says about it. */
export function servicePid(printed: string): number | undefined {
  const match = /^\s*pid = (\d+)$/m.exec(printed);
  return match ? Number(match[1]) : undefined;
}

/** True when [pid] is [ancestor] or was started by it, going by the output of `ps -axo pid=,ppid=`. */
export function startedBy(pid: number, ancestor: number, processes: string): boolean {
  const parents = new Map(processes.trim().split("\n").map((line) => line.trim().split(/\s+/).map(Number) as [number, number]));
  const seen = new Set<number>();
  for (let p: number | undefined = pid; p !== undefined && !seen.has(p); p = parents.get(p)) {
    if (p === ancestor) return true;
    seen.add(p);
  }
  return false;
}

/**
 * On Linux these are the XDG defaults. The XDG variables are not read: the
 * service may not have the ones your shell sets, and the daemon and the kite
 * command must agree on where the socket is.
 */
export function kitePaths(env: NodeJS.ProcessEnv = process.env, platform: NodeJS.Platform = process.platform): Paths {
  const home = homedir();
  const custom = env.KITE_HOME;
  const mac = platform === "darwin";
  const state = custom ?? (mac ? join(home, "Library", "Application Support", "Kite") : join(home, ".local", "state", "kite"));
  const logs = !custom && mac ? join(home, "Library", "Logs", "Kite") : join(state, "logs");
  const config = custom || mac ? state : join(home, ".config", "kite");
  return {
    state,
    logs,
    socket: join(state, "kite.sock"),
    config: join(config, "config.json"),
    devices: join(state, "devices.json"),
    hostId: join(state, "host-id"),
    log: join(logs, "kite.log"),
    approvals: join(logs, "approvals.log"),
    launchAgent: join(home, "Library", "LaunchAgents", `${LAUNCH_AGENT_LABEL}.plist`),
    unit: join(home, ".config", "systemd", "user", SYSTEMD_UNIT),
  };
}

/** Replaces the home folder with ~ for display. */
export function tilde(path: string): string {
  const home = homedir();
  return path === home || path.startsWith(home + "/") ? "~" + path.slice(home.length) : path;
}

export function untilde(path: string): string {
  return path === "~" || path.startsWith("~/") ? homedir() + path.slice(1) : path;
}

/**
 * Homebrew keeps each version in its own folder, such as
 * /usr/local/Cellar/node/26.12.0, and deletes it after an upgrade. The opt
 * link, /usr/local/opt/node, always points at the current version, so paths
 * stored for later use go through it.
 */
export function stablePath(path: string, exists: (path: string) => boolean = existsSync): string {
  const match = /^(.*)\/Cellar\/([^/]+)\/[^/]+\/(.+)$/.exec(path);
  if (!match) return path;
  const opt = `${match[1]}/opt/${match[2]}/${match[3]}`;
  return exists(opt) ? opt : path;
}

/** True when this copy of Kite was installed by Homebrew. */
export function fromHomebrew(path: string): boolean {
  return /\/Cellar\/kite\/|\/opt\/kite\//.test(path);
}
