// Fills in homebrew/kite.rb for a release and prints it:
//   node scripts/formula.mjs <kite-daemon.tar.gz> <its download URL>
//
// The Agent SDK's version comes from package.json, and its download must match
// the integrity in package-lock.json, so the formula ships what CI tested.
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";

const [archive, url] = process.argv.slice(2);
if (!archive || !url) throw new Error("usage: node scripts/formula.mjs <kite-daemon.tar.gz> <url>");
const read = (path) => readFileSync(new URL(path, import.meta.url), "utf8");
const sha256 = (data) => createHash("sha256").update(data).digest("hex");

const SDK = "@anthropic-ai/claude-agent-sdk";
const version = JSON.parse(read("../package.json")).dependencies[SDK];
const locked = JSON.parse(read("../package-lock.json")).packages[`node_modules/${SDK}`];
if (locked.version !== version) throw new Error(`package-lock.json has ${SDK} ${locked.version}, not ${version}`);
const sdkUrl = `https://registry.npmjs.org/${SDK}/-/claude-agent-sdk-${version}.tgz`;
const response = await fetch(sdkUrl);
if (!response.ok) throw new Error(`${sdkUrl}: ${response.status}`);
const sdk = Buffer.from(await response.arrayBuffer());
if (`sha512-${createHash("sha512").update(sdk).digest("base64")}` !== locked.integrity) {
  throw new Error(`${sdkUrl} does not match package-lock.json`);
}

const values = { URL: url, SHA256: sha256(readFileSync(archive)), SDK_URL: sdkUrl, SDK_SHA256: sha256(sdk) };
process.stdout.write(
  read("../homebrew/kite.rb").replace(/@([A-Z0-9_]+)@/g, (_, name) => {
    if (!(name in values)) throw new Error(`homebrew/kite.rb has an unknown placeholder @${name}@`);
    return values[name];
  }),
);
