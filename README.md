# Kite

Use Claude Code on your Mac or Linux computer from your Android phone.

Kite is an Android app and a small daemon on your computer. The daemon runs
Claude Code with your own settings, plugins and sign-in. The phone shows the
chat as it streams and answers Claude's approvals and questions. The phone never
signs in to Claude, and it reaches the computer over
[Tailcat](https://github.com/tailscale/tailcat), so it works on mobile data
with no ports opened.

Why "Kite"? Claude Code flies on your computer, and your phone holds the string.

| Your chats | Claude at work | Your approval |
| --- | --- | --- |
| ![Session list][sessions] | ![A chat][chat] | ![An approval card][approval] |

> [!WARNING]
> Kite is an early beta, and it is remote access to your computer: whoever holds a
> paired phone can run commands there as you. Sessions start in Claude Code's
> auto mode, so many tool calls run without asking you first. If you lose the
> phone, run `kite devices` and `kite devices revoke <id>` on the
> computer.

## Quick start

You need a computer with Claude Code installed and signed in, and a phone with
Android 8.0 or later.

On a Mac, with [Homebrew](https://brew.sh):

```sh
brew install zhan9san/tap/kite
brew services start kite
kite pair
```

On Linux, x86-64 or ARM64 with systemd and glibc 2.28 or later (RHEL 8,
Debian 10, Ubuntu 20.04):

```sh
curl -fsSL https://github.com/zhan9san/kite/releases/latest/download/install-linux.sh | sh
~/.local/bin/kite install
~/.local/bin/kite pair
```

This needs no root. If `kite install` says that Kite stops when you log out, run
the `loginctl` command it prints. If the computer reaches the internet only
through a proxy, set `HTTPS_PROXY` in your shell's startup files.

On the phone:

1. Download
   [kite.apk](https://github.com/zhan9san/kite/releases/latest/download/kite.apk)
   and open it. Let your browser install apps when Android asks.
2. Open Kite, tap **Scan QR code** and scan the code from `kite pair`.
   Scanning needs Google Play services; without it, paste the link that
   `kite pair` prints.
3. Tap **New chat**, pick a project folder and say what Claude should do.
   Approve its tool calls on the phone.

`kite status` shows what the daemon is doing, and `kite logs` follows its log.
`kite stop` stops it, and Claude's work with it, until your next login
(on Linux, the next boot) or `kite start`. Only the computer can start it again,
not the phone.

To add another computer, set it up the same way and run `kite pair` there. On
the phone, tap the computer's name at the top, then **Manage computers** and
**Add a computer**. The computer's name switches between computers, and
**Manage computers** also renames or removes them.

The phone can start sessions in any folder in your home folder. To keep it to
one folder, set `root` in `~/Library/Application Support/Kite/config.json`, or
`~/.config/kite/config.json` on Linux, for example `{ "root": "~/code" }`, then
run `kite restart`.

## Not there yet

- **Notifications:** open Kite to see whether Claude is done or waiting for
  you.
- **Switching mode or model** from the phone.
- **An app lock:** Kite relies on the phone's own screen lock.
- **`claude --resume` at the desk:** chats started on the phone may be missing
  from its list. See
  [issue 21](https://github.com/zhan9san/kite/issues/21).

## Updating

On a Mac:

```sh
brew upgrade kite && kite restart
```

On Linux, run the installer again. It restarts Kite if it is running:

```sh
curl -fsSL https://github.com/zhan9san/kite/releases/latest/download/install-linux.sh | sh
```

Then open Kite on the phone: it offers the matching update at the top of the
session list. See [Updates](docs/updates.md).

## Security

[Connection and security](docs/security.md) explains how pairing, encryption
and relays work. Please
[report a vulnerability privately](https://github.com/zhan9san/kite/security/advisories/new),
not in a public issue.

## More

- [Design](docs/design.md)
- [Development](docs/development.md)
- [Updates](docs/updates.md)
- [macOS permissions](docs/mac-permissions.md)

## License

[MIT](LICENSE)

Kite uses your own Claude Code sign-in, under
[Anthropic's terms](https://code.claude.com/docs/en/legal-and-compliance). It is
an independent project, not made by Anthropic.

[sessions]: https://github.com/user-attachments/assets/c6144cfc-8bd7-42e5-9c8f-8fad0c2ba396
[chat]: https://github.com/user-attachments/assets/c0e83b79-9c85-4c63-a71a-ac9b6b0ba424
[approval]: https://github.com/user-attachments/assets/bbc2fa22-3fb2-4af5-a4d1-d9b39e5a8898
