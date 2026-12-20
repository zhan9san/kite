# Kite versus Happy

Kite keeps the part of Happy that works well, a direct encrypted link from the
phone to your Mac. It drops the agent platform that Happy puts between the
phone and Claude Code.

Checked on 2026-12-20 against Happy Agent 2026.12.4 (`slopus/happy-agent` at
`04e254367`), running on a Mac with its Claude Code harness, and the Kite
design in [design.md](design.md). Happy paths below are under
`packages/happy-providers/sources/` unless they start with `docs/`.

## What is the same

- The phone connects directly to a daemon on your Mac over Tailcat. In Happy
  this is the mobile connector (`docs/tailcat.md`).
- Phones are paired by scanning a QR code shown on the Mac.
- The daemon runs Claude Code through the Agent SDK, loading user, project and
  local settings with the `claude_code` preset prompt
  (`vendors/claudeAgent/claudeAgentConnect.ts`).
- Permission prompts reach the phone through the SDK's `canUseTool`.

## What is different

| | Happy | Kite |
| --- | --- | --- |
| Between phone and Claude Code | An agent platform | A thin pass-through |
| Conversations | Happy's SQLite | Claude Code's sessions |
| Working folder | A workspace or task folder | Your repo |
| Prompt | Adds `<happy-instructions>` | Nothing added |
| Claude Code features | Some turned off | All on |
| Claude Code binary | Bundled 2.1.321 | Your `claude` |
| SDK host features | Not used | Dialogs, forks, file rewind |
| Approvals | Happy's modes and reviewer | Claude Code's own rules |
| Phone API | Happy's full API | A few JSON frame types |
| Unpaired phones | Refused by Happy's API | Refused by Tailcat |
| Routes | Hosted relay or Tailcat | Tailcat |
| Push | Happy's relay | Firebase, sent from the Mac |
| Started by | Happy Desktop | A LaunchAgent |

### The daemon

- **Happy:** `happy-agent run` owns sessions, agents, tools and a SQLite
  database (`docs/architecture.md`). It works with many model providers.
  Claude Code is one harness, reached through an ACP adapter
  (`protocol/acp/AcpSession.ts`), and Happy's own tools are added to it over
  MCP as `mcp__happy__*`.
- **Kite:** one SDK `query()` per open session. Claude Code's events go to the
  phone unchanged, and the phone's input goes back.

### Conversations and folders

- **Happy:** conversations live in Happy's database. A chat runs in a project
  workspace or in its own task folder, `~/Happy/Tasks/<task>`
  (`docs/agents-and-collaboration.md`). The chat checked here ran in a task
  folder, so `claude --resume` in your repo did not list it.
- **Kite:** a chat is a Claude Code session in your repo, stored in
  `~/.claude/projects`. The same session can be resumed from the terminal.

### What Claude Code sees

- **Happy:**
  - Happy's instructions, about 3,300 words in the chat checked, arrive in
    `<happy-instructions>` in front of the first message
    (`protocol/acp/impl/acpPromptFromMessages.ts`). Much of it repeats
    Claude Code's own prompt.
  - Environment flags in `vendors/claude/claudeSdkPrivacyEnvironment.ts` turn
    off auto memory, the advisor tool, git instructions, away summaries and
    plugin auto-updates, among others.
  - Claude Code comes from Happy's SDK dependency, 0.3.321
    (`packages/happy-providers/package.json`), so it runs 2.1.321 while the
    terminal had 2.1.353.
  - Details are in
    [Claude Code in Happy versus the terminal](https://github.com/zhan9san/note/blob/main/Happy/claude-code-happy-vs-terminal.md).
- **Kite:** the plain `claude_code` preset, no extra flags, and the `claude`
  your terminal runs.

### SDK features for the host app

- **Happy:** the Claude Code harness passes none of `onUserDialog`,
  `onElicitation`, `enableFileCheckpointing`, `promptSuggestions` or
  `perTaskStopAffordance`, and does not call `rewindFiles()` or
  `listSessions()`. Claude Code's own dialogs and MCP questions therefore never
  reach the phone, and files cannot be rewound.
- **Kite:** uses all of them, as Claude Desktop does, including forking from
  any message with `resumeSessionAt`.

### Approvals

- **Happy:** Happy's modes decide. Read only refuses, Full access allows, and
  in Auto Happy's own reviewer answers first, then the person
  (`protocol/acp/README.md`). Chats on Happy's own loop also run in Happy's
  sandbox.
- **Kite:** Claude Code's permission rules and modes decide what needs
  approval, and every ask goes to the phone. Kite has no reviewer and no
  sandbox.

### Connection

- **Happy:**
  - Two routes: the hosted relay (Fastify and Socket.IO), which stores and
    routes encrypted data and sends push notifications (`docs/happy.md`), and
    the Tailcat mobile connector.
  - Pairing confirms four emoji on both screens. Happy starts Tailcat with no
    client allowlist, so any client with the address reaches Happy's API,
    which then accepts only a paired phone's token.
  - A phone can use Happy's full API: event streams, terminals, bridges and
    workspace tunnels (`docs/tailcat.md`).
- **Kite:**
  - Tailcat only. `tailcat serve --allow` refuses unpaired phones before Kite
    sees any data.
  - A small protocol of JSON frames.
  - Push messages without content, sent by the Mac through Firebase.

### Running it

- **Happy:** Happy Desktop, an Electron app, starts and supervises the daemon
  (`docs/happy.md`). Settings in `~/Happy/Config/happy.toml` are read at
  startup. Two problems came up here:
  - The daemon started from the desktop did not have the
    `CLAUDE_CODE_OAUTH_TOKEN` set in `~/.zshrc`.
  - The Bedrock provider, turned on automatically because `~/.aws` exists,
    hung configuration requests on an unreachable cloud metadata address.
- **Kite:** a LaunchAgent with no desktop app. The daemon captures your login
  shell's environment at startup, and it runs only Claude Code, so it has no
  other providers to configure.

## What Kite gives up

Happy does more than Kite will:

- other model providers and agents besides Claude Code;
- an iOS app and a desktop app;
- team mode with several users;
- voice;
- terminals and workspace tunnels from the phone;
- an encrypted copy of synced sessions on the relay (`docs/happy.md`). Kite
  keeps nothing off the Mac, so the Mac must be online to open a chat.

Kite trades these for running Claude Code exactly as the terminal does.
