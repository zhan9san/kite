import assert from "node:assert/strict";
import { mkdirSync, mkdtempSync, readFileSync, realpathSync, rmSync, writeFileSync } from "node:fs";
import { homedir, tmpdir } from "node:os";
import { join } from "node:path";
import { after, test } from "node:test";
import { Daemon, readConfig } from "../src/daemon.ts";
import { kitePaths } from "../src/paths.ts";

const scratch = realpathSync(mkdtempSync(join(tmpdir(), "kite-daemon-")));
after(() => rmSync(scratch, { recursive: true, force: true }));

/** A daemon that skips the login shell, so it finds neither claude nor tailcat. */
class Bare extends Daemon {
  override async reloadEnv(): Promise<void> {}
}

test("the root is the home folder unless config.json sets another", () => {
  assert.equal(readConfig(join(scratch, "none.json")).root, homedir());
  const file = join(scratch, "config.json");
  writeFileSync(file, JSON.stringify({ root: "~/code" }));
  assert.equal(readConfig(file).root, join(homedir(), "code"));
});

test("a missing root leaves the daemon running, and status says why", async () => {
  const paths = kitePaths({ KITE_HOME: join(scratch, "kite") });
  const projects = join(scratch, "projects");
  mkdirSync(paths.state, { recursive: true });
  writeFileSync(paths.config, JSON.stringify({ root: projects }));
  const daemon = new Bare(paths);
  await daemon.start();
  try {
    assert.match(String(daemon.status().rootProblem), /projects does not exist; create it, or set "root" in .*config\.json and run kite restart/);
    assert.match(readFileSync(paths.log, "utf8"), /projects does not exist/);
    mkdirSync(projects);
    assert.equal(daemon.status().rootProblem, null);
    assert.equal(await daemon.manager.root(), projects);
  } finally {
    await daemon.stop();
  }
});
