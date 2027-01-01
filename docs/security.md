# Connection and security

Part of the [design](design.md), checked on 2026-12-20 against Claude Code
2.1.353, `@anthropic-ai/claude-agent-sdk` 0.3.353, Tailcat v0.8.0 and
tailcat-kotlin 0.1.0 at `705a868`.

Kite is remote access to your Mac or Linux computer: whoever holds a paired
phone can run commands there. The design keeps that set of people to you. "The
Mac" below also means a Linux computer.

## Tailcat on the Mac

The daemon runs `tailcat`, which Homebrew or the Linux installer brings, as a
child process and restarts it if it exits:

```sh
tailcat serve --key=kite --log --allow=<paired phone keys> exec -- kite pipe
```

- `--key=kite` is a saved server key, so the address stays the same across
  restarts and phones keep working.
- `--allow` refuses every client key that is not a paired phone, at the
  tunnel, before Kite sees a byte. A leaked address alone is not enough to
  connect.
- `exec` starts `kite pipe` for each connection with the phone's key in
  `$TAILCAT_PEER_KEY`. The pipe passes that key to the daemon, which checks
  it again and knows which device is talking.
- `--log` writes a line to `kite.log`, in [Kite's logs](design.md#files), for
  each phone that connects or is refused, with its key and whether it came directly or
  through a relay. A refused key that is not one of yours means someone has
  the address.
- Nothing listens on the network. The daemon's socket is local and owner-only.

## Pairing

1. `kite pair` starts a second, short-lived Tailcat server with a new key and
   shows a QR code holding its address and a one-time code. Both expire after
   five minutes. Only one `kite pair` runs at a time.
2. The app creates its own Tailcat client key, connects to that address and
   sends the code.
3. The daemon reads the phone's key from `$TAILCAT_PEER_KEY`. `kite pair`
   shows the phone's name and a code made from its key, the first 8 bytes in
   hex, and asks whether to pair it. The app shows the same code for its own
   key. Anyone who saw the QR code could have used it first, so you type `y`
   only when the two codes match. Any other answer refuses the phone, and the
   QR code is then used up.
4. The daemon records the device and replies with the main server's address
   and its host ID.
5. The daemon restarts the main server with the new key in `--allow`. The
   phone reconnects there from then on.

A `kite://pair` link opened from outside the app, such as from a web page,
asks before pairing: any page or app can open one, and a paired Mac gets
everything sent from Kite. Scanning or pasting in the app pairs at once.

The phone's private key is encrypted with a key held in the Android Keystore.

`kite devices` lists phones. `kite devices revoke` removes one, for example a
lost phone: the daemon drops its connections and restarts the main server
without its key.

One phone can pair with several Macs: see [Several computers](several-macs.md).

## Encryption and relays

Tailcat is WireGuard: the server key in the address proves the phone reached
your Mac, the `--allow` list proves the Mac is talking to a paired phone, and
the address's pre-shared key adds post-quantum protection. Kite adds no
encryption layer of its own.

Phone and Mac connect directly when they can. When they cannot, encrypted
packets go through Tailcat's free, rate-limited DERP relays, which cannot read
them. If the rate limit becomes a problem, run your own `derper` and point
both sides at it.

## Other rules

- Claude credentials stay on the Mac. The phone never has a Claude sign-in.
- Kite adds no reviewer and no sandbox, and never answers an ask on its own.
- The daemon logs each approval with the device that gave it to
  `approvals.log`, without message content or environment values.
- Tailcat addresses never reach the log. The main address never changes and
  carries the pre-shared key, and a log may end up in a bug report. The
  daemon also hides addresses that versions up to 0.2.2 wrote.
- Phone names lose control characters before they are saved, printed or
  logged.
- The app has no lock of its own yet: anyone who can unlock the phone can open
  Kite and approve. Use a screen lock.
