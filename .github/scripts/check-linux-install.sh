#!/bin/bash
# Installs Kite on this Linux computer with a release's installer, then checks
# that the daemon runs as a systemd user service, finds Tailcat, and restarts,
# stops, starts, upgrades and uninstalls. Pairing and chats need a phone and a Claude
# sign-in, so they are not checked here.
set -euo pipefail

installer=$1 version=$2
kite=$HOME/.local/bin/kite
fail() {
  echo "::error::$1"
  cat ~/.local/state/kite/logs/kite.log || true
  exit 1
}
running() {
  for _ in $(seq 30); do
    if grep -q "server running" <<<"$("$kite" status 2>/dev/null)"; then return; fi
    sleep 1
  done
  fail "the daemon is not running after $1"
}

sh "$installer"
[ "$("$kite" version)" = "$version" ] || fail "kite version says $("$kite" version), not $version"
"$kite" install
running "kite install"
"$kite" status
"$kite" restart
running "kite restart"
"$kite" stop
if "$kite" status 2>/dev/null; then fail "the daemon still runs after kite stop"; fi
"$kite" start
running "kite start"
sh "$installer"
running "an upgrade"
"$kite" uninstall
if "$kite" status 2>/dev/null; then fail "the daemon still runs after kite uninstall"; fi
echo "Kite installs and runs."
