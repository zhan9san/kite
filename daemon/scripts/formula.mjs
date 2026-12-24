// Points the tap's formula at a release, editing it in place:
//   node scripts/formula.mjs <kite.rb> <kite-daemon.tar.gz> <its download URL>
//
// It sets the URL and checksum of Kite's own download and of the Agent SDK's.
// The SDK's version comes from package.json, and its download must match the
// integrity in package-lock.json, so the formula ships what CI tested.
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";

const [file, archive, url] = process.argv.slice(2);
if (!file || !archive || !url) throw new Error("usage: node scripts/formula.mjs <kite.rb> <kite-daemon.tar.gz> <url>");
const json = (path) => JSON.parse(readFileSync(new URL(path, import.meta.url), "utf8"));
const sha256 = (data) => createHash("sha256").update(data).digest("hex");

const SDK = "@anthropic-ai/claude-agent-sdk";
const version = json("../package.json").dependencies[SDK];
const locked = json("../package-lock.json").packages[`node_modules/${SDK}`];
if (locked.version !== version) throw new Error(`package-lock.json has ${SDK} ${locked.version}, not ${version}`);
const sdkUrl = `https://registry.npmjs.org/${SDK}/-/claude-agent-sdk-${version}.tgz`;
const response = await fetch(sdkUrl);
if (!response.ok) throw new Error(`${sdkUrl}: ${response.status}`);
const sdk = Buffer.from(await response.arrayBuffer());
if (`sha512-${createHash("sha512").update(sdk).digest("base64")}` !== locked.integrity) {
  throw new Error(`${sdkUrl} does not match package-lock.json`);
}

/** Replaces the url and sha256 lines right after `before`, which must be there exactly once. */
function point(formula, before, indent, to, sha) {
  const lines = new RegExp(`(${before}\\n)${indent}url "[^"]+"\\n${indent}sha256 "[0-9a-f]{64}"\\n`, "g");
  if ([...formula.matchAll(lines)].length !== 1) throw new Error(`${file} has no url and sha256 after ${before}`);
  return formula.replace(lines, (_, line) => `${line}${indent}url "${to}"\n${indent}sha256 "${sha}"\n`);
}

let formula = readFileSync(file, "utf8");
formula = point(formula, '  homepage "[^"]+"', "  ", url, sha256(readFileSync(archive)));
formula = point(formula, '  resource "claude-agent-sdk" do', "    ", sdkUrl, sha256(sdk));
writeFileSync(file, formula);
