# Kite design

Kite lets you chat from an Android phone with the Claude Code that runs on
your Mac, and get the same results as typing `claude` in a terminal there. The
phone is a light client. All the work happens on the Mac, with your settings,
plugins, `CLAUDE.md`, network, SSH and sign-in.

Checked on 2026-12-20 against Claude Code 2.1.353,
`@anthropic-ai/claude-agent-sdk` 0.3.353, Tailcat v0.8.0 and tailcat-kotlin
0.1.0 at `705a868`.

## Goals

- Run the real Claude Code: the binary you use in the terminal, with every
  setting source, the plain `claude_code` system prompt and nothing added.
- A native phone interface: chat, approval cards, pickers and notifications,
  not a terminal.
- No Claude sign-in on the phone. Credentials never leave the Mac.
- Work from anywhere, with no server, VPN or account of your own: Tailcat
  connects the phone to the Mac directly.
- Share sessions with the terminal, so `claude --resume` at the desk continues
  a chat started on the phone, and the other way round.

## Non-goals

- A terminal emulator on the phone.
- Any agent logic, prompt, sandbox or reviewer of Kite's own. Claude Code's
  permission rules and modes decide what needs approval.
- iOS, several users per Mac, or running Claude Code anywhere but your Mac.

## Why not the existing options

- **SSH and tmux:** full fidelity, but a terminal interface on a phone screen
  is not usable.
- **Claude Code Remote Control:** needs a claude.ai sign-in on the phone.
- **Happy:** puts an agent platform between the phone and Claude Code. See
  [Kite versus Happy](kite-vs-happy.md).
- **Claude Desktop** shows the approach works. Its Code tab runs Claude Code
  through the Agent SDK with your user, project and local settings, the
  `claude_code` preset, and the SDK's callbacks for approvals, dialogs and MCP
  questions, and draws every prompt natively. Kite does the same for a phone.

## Architecture

```mermaid
flowchart LR
  subgraph Phone["Android phone"]
    App["Kite app + tailcat-kotlin"]
  end
  subgraph Mac["Your Mac"]
    Serve["tailcat serve"]
    Pipe["kite pipe, one per connection"]
    Daemon["Kite daemon"]
    SDK["Agent SDK query()"]
    CC["claude, your installed binary"]
    Store["~/.claude/projects transcripts"]
    Serve --> Pipe --> Daemon --> SDK --> CC --> Store
  end
  DERP["Tailcat DERP relays"]
  App <-- "WireGuard, direct" --> Serve
  App <-. "WireGuard, relayed if direct fails" .-> DERP
  DERP <-.-> Serve
```

- **Kite daemon** (Mac): opens Claude Code sessions with the Agent SDK,
  forwards their events to the phone and the phone's input back. It listens
  only on a local socket and holds no state Claude Code does not already
  keep, apart from paired devices.
- **Tailcat** (Mac and phone): an account-free WireGuard tunnel from Tailscale
  that crosses NAT on its own. The Mac runs the `tailcat` command; the app
  embeds tailcat-kotlin, so the phone needs no VPN and no Tailscale app.
  Happy's Android app uses the same pair for its direct connection.
- **Kite app** (Android): renders events, sends messages, answers approvals
  and dialogs, and calls session controls.

## Mac daemon

### Running Claude Code

Each open session is one `query()` call, with an input stream that stays open
as long as the session does. Its options:

| Option | Value | Why |
| --- | --- | --- |
| `pathToClaudeCodeExecutable` | Your `claude` | Same version as the terminal |
| `cwd` | The session's folder | Project settings and `CLAUDE.md` |
| `resume` | Session ID | Reopen an existing session |
| `settingSources` | user, project, local | All your settings and plugins |
| `systemPrompt` | `claude_code` preset | The real prompt, nothing added |
| `includePartialMessages` | On | Stream text as it arrives |
| `enableFileCheckpointing` | On | Restore files on a fork |
| `promptSuggestions` | On | Suggested next prompts |
| `perTaskStopAffordance` | On | Stop tasks one at a time |
| `permissionMode` | `auto` | Few prompts, each tool still checked |
| `askWhenAutoModeCannotCheck` | On | Unchecked calls ask the phone |
| `canUseTool` | Ask the phone | Approval and question cards |
| `onElicitation` | Ask the phone | MCP questions |
| `onUserDialog` | Ask the phone | Claude Code's own dialogs |
| `supportedDialogKinds` | Kinds the app draws | Claude Code sends only these |
| `env` | Login shell environment | Token, `PATH`, SSH agent |

