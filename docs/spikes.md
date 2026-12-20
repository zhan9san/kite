# Spikes

Each spike tested one assumption of the [design](design.md) before milestone 1
relied on it.

| Spike | Assumption | Status |
| --- | --- | --- |
| A. Tailcat | The phone reaches the Mac on mobile data | Passed |
| B. Agent SDK | Your `claude` runs fully through the SDK | Passed |
| C. Firebase | A push sent from the Mac reaches the phone | Postponed |

## Spike A: Tailcat on mobile data

Build tailcat-kotlin into the local Maven repository, then install its
Android example on the phone. Its build needs `platforms;android-36` from
`sdkmanager`.

```sh
cd ~/src/github
git clone https://github.com/slopus/tailcat-kotlin.git
cd tailcat-kotlin
export JAVA_HOME=$(/usr/libexec/java_home -v 21)
./gradlew publishKotlinMultiplatformPublicationToMavenLocal \
  publishJvmPublicationToMavenLocal publishAndroidReleasePublicationToMavenLocal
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

## Spike B: Agent SDK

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

## Spike C: Firebase from the Mac

The daemon sends a push with no content through the Firebase HTTP v1 API,
using a service account of your own Firebase project. It passes when the
phone shows a notification built by the app while the app is closed.

Postponed to milestone 3 on 2026-12-20. Until then you check Kite now and
then instead of getting pushes; see Notifications in the design. If the spike
fails, the fallback is the app keeping its own connection open in a foreground
service, or a push server of your own.
