# Development

How to set up a Mac to build Kite, and the spikes to run before milestone 1
of the [design](design.md). Everything here is done from the command line;
Android Studio is optional.

## Tools

```sh
brew install tailcat
brew install --cask android-commandlinetools temurin@21
brew list --cask  # both casks listed; if not, read brew's error and rerun
```

Add these to `~/.zshrc`, then open a new terminal:

```sh
export ANDROID_HOME=~/Library/Android/sdk
export PATH="$ANDROID_HOME/platform-tools:$PATH"
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
```

Install the Android SDK packages and accept their licenses:

```sh
yes | sdkmanager --sdk_root="$ANDROID_HOME" --licenses
sdkmanager --sdk_root="$ANDROID_HOME" "cmdline-tools;latest" \
  "platforms;android-36" "platforms;android-37.0" "build-tools;36.0.0" \
  "platform-tools"
```

- `android-commandlinetools` provides the first `sdkmanager`. It installs its
  own copy into `$ANDROID_HOME`, which is the one on `PATH` from then on.
- Gradle refuses to build until the licenses are accepted.
- `sdkmanager` prints a warning that it is deprecated in favor of
  `android sdk`, the new Android CLI in the same folder. The commands above
  still install everything.
- The app compiles against Android 37.0, which its AndroidX libraries
  require; tailcat-kotlin's own build uses 36.
- tailcat-kotlin's Gradle, 8.14.3, cannot run on a newer JDK than 21, and a
  version manager such as mise can set `JAVA_HOME` to one in every new prompt.
  The Gradle commands below therefore set `JAVA_HOME` to JDK 21 themselves.
- Homebrew's `tailcat` was v0.7.0 on 2026-12-20, behind the v0.8.0 release.
  Happy runs 0.7.0 with tailcat-kotlin, so it works for the spikes, but 0.7.0
  has no `--qr` or `--log` flags.

Check the tools:

```sh
/usr/libexec/java_home -v 21  # the JDK 21 folder
android sdk list  # build-tools 36.0.0, platforms 36 and 37.0, platform-tools
adb version
```

## Phone

1. In Settings → About phone, tap **Build number** seven times.
2. In Developer options, turn on **USB debugging**. Some phones, such as
   Xiaomi's, also need **Install via USB**.
3. Connect the phone by USB and accept the prompt on its screen.

```sh
adb devices       # lists the phone as "device"
```

## Source

Repositories live under `~/src/github`:

```sh
cd ~/src/github
gh repo clone zhan9san/kite
git clone https://github.com/tailscale/tailcat.git
git clone https://github.com/slopus/tailcat-kotlin.git
```

tailcat-kotlin publishes no artifact yet. The app uses its JVM jar, built
from a pinned commit with one fix and committed under
`android/vendor/maven`, so neither you nor CI needs to build it. Rebuild it
only to move to a newer commit:

```sh
~/src/github/kite/android/tools/tailcat/build.sh
```

The Spike A example app is built from the tailcat-kotlin clone, which needs it
in the local Maven repository first:

```sh
cd ~/src/github/tailcat-kotlin
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew \
  publishKotlinMultiplatformPublicationToMavenLocal \
  publishJvmPublicationToMavenLocal \
  publishAndroidReleasePublicationToMavenLocal
```

## Daemon

For everyday use, install it with Homebrew and run it at login:

```sh
brew install zhan9san/tap/kite
brew services start kite
kite pair          # a QR code for the phone
kite status
```

After `brew upgrade kite`, run `brew services restart kite`: Homebrew does
not restart services itself.

To work on it, install its packages, which also builds `dist/`:

```sh
cd ~/src/github/kite/daemon
npm install --omit=optional
```

`--omit=optional` skips the Claude Code binary bundled with the SDK, since
Kite runs your own `claude`. Run it from source with a test home, so it does
not clash with the installed daemon:

```sh
export KITE_HOME=~/src/github/kite/.context/kite-home
node src/cli.ts daemon        # Ctrl-C stops it
node src/cli.ts pair          # in another terminal, with the same KITE_HOME
```

`KITE_HOME` holds the test daemon's settings, socket and logs. `KITE_MODEL`
sets the model for new turns. The first daemon creates Tailcat's saved key
`kite`. The installed daemon's settings are in
`~/Library/Application Support/Kite/config.json`, for example
`{ "root": "~/src/github" }`.

Checks, which CI also runs:

```sh
npm run check
npm test
```

### Releasing

`daemon/package.json` holds the version for both the daemon and the app.

1. Set the new version, which also updates the lockfile, and merge it to
   `main`: `npm version 0.2.0 --no-git-tag-version` in `daemon/`.
2. On a `main` that matches `origin/main`, with a clean tree, tag and push:
   `git tag -a v0.2.0 -m "Kite 0.2.0" && git push origin v0.2.0`.
3. The Release workflow checks that the tag matches the version, builds
   `kite.apk` signed with the release key, publishes the GitHub release and
   points `Formula/kite.rb` in `zhan9san/homebrew-tap` at the tag. To run it
   again for an existing tag, start it from the Actions tab with that tag.
4. On the Mac, `brew update && brew upgrade kite && brew services restart
   kite`. On the phone, install the new kite.apk.

The release key is `~/.android/kite-release.p12`, alias `kite`, with its
password in the login Keychain as "Kite release keystore". The workflow gets
them from the secrets `KITE_KEYSTORE_BASE64` and `KITE_KEYSTORE_PASSWORD`, and
refuses to publish an APK signed with any other certificate. `TAP_DEPLOY_KEY`
is a deploy key that can write only to `zhan9san/homebrew-tap`. Keep a copy of
the keystore and its password off this Mac: Android installs an update only
when it is signed with the same key, so a new key means every phone
uninstalls Kite and pairs again.