- `env` also sets `CLAUDE_AGENT_SDK_CLIENT_APP` to `kite/<version>`, the SDK's
  way for an app to identify itself.
- New sessions start in auto mode. The phone switches a session between
  auto, default, accept-edits and plan with `setPermissionMode()`. It never
  offers bypass, and `allowDangerouslySkipPermissions` stays off.
- A dialog kind not in `supportedDialogKinds` is never sent; Claude Code falls
  back to its no-dialog behavior. Add kinds only when the app renders them.
- Milestone 1 leaves out `promptSuggestions`, `perTaskStopAffordance`,
  `onElicitation`, `onUserDialog` and `supportedDialogKinds`. Each comes with
  the feature that uses it in milestone 2.

### Environment and sign-in

The daemon runs as a LaunchAgent, which does not read `~/.zshrc`. Happy hit
this: a GUI-started agent had no `CLAUDE_CODE_OAUTH_TOKEN` and reported
"not signed in". At startup the daemon therefore captures your login shell's
environment (`$SHELL -ilc` printing a marker and `env -0`) and passes it to
every session. That brings in the token, `PATH`, proxies and `SSH_AUTH_SOCK`,
so Claude Code behaves as it does in your terminal.

- Variables that mark a nested Claude Code session (`CLAUDECODE`,
  `CLAUDE_CODE_ENTRYPOINT` and similar) are removed.
- The environment is held in memory only and never logged.
- `kite reload-env` re-captures it after you change your shell profile.

### Claude Code version

`pathToClaudeCodeExecutable` points at the binary `claude` resolves to, so
the phone gets the same version as the terminal. It is resolved again for each
new session, so Claude Code's auto-updates apply.

The SDK and Claude Code are released in step (SDK 0.3.N with Claude Code
2.1.N). The daemon compares the two at startup and warns when they differ by
more than a set number of releases. If a mismatch breaks the protocol, a
config option switches to the binary the SDK bundles.

### Sessions

Claude Code already stores sessions in `~/.claude/projects`. Kite reads them
through the SDK and keeps no copy:

- **List:** `listSessions()` for folders under the root, grouped by folder,
  each with its status: running, waiting for you, or done.
- **History:** `getSessionMessages()` when a session is opened on the phone.
- **Open:** `query({ resume })`. A session is closed with `close()` after a
  period of no activity and reopened on demand.
- **Rename and archive:** `renameSession()` and `archiveSession()`.
- **New session:** the phone picks a folder under the root, `~/src/github`,
  with recent folders first. The root is set in the daemon's config, and the
  phone cannot go above it.

Claude Code does not lock a session, so the terminal and Kite could both write
to one. When Kite does not have a session open but its transcript changed in
the last 10 minutes, the phone warns that it may be open in the terminal and
asks before opening it.

### Mac sleep

While a turn runs, the daemon holds an idle-sleep assertion, as
`caffeinate -i` does, and releases it when the turn ends, so the Mac otherwise
sleeps as usual. Closing a MacBook's lid still puts it to sleep.

### Forking from any message

Every message in a chat has "Fork from here". Claude Desktop's Code tab
takes the same approach: it restarts the conversation with the usual options
plus three more:

- `resume`: the original session's ID.
- `resumeSessionAt`: the UUID of the last entry of the turn to keep.
- `forkSession: true`: continue under a new session ID and leave the original
  as it was.

Details:

- The SDK turns these into
  `claude -p --resume <id> --resume-session-at <uuid> --fork-session`.
  `--resume-session-at` is not in `claude --help` and works only in headless
  mode; an interactive `claude --resume` ignores it. Forking from any point is
  something Kite can do and the terminal cannot.
- The fork is a new session. The original is unchanged and still resumes from
  the terminal or Kite.
- Message UUIDs come from `getSessionMessages()` and from streamed events.
- Fork at the last entry of the turn being kept. Claude Code refuses a cut
  that would drop part of that turn, such as a tool result it completed
  before an Esc. Passing `resumeDropsTurn`, the prompt UUID of the turn being
  dropped, makes Claude Code check that nothing else is lost. A
  refusal starts with `Resume rejected by --resume-drops-turn:`; resume the
  whole session instead of retrying, since the same request always fails.
