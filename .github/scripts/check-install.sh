#!/bin/bash
# Checks the Kite that Homebrew just installed: its own test, that Kite.app is
# the committed one with its signature intact, then that the daemon starts
# through it, finds Tailcat and answers. Pairing and chats need a phone and a
# Claude sign-in, so they are not checked here.
set -euo pipefail

version=$1
[ "$(kite version)" = "$version" ] || { echo "::error::kite version says $(kite version), not $version"; exit 1; }
brew test zhan9san/tap/kite

sums="$(cd "$(dirname "$0")/../.." && pwd)/daemon/launcher/SHA256SUMS"
prefix=$(brew --prefix zhan9san/tap/kite)
[ -d "$prefix/Kite.app" ] || { echo "::error::the formula did not install Kite.app"; exit 1; }
(cd "$prefix" && shasum -a 256 -c "$sums")
codesign --verify --strict "$prefix/Kite.app"

# A Unix socket's path must be short, so not under $RUNNER_TEMP.
KITE_HOME=$(mktemp -d /tmp/kite.XXXX)
export KITE_HOME
echo "{\"root\":\"$KITE_HOME\"}" > "$KITE_HOME/config.json"
kite daemon &
daemon=$!
trap 'kill $daemon 2>/dev/null || true' EXIT
for _ in $(seq 30); do
  if kite status 2>/dev/null | tee "$KITE_HOME/status.txt" | grep -q "server running"; then
    cat "$KITE_HOME/status.txt"
    ps -o command= -p $daemon | grep -q "Kite.app/Contents/MacOS/Kite" \
      || { echo "::error::kite daemon did not start Kite.app"; exit 1; }
    exit 0
  fi
  sleep 2
done
echo "::error::the daemon did not start"
kite status || true
cat "$KITE_HOME"/logs/kite.log || true
exit 1
