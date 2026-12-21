# Forking from any message

Part of the [design](design.md), checked on 2026-12-20 against Claude Code
2.1.353, `@anthropic-ai/claude-agent-sdk` 0.3.353, Tailcat v0.8.0 and
tailcat-kotlin 0.1.0 at `705a868`.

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