- Forking branches only the conversation. "Fork and restore files" first calls
  `rewindFiles(userMessageId)` on the original session, which needs
  `enableFileCheckpointing`. Its `dryRun` option lists what would change, for
  the phone to show before confirming.
- Rewind in the terminal's sense is the same fork, with the phone switching the
  chat to the new session and keeping the original in the session list.

The SDK's `forkSession(sessionId, { upToMessageId, title })` is the other way:
it copies the transcript into a new session without starting Claude Code.
The copy has no file snapshots, so `rewindFiles()` cannot go back past the
fork.

### Reconnecting

The daemon numbers each session's events and keeps the recent ones in memory.
A reconnecting phone sends the last number it saw and gets the rest. If they
are gone, the phone reloads the history with `getSessionMessages()`.

Questions waiting for the phone (approvals, dialogs, elicitations) stay open
while the phone is away, until answered, the turn is stopped, or Claude Code's
own deadline passes.

## From the terminal to the phone

| Terminal | SDK | Phone |
| --- | --- | --- |
| Type, paste images | input stream | Text box, voice, photos |
| Streamed reply, tools | `includePartialMessages` | Chat, tool cards |
| Esc | `interrupt()` | Stop button |
| Stop one task | `stopTask()` | Task list |
| Permission prompt | `canUseTool` | Approval card |
| `AskUserQuestion`, plan | `canUseTool` | Question, plan card |
| Shift+Tab | `setPermissionMode()` | Mode picker |
| `/model` | `setModel()` | Model picker |
| `/` commands, skills | `supportedCommands()` | Autocomplete |
| `/resume` | `listSessions()` | Session list |
| `/rewind`, Esc Esc | `resumeSessionAt` | Fork from a message |
| `/context` | `getContextUsage()` | Context meter |
| `/mcp` | `mcpServerStatus()` | MCP screen |
| `/plugin` | `reloadPlugins()` | Plugins screen |
| Claude Code's dialogs | `onUserDialog` | Native dialog |
| MCP questions | `onElicitation` | Form |
| Terminal bell | events | Push notification |

Notes on the table:

- Slash commands are sent as message text, as in `claude -p`. Headless Claude
  Code 2.1.353 offered 55 on this Mac, including `/compact`, `/clear`,
  `/review`, `/loop`, `/usage` and every installed skill.
