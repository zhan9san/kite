import { execFile } from "node:child_process";
import { readFile, realpath } from "node:fs/promises";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { which } from "./env.ts";

export interface ClaudeInfo {
  /** Your `claude`, resolved through symlinks, or undefined to use the SDK's bundled one. */
  path: string | undefined;
  version: string | undefined;
  sdkVersion: string;
  /** Set when the SDK and Claude Code are from different releases. */
  warning: string | undefined;
}

export async function sdkVersion(): Promise<string> {
  const entry = fileURLToPath(import.meta.resolve("@anthropic-ai/claude-agent-sdk"));
  const pkg = JSON.parse(await readFile(join(dirname(entry), "package.json"), "utf8")) as { version: string };
  return pkg.version;
}

/** "2.1.353 (Claude Code)" → "2.1.353". */
export function parseClaudeVersion(output: string): string | undefined {
  return /(\d+\.\d+\.\d+)/.exec(output)?.[1];
}

/**
 * SDK 0.3.N ships with Claude Code 2.1.N. Returns a warning when the patch
 * numbers differ, since the SDK and the CLI then speak different releases.
 */
export function driftWarning(sdk: string, cli: string | undefined): string | undefined {
  if (!cli) return undefined;
  const s = sdk.split(".")[2];
  const c = cli.split(".")[2];
  if (s === undefined || c === undefined || s === c) return undefined;
  return `Agent SDK ${sdk} is built for Claude Code 2.1.${s}, but yours is ${cli}. Update one to match.`;
}

function run(file: string, args: string[], env: Record<string, string>): Promise<string> {
  return new Promise((resolve, reject) => {
    execFile(file, args, { env, timeout: 20_000 }, (error, stdout) => (error ? reject(error) : resolve(stdout)));
  });
}

export async function findClaude(env: Record<string, string>): Promise<ClaudeInfo> {
  const sdk = await sdkVersion();
  const found = await which("claude", env.PATH);
  if (!found) return { path: undefined, version: undefined, sdkVersion: sdk, warning: "claude was not found on your login shell's PATH" };
  const path = await realpath(found);
  let version: string | undefined;
  try {
    version = parseClaudeVersion(await run(path, ["--version"], env));
  } catch {
    version = undefined;
  }
  return { path, version, sdkVersion: sdk, warning: driftWarning(sdk, version) };
}
