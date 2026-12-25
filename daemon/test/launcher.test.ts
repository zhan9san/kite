import assert from "node:assert/strict";
import { appendFileSync, cpSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
// @ts-expect-error: a plain script, without types
import { checkLauncher } from "../scripts/launcher.mjs";

const launcher = fileURLToPath(new URL("../launcher", import.meta.url));

test("the committed Kite.app is the one in SHA256SUMS", () => {
  checkLauncher(launcher);
});

test("a changed or extra file in Kite.app is refused", () => {
  const copy = mkdtempSync(join(tmpdir(), "kite-launcher-"));
  try {
    cpSync(launcher, copy, { recursive: true });
    checkLauncher(copy);
    writeFileSync(join(copy, "Kite.app", "Contents", "extra"), "");
    assert.throws(() => checkLauncher(copy), /SHA256SUMS/);
    rmSync(join(copy, "Kite.app", "Contents", "extra"));
    appendFileSync(join(copy, "Kite.app", "Contents", "Info.plist"), "\n");
    assert.throws(() => checkLauncher(copy), /SHA256SUMS/);
  } finally {
    rmSync(copy, { recursive: true, force: true });
  }
});