- Rewinding and forking: see [Forking from any message](#forking-from-any-message).
- Plugins are installed by running `claude plugin …` on the Mac, then
  `reloadPlugins()`.
- Dropped, since they belong to a terminal: themes, vim mode, the status line,
  keybindings, `/ide` and `/terminal-setup`.

## Protocol

Newline-delimited JSON frames over one Tailcat TCP stream per phone
connection. `kite pipe` copies the stream to the daemon's local socket,
`kite.sock`, which only your user can open.

```json
{ "v": 1, "id": "f12", "type": "event", "session": "uuid", "seq": 418,
  "body": {} }
```

- **Phone to daemon:** `call` frames, with `body` holding `method` and
  `params`. Each is answered by a `reply` frame with the same `id`, holding
  `ok` and `result`, or `error`.
- **Daemon to phone:** `reply` frames; `event` frames for each open session,
  numbered by `seq`; and `session` frames when a session's status changes.

| Method | What it does |
| --- | --- |
| `hello` | The Mac's name and host ID, versions and root folder |
| `ping` | Checks that the connection is alive |
| `sessions` | Sessions under the root, newest first, with their status |
| `folders` | Subfolders of a folder under the root, and recent folders |
| `new` | Starts a session in a folder with its first message |
| `open` | A snapshot of a session, or the events missed since `after` |
| `close` | Stops sending a session's events |
| `send` | Sends a message; slash commands are sent as text |
| `stop` | Interrupts the running turn |
| `answer` | Answers an approval or a question |

The pairing server accepts only `pair`, with the one-time code.

| Event | Meaning |
| --- | --- |
| `item` | Adds or replaces a message, a tool card or a notice |
| `draft`, `delta` | Text Claude is still writing: set, or extended |
| `ask`, `ask-done` | An approval or question waiting for you, and its end |
| `status` | Running, waiting for you, or idle |
| `meta` | The session's model and permission mode |
| `turn` | A turn finished, with its duration and cost |

The daemon turns Claude Code's messages into these few shapes, so the app
stays simple. Tool output is cut to 4,000 characters, a snapshot carries the
last 400 items, and subagents' own messages are left out.

## Connection and security

Kite is remote access to your Mac: whoever holds a paired phone can run
commands there. The design keeps that set of people to you.

### Tailcat on the Mac

The daemon runs `tailcat` (`brew install tailcat`) as a child process and
restarts it if it exits:

```sh
tailcat serve --key=kite --allow=<paired phone keys> exec -- kite pipe
```

- `--key=kite` is a saved server key, so the address stays the same across
  restarts and phones keep working.
- `--allow` refuses every client key that is not a paired phone, at the
  tunnel, before Kite sees a byte. A leaked address alone is not enough to
  connect.
- `exec` starts `kite pipe` for each connection with the phone's key in
  `$TAILCAT_PEER_KEY`. The pipe passes that key to the daemon, which checks
  it again and knows which device is talking.
- Nothing listens on the network. The daemon's socket is local and owner-only.

### Pairing

1. `kite pair` starts a second, short-lived Tailcat server with a new key and
   shows a QR code holding its address and a one-time code. Both expire after
   five minutes.
2. The app creates its own Tailcat client key, connects to that address and
   sends the code.
3. The daemon reads the phone's key from `$TAILCAT_PEER_KEY`, records the
   device, and replies with the main server's address and its host ID.
4. The daemon restarts the main server with the new key in `--allow`. The
   phone reconnects there from then on.

The phone's private key is encrypted with a key held in the Android Keystore.

`kite devices` lists phones. `kite devices revoke` removes one, for example a
lost phone: the daemon drops its connections and restarts the main server
without its key.

### Several Macs

One phone can pair with several Macs. It uses the same key for each, and each
Mac's `--allow` list holds that key, so pairing another Mac is the same
`kite pair` and scan.

- The app connects to one Mac at a time, the current one. The Mac's name in
  the session list's title switches to another Mac or adds one; switching
  closes the connection to the old Mac and goes to the new one's sessions.
- Each Mac has a host ID, a random value made once and kept in `host-id`. A
  phone pairing again with a Mac it already has, for example after the Mac's
  address changed, replaces that entry instead of adding a second one. It
  matches an entry by host ID, or else by address, so older daemons that send
  no host ID still match while their address stays the same.
- A Mac can be given a name on the phone, which replaces the name the Mac
  reports. Two Macs with the same name, such as "MacBook-Pro", are easy to
  tell apart that way.
- Removing a Mac on the phone only forgets it there. The Mac still accepts the
  phone until `kite devices revoke` runs on it.
- A lost or stolen phone has to be revoked on every Mac it was paired with.
- From milestone 3, a push says which Mac sent it, so opening it switches to
  that Mac.
- The protocol and the app's code call a Mac a host, so a daemon on another
  system would need no protocol change.

### Encryption and relays

Tailcat is WireGuard: the server key in the address proves the phone reached
your Mac, the `--allow` list proves the Mac is talking to a paired phone, and
the address's pre-shared key adds post-quantum protection. Kite adds no
encryption layer of its own.

Phone and Mac connect directly when they can. When they cannot, encrypted
packets go through Tailcat's free, rate-limited DERP relays, which cannot read
them. If the rate limit becomes a problem, run your own `derper` and point
both sides at it.

### Other rules

- Claude credentials stay on the Mac. The phone never has a Claude sign-in.
- Kite adds no reviewer and no sandbox, and never answers an ask on its own.
- The daemon logs each approval with the device that gave it to
  `~/Library/Logs/Kite`, without message content or environment values.
- The app can require fingerprint or face unlock to open and to approve.

## Notifications

Until milestone 3 there is no push. You open Kite now and then to check:
questions wait until you answer them, the app catches up on missed events when
it reconnects, and each session in the list shows whether it is running,
waiting for you, or done. A task that stops for an approval pauses until you
next look, so long tasks are best started in a mode that asks less, such as
accept-edits.

From milestone 3:

- **App open or turn running:** the app keeps its Tailcat connection in an
  Android foreground service with an ongoing notification.
- **App closed:** the daemon sends a Firebase Cloud Messaging message itself,
  through the Firebase HTTP v1 API with your own Firebase project, when an ask
  or a finished turn is waiting. The message has no content. The app wakes,
  connects, and builds the notification text on the phone, so Google never
  sees it. No Kite server is involved.

## Android app

Kotlin with Jetpack Compose.

- **Screens:** paired Macs, folders and sessions, chat, approvals, session
  settings (mode, model, effort), tasks, MCP servers and plugins.
- **Chat:** Markdown, streamed text, collapsible tool cards, diffs, the todo
  list, suggested next prompts, and a key row for `/` and `@`.
- **Input:** text, voice dictation, and photos sent as image blocks.
- **Tailcat:** tailcat-kotlin, which needs Android 7.0 (API 24) or later and
  has no published artifact yet. Its JVM jar, built from a pinned commit with
  a fix for direct paths, is committed under `android/vendor/maven`, as
  Happy's Android app does.
- **Connection:** one Tailcat stream to the current Mac while the app is on
  screen,
  kept for 30 seconds after it leaves. The app pings every 20 seconds and
  reconnects with backoff; the daemon drops a phone it has not heard from in
  70 seconds, since a phone that loses its network sends no goodbye.
- **Pairing:** Google Play services' code scanner reads the QR code, so the
  app needs no camera permission. The link can also be pasted or opened.
- **Install:** sideloaded from `kite.apk` on the GitHub release, package
  `io.github.zhan9san.kite`. It is signed with Kite's release key, which is
  kept on the Mac and in the repository's Actions secrets and never
  committed. Debug builds are a separate app, `io.github.zhan9san.kite.debug`.
  The app updates itself to the version the Mac runs: see
  [Updates](updates.md).
- **Language:** English, with every string in resource files so other
  languages can be added.
- **Approvals:** milestone 1 relies on the phone's lock screen. Fingerprint or
  face unlock for approvals comes in a later milestone.

## Daemon

TypeScript for Node 24 or later. Node runs the source directly during
development; releases are compiled to JavaScript, since Node will not strip
types from files under `node_modules`. It is a `kite` command with `daemon`,
`install`, `uninstall`, `pair`, `devices`, `status`, `logs`, `reload-env`,
`version` and the internal `pipe`.

It is installed from Homebrew, from the formula `kite` in `zhan9san/tap`,
which depends on Tailcat and bundles the official Node.js 24 binary: Homebrew
builds no `node` bottles for Intel Macs, and building it takes hours.
`brew services start kite` adds the LaunchAgent that starts it at login and
restarts it. `kite install` does the same for a copy installed from source.
Paths stored for later, in the LaunchAgent and in Tailcat's command, go
through Homebrew's `opt` links, so they survive upgrades.

- **Settings:** `~/Library/Application Support/Kite/config.json`, with `root`
  (default `~/src/github`), `idleMinutes` (default 15) and an optional
  `model`. Paired phones are in `devices.json` next to it, and the host ID in
  `host-id`.
- **Logs:** `~/Library/Logs/Kite`: `kite.log`, and `approvals.log` with every
  answer given from a phone.
- **Tailcat key:** the main server uses a saved key named `kite`, created on
  first run with its relay region fixed, so the phone's stored address keeps
  working.

## Milestones

1. **Talk:** the daemon behind Tailcat with pairing. The app lists sessions,
   starts one in a folder, shows a session's earlier history when it is
   opened, streams replies and tool cards, answers approvals, and stops a
   turn. Each session in the list shows its status: running, waiting for you,
   or done. Done when a Bash command approved on the phone runs on the Mac and
   its output appears in the chat, with the phone on mobile data.
2. **Parity:** modes, models, slash command autocomplete, forking from any
   message, dialogs, elicitations, images, tasks and the context meter.
3. **Notifications:** Firebase push for asks and finished turns, after
   Spike C.
4. **Polish:** `@` file mentions and a richer diff view. Several Macs came
   early, after milestone 1.

## Open questions

- How far can the SDK and the installed Claude Code drift apart before the
  protocol breaks? Test across releases before relying on the warning.
- Which dialog kinds does Claude Code send? `refusal_fallback_prompt` is the
  one the SDK documents.
- Are Tailcat's free relays fast enough for streamed replies when a direct
  path fails, or is a private `derper` needed?
- tailcat-kotlin is at 0.1.0 with no release. Pin a commit and follow its
  fixes, as Happy does.
- How much battery does the foreground connection use?
