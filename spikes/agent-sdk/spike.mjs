// Spike B: run the installed `claude` through the Agent SDK with Kite's
// options and check three things: plugins load, approvals come back through
// canUseTool, and forking from a message works.
//
//   npm install --omit=optional && node spike.mjs
//
// Uses Haiku and your normal Claude Code sign-in. Prints no environment
// values.

import { execFileSync } from "node:child_process";
import { mkdirSync, realpathSync, rmSync } from "node:fs";
import { join } from "node:path";
import { getSessionMessages, query } from "@anthropic-ai/claude-agent-sdk";

const MODEL = "haiku";
const here = import.meta.dirname;
const work = join(here, "work");
rmSync(work, { recursive: true, force: true });
mkdirSync(work, { recursive: true });
const cwd = realpathSync(work);

const claudePath = realpathSync(
  execFileSync("/bin/sh", ["-c", "command -v claude"], { encoding: "utf8" }).trim(),
);
const claudeVersion = execFileSync(claudePath, ["--version"], { encoding: "utf8" }).trim();

// The login environment minus the markers of a nested Claude Code session.
const env = { ...process.env, CLAUDE_AGENT_SDK_CLIENT_APP: "kite-spike/0.0.0" };
for (const name of Object.keys(env)) {
  if (name === "CLAUDECODE" || name === "AI_AGENT" || name.startsWith("CLAUDE_CODE_SSE")
    || name === "CLAUDE_CODE_ENTRYPOINT") delete env[name];
}

const baseOptions = {
  pathToClaudeCodeExecutable: claudePath,
  cwd,
  model: MODEL,
  settingSources: ["user", "project", "local"],
  systemPrompt: { type: "preset", preset: "claude_code" },
  includePartialMessages: true,
  env,
};

// One turn with a streaming input that stays open until the turn's result,
// as the daemon's will, so approvals can round-trip.
async function turn(text, options = {}) {
  let finish;
  const done = new Promise((resolve) => { finish = resolve; });
  async function* input() {
    yield { type: "user", message: { role: "user", content: text }, parent_tool_use_id: null, session_id: "" };
    await done;
  }
  const out = { init: null, result: null, sessionId: null, partials: 0 };
  for await (const msg of query({ prompt: input(), options: { ...baseOptions, ...options } })) {
    if (msg.type === "system" && msg.subtype === "init") out.init = msg;
    if (msg.type === "stream_event") out.partials += 1;
    if (msg.session_id) out.sessionId = msg.session_id;
    if (msg.type === "result") { out.result = msg; finish(); }
  }
  return out;
}

const results = [];
function check(name, pass, detail) {
  results.push({ name, pass });
  console.log(`${pass ? "PASS" : "FAIL"}  ${name}: ${detail}`);
}
const text = (r) => (r?.result?.result ?? "").trim();

console.log(`claude: ${claudeVersion} at ${claudePath}`);
console.log(`work folder: ${cwd}\n`);

try {
  // 1. Start: plugins, skills and commands load from your settings.
  const first = await turn("Reply with the single word: ready");
  const init = first.init ?? {};
  const plugins = (init.plugins ?? []).map((p) => p.name);
  check(
    "plugins load",
    plugins.length > 0,
    `${plugins.length} plugins, ${(init.skills ?? []).length} skills, `
      + `${(init.slash_commands ?? []).length} slash commands, model ${init.model}, `
      + `Claude Code ${init.claude_code_version}, permission mode ${init.permissionMode}`,
  );
  check("streamed reply", first.partials > 0 && /ready/i.test(text(first)),
    `${first.partials} partial events, reply "${text(first)}"`);

  // 2. Approval: a command that writes a file must ask through canUseTool.
  const asks = [];
  const approved = await turn(
    "Use the Bash tool to run exactly: printf kite-ok > spike.txt && cat spike.txt "
      + "Then reply with only the command's output.",
    {
      permissionMode: "default",
      canUseTool: async (toolName, input) => {
        asks.push({ toolName, command: input.command });
        return { behavior: "allow", updatedInput: input };
      },
    },
  );
  const bashAsk = asks.find((a) => a.toolName === "Bash");
  check("approval through canUseTool", Boolean(bashAsk) && /kite-ok/.test(text(approved)),
    `${asks.length} ask(s) ${JSON.stringify(asks.map((a) => a.toolName))}, reply "${text(approved)}"`);

  // 3. Fork from a message: two turns, then fork after the first.
  const a = await turn("Remember the word apple. Reply with only: OK");
  const sessionId = a.sessionId;
  await turn("Also remember the word banana. Reply with only: OK", { resume: sessionId });
  const before = await getSessionMessages(sessionId, { dir: cwd });
  // The last entry of the first turn: the last assistant message before the
  // second user prompt.
  const secondPrompt = before.findIndex((m, i) => i > 0 && m.type === "user"
    && JSON.stringify(m.message).includes("banana"));
  const forkPoint = before.slice(0, secondPrompt).filter((m) => m.type === "assistant").at(-1);
  const fork = await turn("Which words did I ask you to remember? Reply with only the words.", {
    resume: sessionId,
    resumeSessionAt: forkPoint?.uuid,
    forkSession: true,
  });
  const after = await getSessionMessages(sessionId, { dir: cwd });
  const reply = text(fork);
  check(
    "fork from a message",
    fork.sessionId && fork.sessionId !== sessionId && /apple/i.test(reply) && !/banana/i.test(reply)
      && after.length === before.length,
    `fork ${fork.sessionId === sessionId ? "reused" : "got a new"} session id, reply "${reply}", `
      + `original ${before.length} → ${after.length} messages`,
  );
} catch (error) {
  check("run", false, String(error?.message ?? error).split("\n")[0]);
}

const failed = results.filter((r) => !r.pass).length;
console.log(`\n${results.length - failed}/${results.length} passed`);
process.exitCode = failed ? 1 : 0;
