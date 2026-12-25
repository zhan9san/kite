// Packs the built daemon for Homebrew: node scripts/package.mjs <kite-daemon.tar.gz>
//
// The archive holds dist/, package.json, Kite's license, the few MIT packages
// that draw the pairing QR code, and Kite.app, the launcher that gives Kite its
// own name in macOS permission prompts. The Agent SDK is not in it: its
// license is Anthropic's, so the formula in zhan9san/homebrew-tap downloads it
// from npm's registry.
import { execFileSync } from "node:child_process";
import { cpSync, existsSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { checkLauncher } from "./launcher.mjs";

/** qrcode and what it loads at run time; yargs is only for its own command. */
const PACKAGES = ["qrcode", "dijkstrajs", "pngjs"];

const out = process.argv[2];
if (!out) throw new Error("usage: node scripts/package.mjs <kite-daemon.tar.gz>");
const daemon = fileURLToPath(new URL("..", import.meta.url));
if (!existsSync(join(daemon, "dist", "cli.js"))) throw new Error("dist/ is missing; run npm run build first");
const launcher = join(daemon, "launcher");
checkLauncher(launcher);

const scratch = mkdtempSync(join(tmpdir(), "kite-package-"));
try {
  const root = join(scratch, "kite-daemon");
  cpSync(join(daemon, "dist"), join(root, "dist"), { recursive: true });
  cpSync(join(launcher, "Kite.app"), join(root, "Kite.app"), { recursive: true });
  cpSync(join(daemon, "package.json"), join(root, "package.json"));
  cpSync(join(daemon, "..", "LICENSE"), join(root, "LICENSE"));
  for (const name of PACKAGES) {
    cpSync(join(daemon, "node_modules", name), join(root, "node_modules", name), {
      recursive: true,
      filter: (path) => !/\/(coverage|test)$/.test(path),
    });
  }
  // COPYFILE_DISABLE keeps macOS from adding its own ._ files.
  execFileSync("tar", ["-czf", resolve(out), "-C", scratch, "kite-daemon"], { env: { ...process.env, COPYFILE_DISABLE: "1" }, stdio: "inherit" });
} finally {
  rmSync(scratch, { recursive: true, force: true });
}
