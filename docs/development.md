# Development

How to build and release Kite. See also the [design](design.md), the
[keys and how to recover them](keys.md) and the [spikes](spikes.md) run
before milestone 1. Everything runs from the command line.

## Set up a Mac

Claude Code must be installed and signed in. Node and `gh` come from
[mise](https://mise.jdx.dev), which downloads prebuilt binaries; Homebrew
would build them from source on an Intel Mac.

```sh
curl https://mise.run | sh
brew install tailcat
brew install --cask android-commandlinetools temurin@21
```

Add these to `~/.zshrc` and open a new terminal:

```sh
eval "$(~/.local/bin/mise activate zsh)"
export ANDROID_HOME=~/Library/Android/sdk
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
```

Then:

```sh
mise use -g node@24 gh
npm install -g markdownlint-cli
gh auth login
```

Install the Android SDK, clone, and run the checks CI runs:

```sh
yes | sdkmanager --sdk_root="$ANDROID_HOME" --licenses
sdkmanager --sdk_root="$ANDROID_HOME" "cmdline-tools;latest" \
  "platforms;android-37.0" "build-tools;36.0.0" "platform-tools"
cd ~/src/github && gh repo clone zhan9san/kite && cd kite
(cd daemon && npm install --omit=optional && npm run check && npm test)
(cd android && JAVA_HOME=$(/usr/libexec/java_home -v 21) \
  ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug)
```

- Gradle needs JDK 21, so the commands set `JAVA_HOME` themselves: a version
  manager such as mise may point it at a newer JDK.
- `--omit=optional` skips the Claude Code binary bundled with the SDK; Kite
  runs your own `claude`. `npm install` also builds `dist/`.
- On the phone, tap **Build number** seven times in Settings → About phone,
  turn on **USB debugging** in Developer options (and **Install via USB** on
  Xiaomi), connect it by USB and accept the prompt. `adb devices` lists it.
- Copy nothing from another Mac, except optionally `~/.android/debug.keystore`
  so debug builds from either Mac install over each other.

## Daemon

Run it from source with a test home, which holds its settings, socket and
logs:

```sh
cd daemon
export KITE_HOME=~/src/github/kite/.context/kite-home
node src/cli.ts daemon        # Ctrl-C stops it
node src/cli.ts pair          # in another terminal, with the same KITE_HOME
```

`KITE_MODEL` sets the model for new turns. The test daemon uses the same
Tailcat key, `kite`, as an installed one, so run `kite stop` first on a Mac
that has both, and `kite start` when you are done.

## App

```sh
cd android
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew :app:installDebug
```

The debug build is its own app, "Kite debug" (`io.github.zhan9san.kite.debug`),
so it installs next to a release. To pair it over USB without scanning, open
the link, tap **Pair** in the app, then type `y` at `kite pair`:

```sh
adb shell am start -a android.intent.action.VIEW -d "'<link from kite pair>'"
```

`LiveDaemonTest` runs the app's connection code against a real daemon. It
needs a root with a `demo` folder whose `.claude/settings.json` has
`"permissions": { "ask": ["Bash(printf:*)"] }`:

```sh
./gradlew :app:testDebugUnitTest --tests '*LiveDaemonTest' \
  -Pkite.pairLink='<link from kite pair>'
```

Type `y` at `kite pair` when it asks about the "JVM test" phone.

The tailcat-kotlin jar under `android/vendor/maven` is built from a pinned
commit by `android/tools/tailcat/build.sh`; run it only to move to a newer
commit. CI runs it on pull requests that change `android/vendor`,
`android/tools/tailcat` or `.github/workflows/tailcat-jar.yml`, and fails
unless it builds exactly the committed jar, byte for byte.

## Releasing

`daemon/package.json` holds the version of both the daemon and the app.

1. In `daemon/`, run `npm version 0.2.0 --no-git-tag-version` and merge it.
2. On a `main` that matches `origin/main`, with a clean tree:
   `git tag -a v0.2.0 -m "Kite 0.2.0" && git push origin v0.2.0`.
3. The Release workflow builds `kite.apk`, signed with the
   [release key](keys.md#release-key), `kite-daemon.tar.gz` and
   `install-linux.sh`, and publishes them on the GitHub release. It then updates `Formula/kite.rb` in
   `zhan9san/homebrew-tap` and starts the Install test workflow, which runs
   `brew install` on an Apple silicon and an Intel Mac. GitHub cancels a test
   that gets no Mac in about 15 minutes; rerun it from the Actions tab. To
   rerun the release itself for an existing tag after v0.2.6, start it there
   too.
4. `brew update && brew upgrade kite && kite restart`, then
   tap **Update** in Kite on the phone. A phone sees a release only once its
   Mac runs it; see [Updates](updates.md).

The formula only downloads and copies files; it runs no npm and compiles
nothing of Kite's:

- **Kite:** `kite-daemon.tar.gz`, packed by `daemon/scripts/package.mjs`. It
  holds the built daemon, the packages that draw the QR code, and `Kite.app`,
  which is committed and must not be rebuilt for a release: see
  [macOS permissions](mac-permissions.md#keeping-it-unchanged).
- **Agent SDK:** from npm's registry, since Anthropic's license applies to it
  and not Kite's. `daemon/scripts/formula.mjs` takes its version from
  `package.json` and checks it against `package-lock.json`.
- **Node.js 24:** the formula's `node` resource. No release changes it: move
  it to a newer 24.x in the tap, with the checksums in
  `https://nodejs.org/dist/<version>/SHASUMS256.txt`.

The formula lives only in the tap. A release changes its URLs and checksums
for Kite and the SDK, and nothing else, so a change to which files Kite ships
needs a matching change there first.

The Linux installer, `daemon/scripts/install-linux.sh`, downloads the same Kite
and Agent SDK files. `daemon/scripts/linux-installer.mjs` fills in their
versions and checksums for each release. Node.js and Tailcat are pinned in the
script itself, so move them there, with the checksums from `SHASUMS256.txt`
above and from `checksums.txt` on Tailcat's release.

## Workflow

- Each change goes on its own branch with a pull request. `main` accepts it
  only once the "CI passed" check has, which covers whichever jobs ran.
- CI runs on pull requests and on main, on GitHub-hosted runners: the
  daemon's checks and tests, and the app's build, unit tests and lint. Lint
  errors fail the build, for example a call that needs a newer Android than
  `minSdk`; its warnings do not.
- The daemon's job also installs that build on Ubuntu with the Linux installer,
  and runs each service command:
  `.github/scripts/check-linux-install.sh`.
- When a pull request changes the daemon's packaging, its dependencies or
  `.github`, CI also installs that build with the tap's formula on an Apple
  silicon Mac and starts the daemon. Other changes skip it, since GitHub's Macs
  can take many minutes to get; the Install test workflow tests every release.
- Signing keys, Firebase files and `local.properties` are ignored by
  `.gitignore` and must never be committed.
