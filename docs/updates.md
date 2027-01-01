# Updates

How Kite stays up to date on the phone and on the computer that runs its
daemon. The app is not on Google Play, so it updates itself from Kite's GitHub
releases. "The Mac" below also means a Linux computer, except where the two
differ.

## How the app finds an update

The app and the daemon share one version, from `daemon/package.json`. The Mac
sends its version in `hello` each time the app connects, and the app compares
it with its own:

- **The Mac is newer**, after [its update](#updating-the-daemon): the session list shows
  "Kite 0.2.0 is available", with **Update** and **Later**.
- **The app is newer:** the banner says how to upgrade that computer: on a Mac
  with `brew upgrade kite`, then `kite restart`, and on Linux by running the
  installer again.
- **Later** or **Hide** hides the banner until a Mac reports another version.
  With several Macs, the banner follows the current one.

The phone never checks on its own: no background job, and no request to
GitHub unless you tap **Check for updates**, below. Debug builds never offer
an update. They are a separate app, `io.github.zhan9san.kite.debug`, which
`kite.apk` would install next to instead of updating.

## Checking by hand

**About → Check for updates**, in the session list's menu, asks GitHub for
the newest release, only when tapped:

- **The Mac is newer than the app:** it offers **Update**, as the banner does.
- **A release is newer than the Mac:** it says to upgrade the Mac first. The
  app follows the Mac, so its update shows once the Mac runs that release.
- **Otherwise:** "Kite is up to date."

It reads where `https://github.com/zhan9san/kite/releases/latest` redirects
to, `…/releases/tag/v<version>`, rather than calling GitHub's API. The API
allows 60 requests an hour per address without a login, and a whole office or
mobile network often shares one address.

## How the app installs it

1. **Update** downloads the release that matches the Mac,
   `https://github.com/zhan9san/kite/releases/download/v<version>/kite.apk`,
   straight into an Android `PackageInstaller` session.
2. The first time, Android has to allow Kite to install apps. Kite opens that
   setting; turn it on, go back, and tap **Update** again.
3. Android installs the APK only if it is signed with the same
   [release key](keys.md#release-key) as the app already installed, so a
   changed or broken download is refused.
4. On Android 12 and later, Kite asks to install without a prompt, which
   Android allows when an app updates itself, though it may still ask. On
   Android 8 to 11 it always asks: tap **Install**.
5. Kite closes while it installs, and Android does not reopen it. Open Kite
   again.

If the download or the install fails, the banner shows why, with **Retry**
and **Download**, which opens the APK link in the browser to install by hand.

The app declares `REQUEST_INSTALL_PACKAGES` for this, and
`UPDATE_PACKAGES_WITHOUT_USER_ACTION` for installing without a prompt.

## Updating the daemon

Phones see the new version once they next connect to that computer.

On a Mac:

```sh
brew upgrade kite && kite restart
```

A release updates the formula in `zhan9san/tap`, so `brew upgrade` finds it.

On Linux, run the installer again:

```sh
curl -fsSL https://github.com/zhan9san/kite/releases/latest/download/install-linux.sh | sh
```

It replaces Kite only after every download matches its checksum and the new
version runs, then runs `kite restart` if the service is running.

`kite restart` asks launchd, or systemd on Linux, to stop the daemon and start
it again, so it also works from a Claude session you started on the phone, which
ends the session's turn while the phone reconnects. On a Mac, `brew services restart kite` does not: it
stops the daemon, which ends every process the daemon started, `brew` itself
included when it runs from such a session, so the daemon never starts again.

## Why this way

- **Not only through the browser:** downloading, opening the file and
  installing takes several steps, and only an app that installs itself can
  skip Android's prompt.
- **No automatic check against GitHub:** the version that matters is the
  Mac's. A newer GitHub release could be ahead of the Mac, and the app would
  then be newer than the daemon it talks to. It also keeps the phone from
  contacting anything but the Mac until you tap **Check for updates** or
  **Update**.
- **No server of Kite's own:** the APK comes from the GitHub release that the
  Release workflow publishes and checks is signed with the release key.
