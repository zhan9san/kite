import { appendFileSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname } from "node:path";

/** Appends timestamped lines to a file, and to stderr when run in a terminal. */
export class Log {
  readonly file: string;
  private readonly echo: boolean;

  constructor(file: string, echo = process.stderr.isTTY === true) {
    this.file = file;
    this.echo = echo;
    mkdirSync(dirname(file), { recursive: true, mode: 0o700 });
  }

  info(message: string): void {
    this.write("info", message);
  }

  warn(message: string): void {
    this.write("warn", message);
  }

  error(message: string, error?: unknown): void {
    const detail = error instanceof Error ? `: ${error.message}` : error === undefined ? "" : `: ${String(error)}`;
    this.write("error", message + detail);
  }

  /** Rewrites what the log already holds, for example to hide what an earlier version wrote. */
  scrub(change: (text: string) => string): void {
    try {
      const text = readFileSync(this.file, "utf8");
      const changed = change(text);
      if (changed !== text) writeFileSync(this.file, changed, { mode: 0o600 });
    } catch {
      // No log yet.
    }
  }

  private write(level: string, message: string): void {
    const line = `${new Date().toISOString()} ${level} ${message}\n`;
    try {
      appendFileSync(this.file, line, { mode: 0o600 });
    } catch {
      // A full disk must not stop the daemon.
    }
    if (this.echo) process.stderr.write(line);
  }
}

/** A log that drops everything, for tests. */
export class NullLog extends Log {
  constructor() {
    super("/dev/null", false);
  }
}
