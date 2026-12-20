import { homedir } from "node:os";
import { join } from "node:path";

/** Where the daemon keeps its state and logs. KITE_HOME moves both, for development. */
export interface Paths {
  state: string;
  logs: string;
  socket: string;
  config: string;
  devices: string;
  log: string;
  approvals: string;
  launchAgent: string;
}

export const LAUNCH_AGENT_LABEL = "io.github.zhan9san.kite";

export function kitePaths(env: NodeJS.ProcessEnv = process.env): Paths {
  const home = homedir();
  const custom = env.KITE_HOME;
  const state = custom ?? join(home, "Library", "Application Support", "Kite");
  const logs = custom ? join(custom, "logs") : join(home, "Library", "Logs", "Kite");
  return {
    state,
    logs,
    socket: join(state, "kite.sock"),
    config: join(state, "config.json"),
    devices: join(state, "devices.json"),
    log: join(logs, "kite.log"),
    approvals: join(logs, "approvals.log"),
    launchAgent: join(home, "Library", "LaunchAgents", `${LAUNCH_AGENT_LABEL}.plist`),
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
