import { spawn } from "node:child_process";
import { userInfo } from "node:os";

const MARKER = "\0__KITE_ENV__\0";

/**
 * Markers that tell Claude Code it is running inside another Claude Code, and
 * shell bookkeeping that means nothing to a new process.
 */
const DROPPED = new Set([
  "CLAUDECODE",
  "CLAUDE_CODE_ENTRYPOINT",
  "CLAUDE_CODE_SSE_PORT",
  "OLDPWD",
  "PWD",
  "SHLVL",
  "_",
]);

/** Parses the output of `printf MARKER; env -0`, ignoring anything the shell's startup files print first. */
export function parseEnvOutput(output: Buffer | string): Record<string, string> {
  const text = typeof output === "string" ? output : output.toString("utf8");
  const start = text.lastIndexOf(MARKER);
  if (start < 0) throw new Error("the login shell printed no environment");
  const env: Record<string, string> = {};
  for (const entry of text.slice(start + MARKER.length).split("\0")) {
    const equals = entry.indexOf("=");
    if (equals <= 0) continue;
    const key = entry.slice(0, equals);
    if (!DROPPED.has(key)) env[key] = entry.slice(equals + 1);
  }
  return env;
}

/**
 * The environment a new Terminal window gets: runs your login shell as an
 * interactive login shell, starting from a minimal environment so nothing
 * from the daemon's own parent leaks in. Values are never logged.
 */
export function loginShellEnv(timeoutMs = 20_000): Promise<Record<string, string>> {
  const user = userInfo();
  const shell = process.env.SHELL || user.shell || (process.platform === "darwin" ? "/bin/zsh" : "/bin/bash");
  const base: Record<string, string> = {
    HOME: user.homedir,
    USER: user.username,
    LOGNAME: user.username,
    SHELL: shell,
    // What a login starts from; on Linux nothing later is sure to add /usr/local/bin.
    PATH: process.platform === "darwin" ? "/usr/bin:/bin:/usr/sbin:/sbin" : "/usr/local/bin:/usr/bin:/bin:/usr/local/sbin:/usr/sbin:/sbin",
    TERM: "dumb",
    LANG: process.env.LANG || "en_US.UTF-8",
  };
  if (process.env.TMPDIR) base.TMPDIR = process.env.TMPDIR;
  return new Promise((resolve, reject) => {
    const child = spawn(shell, ["-ilc", "printf '\\0__KITE_ENV__\\0'; exec /usr/bin/env -0"], {
      cwd: user.homedir,
      env: base,
      stdio: ["ignore", "pipe", "ignore"],
    });
    const chunks: Buffer[] = [];
    const timer = setTimeout(() => {
      child.kill("SIGKILL");
      reject(new Error(`the login shell (${shell}) did not finish in ${timeoutMs / 1000}s`));
    }, timeoutMs);
    child.stdout.on("data", (chunk: Buffer) => chunks.push(chunk));
    child.on("error", (error) => {
      clearTimeout(timer);
      reject(error);
    });
    child.on("close", () => {
      clearTimeout(timer);
      try {
        resolve(parseEnvOutput(Buffer.concat(chunks)));
      } catch (error) {
        reject(error);
      }
    });
  });
}

/** Finds an executable on a PATH. */
export async function which(name: string, path: string | undefined): Promise<string | undefined> {
  const { access, constants } = await import("node:fs/promises");
  const { join } = await import("node:path");
  for (const dir of (path ?? "").split(":")) {
    if (!dir) continue;
    const candidate = join(dir, name);
    try {
      await access(candidate, constants.X_OK);
      return candidate;
    } catch {
      // Not in this folder.
    }
  }
  return undefined;
}
