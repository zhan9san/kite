// Checks that Kite.app is exactly the app recorded in SHA256SUMS. Its ad hoc
// signature identifies its bytes, so any difference could make macOS ask every
// user for permissions again. See docs/mac-permissions.md.
import { createHash } from "node:crypto";
import { accessSync, constants, readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

/** Throws unless the files of `<folder>/Kite.app` are those in `<folder>/SHA256SUMS`. */
export function checkLauncher(folder) {
  const actual = readdirSync(join(folder, "Kite.app"), { recursive: true, withFileTypes: true })
    .filter((entry) => !entry.isDirectory())
    .map((entry) => join(entry.parentPath, entry.name))
    .map((path) => `${createHash("sha256").update(readFileSync(path)).digest("hex")}  ${path.slice(folder.length).replace(/^\//, "")}`)
    .sort();
  const recorded = readFileSync(join(folder, "SHA256SUMS"), "utf8").trim().split("\n").sort();
  if (actual.join("\n") !== recorded.join("\n")) throw new Error("Kite.app is not the app in launcher/SHA256SUMS");
  accessSync(join(folder, "Kite.app", "Contents", "MacOS", "Kite"), constants.X_OK);
}
