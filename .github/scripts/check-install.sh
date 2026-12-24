#!/bin/bash
# Checks the Kite that Homebrew just installed: its own test, then that the
# daemon starts, finds Tailcat and answers. Pairing and chats need a phone and
# a Claude sign-in, so they are not checked here.
set -euo pipefail

version=$1
[ "$(kite version)" = "$version" ] || { echo "::error::kite version says $(kite version), not $version"; exit 1; }
brew test zhan9san/tap/kite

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
    exit 0
  fi
  sleep 2
done
echo "::error::the daemon did not start"
kite status || true
cat "$KITE_HOME"/logs/kite.log || true
exit 1
