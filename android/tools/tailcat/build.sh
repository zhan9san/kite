#!/usr/bin/env bash
# Builds tailcat-kotlin's JVM jar from a pinned commit into the repo-local
# Maven repository the app resolves io.tailcat from (android/vendor/maven).
# The JVM jar works on Android too: it compiles the same common and
# JVM-and-Android sources, using only JDK sockets and kotlin-stdlib.
#
# tailcat-kotlin publishes no artifact yet. Run this only when changing the
# commit or the patches, then commit vendor/maven. CI runs it on every push to
# main and on pull requests that change vendor/, tools/tailcat/ or the
# workflows, and fails unless it builds exactly the committed jar.
#
# patches/*.patch are applied in order and counted in the version (-p<n>).
# 0001 makes STUN requests in the format Tailscale's servers answer, without
# which direct paths are never found; it comes from slopus/happy (MIT).
# Drop a patch once tailcat-kotlin has the fix.
set -euo pipefail
COMMIT=705a8682c5ff954b8758f8fa9d91168e9d4612d1
SOURCE="${TAILCAT_SOURCE:-https://github.com/slopus/tailcat-kotlin.git}"
here="$(cd "$(dirname "$0")" && pwd)"
android="$(cd "$here/../.." && pwd)"
patches=("$here"/patches/*.patch)
[ -e "${patches[0]}" ] || patches=()
VERSION=0.1.0-${COMMIT:0:7}${patches:+-p${#patches[@]}}
work="$android/build/tailcat-kotlin"
rm -rf "$work"
git clone --quiet "$SOURCE" "$work"
git -C "$work" checkout --quiet "$COMMIT"
for patch in "${patches[@]}"; do git -C "$work" apply "$patch"; done
(cd "$work" && JAVA_HOME="${JAVA_HOME_21:-$(/usr/libexec/java_home -v 21 2>/dev/null || echo "${JAVA_HOME:-}")}" ./gradlew --no-daemon -q jvmTest jvmJar)
dest="$android/vendor/maven/io/tailcat/tailcat-kotlin/$VERSION"
rm -rf "$android/vendor/maven/io/tailcat/tailcat-kotlin"
mkdir -p "$dest"
cp "$work/build/libs/tailcat-kotlin-jvm-0.1.0.jar" "$dest/tailcat-kotlin-$VERSION.jar"
cat > "$dest/tailcat-kotlin-$VERSION.pom" <<POM
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>io.tailcat</groupId>
  <artifactId>tailcat-kotlin</artifactId>
  <version>$VERSION</version>
  <description>slopus/tailcat-kotlin $COMMIT with ${#patches[@]} patch(es) from tools/tailcat/patches, JVM variant</description>
  <licenses><license><name>BSD-3-Clause</name></license></licenses>
</project>
POM
cp "$work/LICENSE" "$android/vendor/maven/io/tailcat/LICENSE"
(cd "$dest" && shasum -a 256 "tailcat-kotlin-$VERSION.jar" > SHA256SUMS)
echo "io.tailcat:tailcat-kotlin:$VERSION"
