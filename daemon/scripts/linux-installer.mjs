// Writes a release's Linux installer from install-linux.sh:
//   node scripts/linux-installer.mjs <kite-daemon.tar.gz> <its download URL> <install-linux.sh>
//
// The Agent SDK's version and checksum come from package-lock.json, so the
// installer ships what CI tested.
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";

const [archive, url, out] = process.argv.slice(2);
if (!archive || !url || !out) throw new Error("usage: node scripts/linux-installer.mjs <kite-daemon.tar.gz> <url> <install-linux.sh>");
const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");

const SDK = "@anthropic-ai/claude-agent-sdk";
const { version, dependencies } = JSON.parse(read("../package.json"));
const locked = JSON.parse(read("../package-lock.json")).packages[`node_modules/${SDK}`];
if (locked.version !== dependencies[SDK]) throw new Error(`package-lock.json has ${SDK} ${locked.version}, not ${dependencies[SDK]}`);
if (!locked.integrity.startsWith("sha512-")) throw new Error(`package-lock.json has no SHA-512 for ${SDK}`);

const values = {
  VERSION: version,
  DAEMON_URL: url,
  DAEMON_SHA256: createHash("sha256").update(readFileSync(archive)).digest("hex"),
  SDK_VERSION: locked.version,
  SDK_SHA512: Buffer.from(locked.integrity.slice("sha512-".length), "base64").toString("hex"),
};
let script = read("install-linux.sh");
for (const [name, value] of Object.entries(values)) {
  if (!script.includes(`'@${name}@'`)) throw new Error(`install-linux.sh has no @${name}@`);
  if (value.includes("'")) throw new Error(`${name} has a quote in it`);
  script = script.replace(`'@${name}@'`, () => `'${value}'`);
}
writeFileSync(out, script, { mode: 0o755 });
