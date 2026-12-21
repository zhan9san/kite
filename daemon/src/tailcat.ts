import { type ChildProcess, execFile, spawn } from "node:child_process";
import { createInterface } from "node:readline";
import type { Log } from "./log.ts";

/** The saved Tailcat key the main server uses, so its address never changes. */
export const KEY_NAME = "kite";

/** A Tailcat address: "tc", then a long base64url run holding the server key and the pre-shared key. */
const ADDRESS = /\btc[A-Za-z0-9_-]{40,}/g;

/**
 * Hides Tailcat addresses in a line for the log. The main address never
 * changes and carries the pre-shared key, so it must not reach a log that
 * may be pasted into a bug report.
 */
export function redactAddresses(line: string): string {
  return line.replace(ADDRESS, "tc…(address hidden)");
}

function run(file: string, args: string[], env: Record<string, string>): Promise<string> {
  return new Promise((resolve, reject) => {
    execFile(file, args, { env, timeout: 60_000 }, (error, stdout, stderr) =>
      error ? reject(new Error(`${args.join(" ")}: ${(stderr || error.message).trim()}`)) : resolve(stdout + stderr),
    );
  });
}

/** Creates the saved key on first run, pinned to the nearest relay region so the address stays the same. */
export async function ensureKey(tailcat: string, env: Record<string, string>, log: Log): Promise<void> {
  const list = await run(tailcat, ["genkey", "--list"], env);
  if (list.split(/\s+/).includes(KEY_NAME)) return;
  log.info(`creating the Tailcat key "${KEY_NAME}"`);
  await run(tailcat, ["genkey", `--key=${KEY_NAME}`, "--fixed-region"], env);
}

export interface ServerOptions {
  tailcat: string;
  env: Record<string, string>;
  /** "kite" for the main server, "new" for a one-off pairing server. */
  key: string;
  /** Allowed phone keys; undefined allows anyone (pairing only). Empty allows no one. */
  allow: string[] | undefined;
  /** The command run for each connection. */
  command: string[];
  log: Log;
  name: string;
  /** Restart when it exits on its own. */
  restart: boolean;
}

/**
 * Builds the `tailcat serve` arguments. Never passes an empty --allow, which
 * Tailcat reads as "anyone". --log puts each phone that connects or is
 * refused, and whether it came directly or through a relay, in kite.log.
 */
export function serveArgs(options: Pick<ServerOptions, "key" | "allow" | "command">): string[] {
  const args = ["serve", `--key=${options.key}`, "--json", "--full-address", "--log"];
  if (options.allow !== undefined) args.push(`--allow=${options.allow.length ? options.allow.join(",") : "none"}`);
  return [...args, "--", ...options.command];
}

/** Runs `tailcat serve`, reports its address, and restarts it if it dies. */
export class TailcatServer {
  address: string | undefined;
  private readonly options: ServerOptions;
  private child: ChildProcess | undefined;
  private stopped = false;
  private failures = 0;
  private waiters: ((address: string) => void)[] = [];
  private retry: NodeJS.Timeout | undefined;

  constructor(options: ServerOptions) {
    this.options = options;
  }

  get running(): boolean {
    return this.child !== undefined;
  }

  start(): void {
    this.stopped = false;
    if (this.child) return;
    const { tailcat, env, log, name } = this.options;
    const child = spawn(tailcat, serveArgs(this.options), { env, stdio: ["ignore", "pipe", "pipe"] });
    this.child = child;
    const started = Date.now();
    createInterface({ input: child.stdout! }).on("line", (line) => {
      try {
        const address = (JSON.parse(line) as { listenAddr?: string }).listenAddr;
        if (!address) return;
        this.address = address;
        log.info(`${name} server listening`);
        for (const waiter of this.waiters.splice(0)) waiter(address);
      } catch {
        // Not the JSON line.
      }
    });
    createInterface({ input: child.stderr! }).on("line", (line) => {
      // Tailcat prints its address on stderr too; the address arrives through --json on stdout.
      if (line.trim()) log.info(`${name} tailcat: ${redactAddresses(line.trim())}`);
    });
    child.on("error", (error) => log.error(`${name} tailcat failed to start`, error));
    child.on("exit", (code, signal) => {
      if (this.child === child) this.child = undefined;
      if (this.stopped || !this.options.restart) return;
      this.failures = Date.now() - started > 60_000 ? 1 : this.failures + 1;
      const delay = Math.min(30_000, 1000 * 2 ** (this.failures - 1));
      log.warn(`${name} tailcat exited (${signal ?? code}); restarting in ${delay / 1000}s`);
      this.retry = setTimeout(() => this.start(), delay);
    });
  }

  stop(): Promise<void> {
    this.stopped = true;
    if (this.retry) clearTimeout(this.retry);
    const child = this.child;
    this.child = undefined;
    if (!child) return Promise.resolve();
    return new Promise((resolve) => {
      const timer = setTimeout(() => child.kill("SIGKILL"), 3000);
      child.once("exit", () => {
        clearTimeout(timer);
        resolve();
      });
      child.kill("SIGTERM");
    });
  }

  async restart(allow?: string[]): Promise<void> {
    await this.stop();
    if (allow) this.options.allow = allow;
    this.address = undefined;
    this.start();
  }

  /** Waits for the server to report its address. */
  waitForAddress(timeoutMs = 30_000): Promise<string> {
    if (this.address) return Promise.resolve(this.address);
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error("Tailcat did not report an address in time")), timeoutMs);
      this.waiters.push((address) => {
        clearTimeout(timer);
        resolve(address);
      });
    });
  }
}
