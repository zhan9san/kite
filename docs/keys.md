# Keys and recovery

What each key and secret is for, and what to do if one is lost or leaked.
Back up only the release key and its password, off this Mac, for example in a
password manager. The other keys are quicker to replace than to keep safe in
a second place. None of them ever goes in the repository.

## Release key

`~/.android/kite-release.p12`, alias `kite`, with its password in the login
Keychain as "Kite release keystore". It signs `kite.apk`: Android installs an
update over Kite only when it is signed with the same key. The Release
workflow has copies in the secrets `KITE_KEYSTORE_BASE64` and
`KITE_KEYSTORE_PASSWORD`, which can be replaced but not read back, and refuses
to publish an APK signed with any other certificate. The certificate's SHA-256,
also `CERT_SHA256` in `release.yml`, is:

```text
9F:B4:16:60:1D:52:11:7C:95:4E:C9:A9:10:0B:BC:3C:9E:E0:09:13:A5:84:E2:24:D2:A8:97:D0:09:1D:7D:F5
```

Back it up as text, which fits in a password manager's secure note. Copy each
of these, paste it into the backup, then clear the clipboard with
`echo | pbcopy`:

```sh
base64 -i ~/.android/kite-release.p12 | pbcopy
security find-generic-password -a kite -s "Kite release keystore" -w | pbcopy
```

To restore it, copy the base64 text from the backup and run the first two
lines. The third asks for the password, twice, and saves it in the Keychain.
The last must print the SHA-256 above.

```sh
pbpaste | base64 -d > ~/.android/kite-release.p12
chmod 600 ~/.android/kite-release.p12
security add-generic-password -U -a kite -s "Kite release keystore" -w
KS_PASS="$(security find-generic-password -a kite \
  -s "Kite release keystore" -w)" keytool -list -v -storetype PKCS12 \
  -keystore ~/.android/kite-release.p12 -storepass:env KS_PASS | grep SHA256
```

To build a signed release locally, in `android/`:

```sh
KITE_KEYSTORE=~/.android/kite-release.p12 \
KITE_KEYSTORE_PASSWORD="$(security find-generic-password -a kite \
  -s "Kite release keystore" -w)" ./gradlew :app:assembleRelease
```

- **Lost from this Mac only:** restore it from the backup. Until then the
  workflow still signs releases; only local release builds stop.
- **Lost everywhere, or leaked:** a leaked key lets someone build an APK that
  installs over Kite. Make a new key, replace both secrets and `CERT_SHA256`,
  and release. Every phone then uninstalls Kite, installs the new APK and
  pairs again.

To make a new key, enter a new password at each prompt:

```sh
keytool -genkeypair -storetype PKCS12 -keystore ~/.android/kite-release.p12 \
  -alias kite -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Kite"
security add-generic-password -U -a kite -s "Kite release keystore" -w
base64 -i ~/.android/kite-release.p12 \
  | gh secret set KITE_KEYSTORE_BASE64 -R zhan9san/kite
security find-generic-password -a kite -s "Kite release keystore" -w \
  | tr -d '\n' | gh secret set KITE_KEYSTORE_PASSWORD -R zhan9san/kite
```

## Tap deploy key

The secret `TAP_DEPLOY_KEY` is the private half of a deploy key on
`zhan9san/homebrew-tap`, titled "kite release workflow", which can write to
that repository only. The Release workflow pushes formula updates with it. No
other copy exists.

- **Lost:** the workflow's formula update fails. Make a new key.
- **Leaked:** whoever has it can change any formula or cask in the tap, which
  runs on the next `brew install` or `brew upgrade`. Delete the deploy key
  first, then make a new one.

To delete it, find its id, then remove it:

```sh
gh api repos/zhan9san/homebrew-tap/keys --jq '.[] | "\(.id) \(.title)"'
gh api -X DELETE repos/zhan9san/homebrew-tap/keys/<id>
```

To make a new one, in a scratch folder under `.context/`:

```sh
ssh-keygen -t ed25519 -N "" -C "kite release workflow" -f key
gh api repos/zhan9san/homebrew-tap/keys -f title="kite release workflow" \
  -f key="$(cat key.pub)" -F read_only=false
gh secret set TAP_DEPLOY_KEY -R zhan9san/kite < key
rm key key.pub
```

## Computer's Tailcat key

`~/Library/Application Support/tailcat/keys/kite.private.json`, or
`~/.config/tailcat/keys/kite.private.json` on Linux, made with a fixed region
the first time the daemon starts. It is the computer's identity, and the address
phones dial comes from it.

- **Lost:** the daemon makes a new key, with a new address. Run `kite pair`
  and scan it on each phone, which replaces that Mac's old entry.
- **Leaked:** someone could pose as the Mac to a phone. Delete it with
  `tailcat genkey --key=kite --delete`, run `kite restart`, and
  pair each phone again. On Linux, the installer's `tailcat` is
  `~/.local/share/kite-daemon/bin/tailcat`.

## Phone's Tailcat key

Made by the app when it first pairs, and kept in its private storage, which
is excluded from backups. It is stored encrypted with an AES key that the
Android Keystore holds, in StrongBox when the phone has it, and never lets
leave the phone. From Android 9 that AES key works only while the phone is
unlocked, so a copy of the app's files is no use on its own. The phone's key
is its identity, the same for every Mac it pairs with: each daemon accepts
only paired phones. Removing a Mac in the app keeps it.

- **Lost**, for example on a new phone, after the app's data is cleared, or
  when the Keystore loses the AES key and the app says to pair again: pair
  again with each Mac, and on each remove the old entry with
  `kite devices revoke <id>`.
- **Leaked, or the phone is stolen:** run `kite devices revoke <id>` straight
  away on every Mac the phone was paired with. Each daemon drops that phone's
  connections and stops accepting its key. `approvals.log`, in
  [Kite's logs](design.md#files) on each Mac, shows what any phone approved
  there.

## Settings and paired phones

`config.json`, `devices.json` and `host-id`, in the folders that the
[design](design.md#files) lists. None is secret: `devices.json` holds
public keys only, and `host-id` is a random value that lets phones recognize
the Mac. If they are lost, set `root` again and pair each phone again; phones
still recognize the Mac by its address and replace its old entry.

## Debug key

`~/.android/debug.keystore` signs "Kite debug". If it is lost, the Android
build tools make a new one; uninstall Kite debug before installing the next
debug build.
