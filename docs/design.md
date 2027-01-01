# Kite design

Kite lets you chat from an Android phone with the Claude Code that runs on
your Mac or Linux computer, and get the same results as typing `claude` in a
terminal there. The phone is a light client. All the work happens on the
computer, with your settings, plugins, `CLAUDE.md`, network, SSH and sign-in.

Kite began on the Mac, and "the Mac" below also means a Linux computer, except
where the two differ.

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
- iOS, several users per computer, or running Claude Code anywhere but on your
  own computers.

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

The daemon runs as a LaunchAgent, or a systemd user service on Linux, and
neither reads your shell's startup files, such as `~/.zshrc`. Happy hit this: a
GUI-started agent had no `CLAUDE_CODE_OAUTH_TOKEN` and reported "not signed in".
At startup the daemon therefore captures your login shell's environment
(`$SHELL -ilc` printing a marker and `env -0`) and passes it to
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

- **List:** `listSessions()` for folders under the root, each with its
  status: running, waiting for you, or done. The phone shows the ones waiting
  for you first, then the rest by day, and can filter by folder.
- **History:** `getSessionMessages()` when a session is opened on the phone.
- **Open:** `query({ resume })`. A session is closed with `close()` after a
  period of no activity and reopened on demand.
- **Rename and archive:** `renameSession()` and `archiveSession()`.
- **New session:** the phone's New chat picks a folder under the root, with
  recent projects first. The root is the home folder unless the daemon's
  config sets another, and the phone cannot go above it.
  - In the home folder, the picker leaves out macOS's own folders, such as
    `Library` and `Pictures`. It shows `Desktop`, `Documents` and `Downloads`
    without checking them for `.git`: macOS asks before anything looks inside
    them, and that question would wait on the Mac while its owner is on the
    phone.
  - A root that does not exist does not stop the daemon. `kite status`, the
    log and the phone say so, and sessions start once the folder appears.

Claude Code does not lock a session, so the terminal and Kite could both write
to one. When Kite does not have a session open but its transcript changed in
the last 10 minutes, the phone warns that it may be open in the terminal and
asks before opening it.

### Mac sleep

While a turn runs, the daemon holds an idle-sleep assertion, as
`caffeinate -i` does, and releases it when the turn ends, so the Mac otherwise
sleeps as usual. Closing a MacBook's lid still puts it to sleep. On Linux the
daemon does not hold off sleep.

### Forking from any message

Every message in a chat has "Fork from here", as in Claude Desktop's Code
tab. It continues the conversation from that message under a new session and
leaves the original as it was, optionally restoring files too. Forking from
any point is something Kite can do and the terminal cannot. See
[Forking from any message](forking.md).

### Reconnecting

The daemon numbers each session's events and keeps the recent ones in memory.
A reconnecting phone sends the last number it saw and gets the rest. If they
are gone, the phone reloads the history with `getSessionMessages()`.

Questions waiting for the phone (approvals, dialogs, elicitations) stay open
while the phone is away, until answered, the turn is stopped, or Claude Code's
own deadline passes.

### Sending while Claude works

The send button stays enabled while a turn runs. Kite neither holds the
message back nor stops the turn:

- The daemon adds the message to the chat at once, so it can appear in the
  middle of a reply Claude is still writing.
- It goes into the open session's input stream with no `priority`, so Claude
  Code treats it as a message typed in the terminal while Claude works: Claude
  reads it at the next break between tool calls, or it starts the next turn
  if the current one has already ended.
- If the turn ends before Claude Code reads the message, the status shows idle
  for a moment, then running again.
- Stop calls `interrupt()`, which denies the approvals and questions still
  waiting and ends the turn. It does not set `cancel_queued`, so a message
  Claude Code has not read yet stays queued and runs at once as its own turn.
  Claude may then also redo the work you stopped.
- A reopened session still shows a message Claude read in the middle of a turn.
  Claude Code stores it as a `queued_command` attachment, which the SDK returns
  as a user message.

Checked on 2026-12-25 with real sessions on Claude Code 2.1.358 and Agent SDK
0.3.358.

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
- Rewinding and forking: see [Forking from any message](forking.md).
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
| `picture` | One piece of a picture in a session's chat, from an offset |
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

### Pictures

Pictures that Claude opens or a tool returns, and ones you pasted in the
terminal, show in the chat. An `item` lists each picture's ID, type and size,
never its bytes, so a chat with many pictures still opens quickly.

- **Fetching:** the app calls `picture` when a picture comes into view, and
  gets it in pieces of 128 KB, one picture at a time. Everything shares one
  stream, so replies and pings get through between the pieces.
- **Access:** the phone names a session and a picture ID from its chat, never
  a path, so `picture` cannot read other files on the Mac.
- **Memory:** the daemon keeps the 64 MB of pictures used last and reads any
  other from the transcript again. The app keeps 32 MB, in memory only.
- **Sharing and saving:** a long press on a picture, or the buttons under a full
  screen one, share it with another app or save it to `Pictures/Kite`, as the
  Mac sent it. To share, the app writes a copy to its cache, which only the
  chosen app may read; the next share deletes copies older than a day.