The formula also pins the Node.js 24 release it bundles, in its `node`
resource. Move it to a newer 24.x with the checksums from
`https://nodejs.org/dist/<version>/SHASUMS256.txt`. Homebrew installs npm
packages only once they are a day old, so a new SDK release can wait a day.

## App

Build it, run its tests and install it on the phone connected by USB:

```sh
cd ~/src/github/kite/android
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew :app:testDebugUnitTest :app:installDebug
```

The first build downloads Gradle 9.8.1 and the libraries. Debug builds are a
separate app, `io.github.zhan9san.kite.debug`, named "Kite debug" and signed
with the debug key in `~/.android`, so they install next to a release. A
release build is signed only when given the release key:

```sh
KITE_KEYSTORE=~/.android/kite-release.p12 \
KITE_KEYSTORE_PASSWORD="$(security find-generic-password -a kite \
  -s "Kite release keystore" -w)" ./gradlew :app:assembleRelease
```

To pair, run `kite pair` on the Mac and tap **Scan QR code** in the app. The
scanner is Google Play services' own, so the app needs no camera permission.
Over USB, the link can also be opened directly:

```sh
adb shell am start -a android.intent.action.VIEW -d "'<link from kite pair>'"
```

`LiveDaemonTest` runs the app's connection code on the Mac against a real
daemon: it pairs, starts a session, answers an approval and reconnects. It
needs a root with a `demo` folder whose `.claude/settings.json` asks before
`printf`, as `"permissions": { "ask": ["Bash(printf:*)"] }`:

```sh
./gradlew :app:testDebugUnitTest --tests '*LiveDaemonTest' \
  -Pkite.pairLink='<link from kite pair>'
```

## Workflow

- Each step of a milestone goes on its own branch with a pull request.
- CI runs on pull requests only, on GitHub-hosted Ubuntu runners: the daemon's
  type-check and tests, and the Android build and unit tests.
- A pull request is merged when CI passes, then the next step starts.
- Signing keys, Firebase files and `local.properties` are ignored by
  `.gitignore` and must never be committed.

## Spikes

Each spike tests one assumption of the design before milestone 1 relies on
it. Record each result in its section.

| Spike | Assumption | Status |
| --- | --- | --- |
| A. Tailcat | The phone reaches the Mac on mobile data | Passed |
| B. Agent SDK | Your `claude` runs fully through the SDK | Passed |
| C. Firebase | A push sent from the Mac reaches the phone | Postponed |

### Spike A: Tailcat on mobile data

Install tailcat-kotlin's Android example on the phone:

```sh
cd ~/src/github/tailcat-kotlin
JAVA_HOME=$(/usr/libexec/java_home -v 21) \
  ./gradlew -p examples/android installDebug
```

Start an echo server on the Mac. It prints a `tc…` address, and `--verbose`
logs how each peer is reached:

```sh
tailcat serve --key=new --verbose -- cat
```

Turn off the phone's Wi-Fi, open the app, and type the address into its first
field over USB, since it is too long to type by hand:

```sh
adb shell svc wifi disable
adb shell am start -n io.tailcat.example/.MainActivity
adb shell input text "<tc… address>"   # with the address field focused
```

Keep port `8080` and tap **Send hello**. The address wraps onto several
lines, so the button moves down the screen. Turn Wi-Fi back on afterwards with
`adb shell svc wifi enable`.

It passes when the app shows `hello from Android`. In the Mac's log, a
`new contact … via=derp` line means the phone came in through a relay.

Result on 2026-12-20, a Samsung SM-S721U on Android 15 using mobile data:
passed. The reply came back through Tailcat's Tokyo relay (region 304, about
104 ms from the Mac), about one second from WireGuard handshake to data. The
example closes its connection after each hello, so a direct path had no time
to form. Whether direct paths work needs a long-lived connection, which
milestone 1 has.

### Spike B: Agent SDK

A small script runs your installed `claude` through the Agent SDK with the
options in the design, using a cheap model. It passes when:

- the session's start message lists your plugins and skills;
- a tool call comes back through `canUseTool` and runs after it is allowed;
- `resume`, `resumeSessionAt` and `forkSession` create a fork whose history
  ends at the chosen message, while the original is unchanged.

The script is `spikes/agent-sdk/spike.mjs`. It needs the same sign-in your
terminal `claude` uses, such as `CLAUDE_CODE_OAUTH_TOKEN`, in the environment:

```sh
cd ~/src/github/kite/spikes/agent-sdk
npm install --omit=optional   # skips the SDK's bundled Claude Code
node spike.mjs
```

- The approval check sets `permissionMode: "default"` and runs a command that
  writes a file, because Claude Code may run read-only commands without
  asking.
- Sessions it creates are ordinary Claude Code sessions for the `work` folder,
  stored in `~/.claude/projects`.

Result on 2026-12-20, Claude Code 2.1.353, SDK 0.3.353 and Haiku 5.5: 4 of 4
passed.

- 8 plugins, 24 skills and 59 slash commands loaded, and a rule from the user
  `CLAUDE.md` showed in every reply.
- Replies streamed as partial events.
- The Bash command asked once through `canUseTool`, ran after it was allowed,
  and its output came back.
- The fork got a new session ID and remembered only the word from before the
  fork point. The original session still had its 4 messages.

### Spike C: Firebase from the Mac

The daemon sends a push with no content through the Firebase HTTP v1 API,
using a service account of your own Firebase project. It passes when the
phone shows a notification built by the app while the app is closed.

Postponed to milestone 3 on 2026-12-20. Until then you check Kite now and
then instead of getting pushes; see Notifications in the design. If the spike
fails, the fallback is the app keeping its own connection open in a foreground
service, or a push server of your own.
