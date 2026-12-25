#!/bin/bash
# Builds and signs Kite.app, the launcher Homebrew's service starts.
#
# Run this only when the launcher has to change, then commit Kite.app and
# SHA256SUMS. Its ad hoc signature identifies these exact bytes, so a new build
# can make macOS ask every user for permissions again. Releases copy the
# committed app and never build it. See docs/mac-permissions.md.
#
# KITE_APP_ID and OUT build a copy with another bundle ID elsewhere, for tests.
set -euo pipefail
cd "$(dirname "$0")"
out="${OUT:-.}"
app="$out/Kite.app"

rm -rf "$app"
mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
cp Info.plist "$app/Contents/Info.plist"
cp Kite.icns "$app/Contents/Resources/Kite.icns"
test_flags=()
if [ -n "${KITE_APP_ID:-}" ]; then
  # Local network privacy also knows a program by its build UUID, which a hash
  # of the binary sets, so a test build must not be identical to the real one.
  test_flags=("-DKITE_TEST_ID=\"$KITE_APP_ID\"")
  plutil -replace CFBundleIdentifier -string "$KITE_APP_ID" "$app/Contents/Info.plist"
  plutil -replace CFBundleDisplayName -string "${KITE_APP_NAME:-Kite test}" "$app/Contents/Info.plist"
  plutil -replace CFBundleName -string "${KITE_APP_NAME:-Kite test}" "$app/Contents/Info.plist"
fi
xcrun clang -Os -Wall -Wextra -Werror -arch arm64 -arch x86_64 -mmacosx-version-min=13.0 \
  ${test_flags[@]+"${test_flags[@]}"} -o "$app/Contents/MacOS/Kite" main.c
xattr -cr "$app"
codesign --force --sign - "$app"
codesign --verify --strict "$app"
(cd "$out" && find Kite.app -type f | LC_ALL=C sort | xargs shasum -a 256 > SHA256SUMS)