- **Limits:** PNG, JPEG, GIF (its first frame) and WebP, up to 10 MB. Anything
  else shows as `[image]`, which is also all an older app shows.

Pictures linked in Claude's replies are not loaded: a local one would need
reading by path, and a web one would make the phone contact other sites.

## Connection and security

Kite is remote access to your Mac: whoever holds a paired phone can run
commands there. The design keeps that set of people to you:

- Tailcat refuses every phone that is not paired, before Kite sees a byte,
  and nothing on the Mac listens on the network.
- Pairing scans a QR code with a one-time code that expires after five
  minutes, and `kite pair` asks you to confirm the phone by a code that both
  show. `kite devices revoke` removes a phone.
- Tailcat's WireGuard encrypts everything, relayed or not. Kite adds no layer
  of its own.
- Claude credentials stay on the Mac, and Kite never answers an ask on its
  own.
- One phone can pair with several Macs: see [Several computers](several-macs.md).

See [Connection and security](security.md) for how each of these works.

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
- **Markdown:** commonmark-java with its tables, strikethrough, task list and
  autolink extensions parses Claude's replies and plans; Kite draws them in
  Compose. Tables and code blocks scroll sideways, and code blocks have a Copy
  button. Only web links open on tap. While a reply streams, a `**`, `~~` or
  backtick its last line has not closed yet is hidden. Syntax colours, math,
  Mermaid and linked pictures are left out for now.
- **Pictures:** thumbnails under the tool card, or above your message, that
  open full screen with pinch and double-tap zoom, and can be shared or saved.
  See [Pictures](#pictures).
- **Input:** text, voice dictation, and photos sent as image blocks.
- **Tailcat:** tailcat-kotlin, which needs Android 7.0 (API 24) or later and
  has no published artifact yet. Its JVM jar, built from a pinned commit with
  a fix for direct paths, is committed under `android/vendor/maven`, as
  Happy's Android app does.
- **Connection:** one Tailcat stream to the current Mac while the app is on
  screen,
  kept for 30 seconds after it leaves. The app pings every 20 seconds, or
  after 5 of silence while it expects something, and reconnects with
  backoff; the daemon drops a phone it has not heard from in
  70 seconds, since a phone that loses its network sends no goodbye.
  [Connection health](connection-health.md) covers how the app notices a
  dead connection and what it shows.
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
`install`, `uninstall`, `start`, `stop`, `restart`, `pair`, `devices`,
`status`, `logs`, `reload-env`, `version` and the internal `pipe`.

### On a Mac

It is installed from Homebrew, from the formula `kite` in `zhan9san/tap`,
which depends on Tailcat and downloads three files: the daemon, already built
by the Release workflow; the Agent SDK, from npm's registry, since Anthropic's
license applies to it and not Kite's; and the official Node.js 24 binary, since
Homebrew builds no `node` bottles for Intel Macs, and building it takes hours.
Installing copies them into place and runs no npm.
`brew services start kite` adds the LaunchAgent that starts it at login and
restarts it. `kite install` does the same for a copy installed from source.
`kite stop` unloads the LaunchAgent but keeps its file, so the daemon starts
again at the next login or with `kite start`. In a chat that Kite started it
needs `--force`, since it ends the chat and the phone cannot start Kite again.
Paths stored for later, in the LaunchAgent and in Tailcat's command, go
through Homebrew's `opt` links, so they survive upgrades. Homebrew's copy starts
the daemon through `Kite.app`, so that macOS asks for permissions in Kite's name:
see [macOS permissions](mac-permissions.md).

### On Linux

It needs systemd, glibc 2.28 or later, and x86-64 or ARM64. A release's
`install-linux.sh` downloads the same three files and Tailcat, checks each
against a checksum in the script, and puts them in
`~/.local/share/kite-daemon`, with the `kite` command in `~/.local/bin`. It
needs no root. The daemon uses the `tailcat` on your `PATH` if there is one, and
otherwise the installer's.

`kite install` adds the systemd user service `kite.service`, which restarts the
daemon if it exits. It also asks for lingering, which lets the service start at
boot and run after you log out. Some systems allow only an administrator to turn
that on, so it then prints the `loginctl` command to run. Run it as the user who
logged in: after `su` or `sudo -u`, that user's systemd may not be running.

`kite stop` stops the service until the next boot or `kite start`, and needs
`--force` in a chat that Kite started, as on a Mac. When the kernel runs out of
memory and kills a program that a chat started, the daemon and the other chats
keep running.

### Files

| | Mac | Linux |
| --- | --- | --- |
| Settings | `~/Library/Application Support/Kite` | `~/.config/kite` |
| Paired phones, host ID | `~/Library/Application Support/Kite` | `~/.local/state/kite` |
| Logs | `~/Library/Logs/Kite` | `~/.local/state/kite/logs` |

- **Settings:** `config.json`, with `root` (default `~`), `idleMinutes` (default
  15) and an optional `model`.
- **Paired phones and host ID:** `devices.json` and `host-id`.
- **Logs:** `kite.log`, and `approvals.log` with every answer given from a
  phone.
- On Linux, Kite does not read `XDG_CONFIG_HOME` or `XDG_STATE_HOME`: the
  service may not have the ones your shell sets, and the daemon and the `kite`
  command must find the same socket.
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
