# Kite

Use Claude Code on your Mac from your Android phone.

Kite is an Android app and a small daemon on your Mac. The daemon runs Claude
Code with your own settings, plugins and sign-in. The phone shows the chat as
it streams and answers Claude's approvals and questions. The phone never signs
in to Claude, and it reaches the Mac over
[Tailcat](https://github.com/tailscale/tailcat), so it works on mobile data
with no ports opened.

## Quick start

You need a Mac with Claude Code installed and signed in, and
[Homebrew](https://brew.sh); and a phone with Android 8.0 or later.

On the Mac:

```sh
brew install zhan9san/tap/kite
brew services start kite
kite pair
```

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

To add another Mac, set it up the same way and run `kite pair` there. On the
phone, tap the Mac's name at the top, then **Manage Macs** and **Add a Mac**.
The Mac's name switches between Macs, and **Manage Macs** also renames or
removes them.

The phone can start sessions in any folder in your home folder. To keep it to
one folder, set `root` in `~/Library/Application Support/Kite/config.json`,
for example `{ "root": "~/code" }`, then run `kite restart`.

## Updating

```sh
brew upgrade kite && kite restart
```

Then open Kite on the phone: it offers the matching update at the top of the
session list. See [Updates](docs/updates.md).

## More

- [Design](docs/design.md)
- [Development](docs/development.md)
- [Updates](docs/updates.md)

## License

[MIT](LICENSE)
