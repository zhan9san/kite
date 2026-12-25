# macOS permissions

How Kite asks for macOS permissions in its own name, and keeps the answers when
it is upgraded.

## Problem

Without the launcher below, macOS asks on behalf of "node", not Kite:

- "node would like to access files in your Downloads folder."
- "Allow node to find devices on local networks"

That `node` is the daemon. launchd starts it, so macOS attributes to it
whatever it starts, including Claude sessions and their commands. Two things
are wrong:

- **The name:** nothing tells you that "node" is Kite.
- **The repeats:** macOS records a program outside an app bundle by its full
  path. Homebrew's contains the version, such as
  `/opt/homebrew/Cellar/kite/0.2.7/libexec/bin/node`, so each upgrade looks
  like a new program. The `opt` link does not help, since macOS records the
  path it resolves to.

On one Mac, macOS had separate records for the `node` of Kite 0.2.2, 0.2.3,
0.2.5 and 0.2.6.

## Solution

`Kite.app`, a small background app, starts the daemon:

```text
launchd → kite daemon → Kite.app → node → Claude sessions and their commands
```

- **A fixed identity:** the bundle ID `io.github.zhan9san.kite.daemon`. macOS
  records Kite by its ID instead of by path, and prompts say "Kite".
- **No interface:** `LSUIElement` keeps it out of the Dock.
- **Reasons in the prompts:** `Info.plist` has a usage description for each
  permission a session could need, since macOS can stop a program whose app
  gives none.
- **Free signing:** an ad hoc signature, with no Apple Developer Program.

Node, Kite's code and the Claude Agent SDK stay separate files. The formula
still downloads the SDK from Anthropic's npm package.

### The launcher

`daemon/launcher/main.c`, built for arm64 and x86_64:

1. It finds `libexec/bin/node` and `libexec/dist/cli.js` relative to itself, and
   runs only `kite daemon`. It takes no other command, so it is not a general
   way to run programs under Kite's name.
2. It starts Node as a child process and keeps running. If it replaced itself
   with Node through `exec`, macOS would see `node` again.
3. It passes `SIGTERM` on to Node and exits with Node's status, so launchd still
   restarts a daemon that crashed.

The formula's `kite` command hands `kite daemon` to `Kite.app`. The service
still runs `kite daemon`, because launchd keeps the service definition it has
loaded: this way `kite restart` is enough to move to `Kite.app`.

`kite install`, for a copy installed from source, runs Node directly, so its
prompts still say "node".

### Keeping it unchanged

An ad hoc signature identifies the exact contents of the app, so any change to
it can bring the prompts back. Every release therefore ships the same signed
`Kite.app`, committed in `daemon/launcher`:

- `Info.plist` is covered by the signature, so its version is the launcher's
  own, not Kite's.
- `daemon/scripts/package.mjs` copies the app into the release, and fails if it
  is not the one in `SHA256SUMS`. A daemon test checks the same.
- CI checks that Homebrew installs it unchanged, with a valid signature.
- When a pull request changes `daemon/launcher`, CI rebuilds the app from source
  and fails unless it gets exactly the committed bytes.

To change the launcher on purpose, run `daemon/launcher/build.sh` with the Xcode
version pinned in `.github/workflows/launcher.yml`, or the Command Line Tools of
the same version, then commit `Kite.app` and `SHA256SUMS`. Expect everyone to be
asked again.

## What you will see

- After the upgrade that adds `Kite.app`, macOS asks once more, now for "Kite".
- Later upgrades do not ask again unless the launcher changes.
- Answers can be changed in System Settings → Privacy & Security, under
  **Files & Folders** and **Local Network**.
- Denying Downloads blocks only that folder. Denying the local network can
  stop sessions from reaching devices and proxies on it.
- Unanswered prompts for "node" from an earlier version can hold back new ones
  for "Kite". Answer or close them first.

An answer covers everything the daemon runs, including sessions started from
the phone.

`Kite.app` is at `/opt/homebrew/opt/kite/Kite.app` on Apple silicon, not in
Applications. Opening it there does nothing.

## Testing

Tested on macOS 26.5 with an Apple silicon Mac, using a copy of the launcher
with its own bundle ID, in versioned folders behind an `opt` link as Homebrew
has them:

| Check | Result |
| --- | --- |
| List Downloads, and connect to a local device | One prompt each |
| Repeat both after each of two upgrades | No prompt, and access works |
| Repeat both after the old version is deleted | No prompt, and access works |
| Start through a script, as `kite daemon` does | Same as starting it directly |
| Restart as `kite restart` does | No leftover processes |
| Kill Node | launchd starts the daemon again |

One connection to the local device was refused right after a start, with the
permission granted. It did not happen again in the starts that followed.

Not tested: restarting the Mac, denying a permission and then upgrading, an
Intel Mac, and other macOS versions.

To test a change, build a copy with its own identity. Without a different
`KITE_APP_ID`, macOS confuses it with the installed Kite:

```sh
KITE_APP_ID=io.github.zhan9san.kite.test OUT=/path/to/folder daemon/launcher/build.sh
```

If a later macOS stops keeping the answers:

1. **If the path is the cause:** keep `Kite.app` at a fixed place, such as
   `~/Applications`, and replace it only when the launcher changes. The
   launcher then has to find Node through the `opt` link.
2. **If the signature is the cause:** sign with a free self-signed
   certificate, kept in the Release workflow's secrets.

## Alternatives

- **A copy of Node at a fixed path:** simpler, but prompts still say "node".
- **One file with Node, Kite and the SDK:** with an ad hoc signature, every
  release would be a new program to macOS. It would also put the SDK, whose
  license reserves all rights, inside Kite's download.
- **A Developer ID signature:** the most dependable, and it lets the launcher
  change without new prompts, but it needs the paid Apple Developer Program.
  It can be added later, at the cost of one more round of prompts.
- **A Homebrew cask in Applications:** suits an app with an interface. Without
  a Developer ID, macOS is also more likely to block the download.

## Prior art

[skhd.zig](https://github.com/jackielii/skhd.zig/blob/main/docs/CODE_SIGNING.md),
a keyboard shortcut daemon, had the same path problem. Its formula now installs
a background `skhd.app` with a fixed bundle ID and a self-signed certificate.
Its [upgrade guide](https://github.com/jackielii/skhd.zig/blob/main/docs/UPGRADING.md)
says Accessibility and Input Monitoring can still need approving again when the
program changes, which is why Kite's launcher should not change.
