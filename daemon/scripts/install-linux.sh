#!/bin/sh
# Installs or upgrades Kite's daemon on Linux, for the user who runs it:
#   curl -fsSL https://github.com/zhan9san/kite/releases/latest/download/install-linux.sh | sh
#
# It puts Kite, the Agent SDK, Node.js and Tailcat in ~/.local/share/kite-daemon
# and the kite command in ~/.local/bin, and needs no root. Every download must
# match a checksum below. linux-installer.mjs fills in the @...@ values.
set -eu

VERSION='@VERSION@'
DAEMON_URL='@DAEMON_URL@'
DAEMON_SHA256='@DAEMON_SHA256@'
# Anthropic's own license applies to the SDK, so it comes from Anthropic's npm package.
SDK_VERSION='@SDK_VERSION@'
SDK_SHA512='@SDK_SHA512@'
# From https://nodejs.org/dist/v<version>/SHASUMS256.txt
NODE_VERSION=24.24.0
NODE_SHA256_x64=dde10a3a9dc4b3a942ecd0aef322dd9ed3ad869eebe7988cfba8101efd6ea937
NODE_SHA256_arm64=b6f6681e3560e4d61ffbcd6686e25640624276f4b6b28015647bbeee0fb9a5a8
# From the release's checksums.txt at https://github.com/tailscale/tailcat/releases
TAILCAT_VERSION=0.8.0
TAILCAT_SHA256_amd64=46a243659c28249f42702ecad4af136a388d5c8f7a77a7eaaa77f98495d5ba61
TAILCAT_SHA256_arm64=15146751ae42730c93fa13ebf609c462c8d167bcfda0b67f8f9c337eb4981e99

fail() {
  echo "install-linux.sh: $1" >&2
  exit 1
}

# fetch <url> <sha256sum or sha512sum> <checksum> <file>
fetch() {
  echo "Downloading $1"
  curl -fsSL --retry 3 -o "$4" "$1" || fail "could not download $1"
  echo "$3  $4" | "$2" -c - > /dev/null 2>&1 || fail "$1 does not match its checksum"
}

# In a function, so a download of this script that is cut short does nothing.
main() {
  [ "$(uname -s)" = Linux ] || fail "this is for Linux. On a Mac: brew install zhan9san/tap/kite"
  case $(uname -m) in
    x86_64) node_arch=x64 node_sha=$NODE_SHA256_x64 tailcat_arch=amd64 tailcat_sha=$TAILCAT_SHA256_amd64 ;;
    aarch64) node_arch=arm64 node_sha=$NODE_SHA256_arm64 tailcat_arch=arm64 tailcat_sha=$TAILCAT_SHA256_arm64 ;;
    *) fail "Kite has no build for $(uname -m)" ;;
  esac
  for tool in curl tar gzip sha256sum sha512sum; do
    command -v "$tool" > /dev/null || fail "$tool is missing; install it first"
  done

  share=$HOME/.local/share
  app=$share/kite-daemon
  kite=$HOME/.local/bin/kite
  if [ -e "$app" ] && [ ! -f "$app/dist/cli.js" ]; then fail "$app exists but is not Kite's; move it away first"; fi
  if [ -e "$kite" ] && ! grep -q kite-daemon "$kite"; then fail "$kite is another program; move it away first"; fi

  mkdir -p "$share" "$HOME/.local/bin"
  # Next to where it ends up, so moving it into place is one rename.
  work=$(mktemp -d "$share/.kite-install.XXXXXX")
  trap 'rm -rf "$work"' EXIT
  trap 'exit 1' HUP INT TERM
  new=$work/kite-daemon
  sdk=$new/node_modules/@anthropic-ai/claude-agent-sdk

  fetch "$DAEMON_URL" sha256sum "$DAEMON_SHA256" "$work/daemon.tgz"
  fetch "https://registry.npmjs.org/@anthropic-ai/claude-agent-sdk/-/claude-agent-sdk-$SDK_VERSION.tgz" sha512sum "$SDK_SHA512" "$work/sdk.tgz"
  node=node-v$NODE_VERSION-linux-$node_arch
  fetch "https://nodejs.org/dist/v$NODE_VERSION/$node.tar.gz" sha256sum "$node_sha" "$work/node.tgz"
  fetch "https://github.com/tailscale/tailcat/releases/download/v$TAILCAT_VERSION/tailcat_${TAILCAT_VERSION}_linux_$tailcat_arch.tar.gz" \
    sha256sum "$tailcat_sha" "$work/tailcat.tgz"

  tar -xzf "$work/daemon.tgz" --no-same-owner -C "$work"
  rm -rf "$new/Kite.app" # the Mac's launcher
  mkdir -p "$sdk" "$new/bin" "$new/licenses/node" "$new/licenses/tailcat"
  tar -xzf "$work/sdk.tgz" --no-same-owner --strip-components=1 -C "$sdk"
  tar -xzf "$work/node.tgz" --no-same-owner -C "$work" "$node/bin/node" "$node/LICENSE"
  mv "$work/$node/bin/node" "$new/bin/node"
  mv "$work/$node/LICENSE" "$new/licenses/node/"
  tar -xzf "$work/tailcat.tgz" --no-same-owner -C "$new/licenses/tailcat" tailcat LICENSE
  mv "$new/licenses/tailcat/tailcat" "$new/bin/tailcat"
  "$new/bin/node" "$new/dist/cli.js" version > /dev/null \
    || fail "Node.js $NODE_VERSION does not run here. It needs glibc 2.28 or later, as in RHEL 8, Debian 10 and Ubuntu 20.04."

  if [ -e "$app" ]; then mv "$app" "$work/old"; fi
  mv "$new" "$app"
  cat > "$work/kite" <<'EOF'
#!/bin/sh
exec "$HOME/.local/share/kite-daemon/bin/node" "$HOME/.local/share/kite-daemon/dist/cli.js" "$@"
EOF
  chmod 755 "$work/kite"
  mv "$work/kite" "$kite"
  echo "Installed Kite $VERSION."

  command=kite
  case ":$PATH:" in *":$HOME/.local/bin:"*) ;; *) command=$kite ;; esac
  XDG_RUNTIME_DIR=${XDG_RUNTIME_DIR:-/run/user/$(id -u)}
  export XDG_RUNTIME_DIR
  if systemctl --user is-active --quiet kite.service 2> /dev/null; then
    rm -rf "$work" # a chat that runs this ends with the restart
    "$kite" restart
  else
    echo "Start it, now and at boot, with: $command install"
    echo "Then pair a phone with:          $command pair"
  fi
}

main
