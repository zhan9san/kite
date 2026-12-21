import assert from "node:assert/strict";
import { mkdtempSync, rmSync, statSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { after, test } from "node:test";
import { Devices, hostId, isNodeKey, PairingCode, pairingLink } from "../src/devices.ts";

const scratch = mkdtempSync(join(tmpdir(), "kite-test-"));
after(() => rmSync(scratch, { recursive: true, force: true }));

const KEY = "nodekey:" + "ab".repeat(32);
const OTHER = "nodekey:" + "cd".repeat(32);

test("phones are added, renamed, persisted and revoked", () => {
  const file = join(scratch, "devices.json");
  const devices = new Devices(file);
  const pixel = devices.add("Pixel", KEY);
  devices.add("Galaxy", OTHER);
  assert.equal(devices.add("Pixel 9", KEY).id, pixel.id);
  assert.equal((statSync(file).mode & 0o777).toString(8), "600");
  const reloaded = new Devices(file);
  assert.deepEqual(
    reloaded.all().map((d) => d.name),
    ["Pixel 9", "Galaxy"],
  );
  assert.deepEqual(reloaded.keys(), [KEY, OTHER]);
  assert.equal(reloaded.revoke(pixel.id)?.key, KEY);
  assert.equal(reloaded.revoke("Galaxy")?.key, OTHER);
  assert.equal(reloaded.revoke("nobody"), undefined);
  assert.deepEqual(new Devices(file).all(), []);
  assert.throws(() => devices.add("Bad", "nodekey:123"));
});

test("the host ID is made once and kept", () => {
  const file = join(scratch, "state", "host-id");
  const id = hostId(file);
  assert.match(id, /^[0-9a-f]{32}$/);
  assert.equal((statSync(file).mode & 0o777).toString(8), "600");
  assert.equal(hostId(file), id);
  writeFileSync(file, "not an id\n");
  const replaced = hostId(file);
  assert.notEqual(replaced, id);
  assert.equal(hostId(file), replaced);
});

test("node keys are checked", () => {
  assert.equal(isNodeKey(KEY), true);
  assert.equal(isNodeKey("nodekey:" + "AB".repeat(32)), false);
  assert.equal(isNodeKey(undefined), false);
});

test("a pairing code works once and expires", () => {
  const code = new PairingCode(1000, 0);
  assert.match(code.code, /^[a-z2-9]{10}$/);
  assert.equal(code.redeem("wrong", 10), false);
  assert.equal(code.redeem(code.code, 10), true);
  assert.equal(code.redeem(code.code, 10), false);
  const late = new PairingCode(1000, 0);
  assert.equal(late.redeem(late.code, 2000), false);
});

test("the pairing link carries the address, code and Mac name", () => {
  const url = new URL(pairingLink("tc1abc", "k3y", "Jack's Mac"));
  assert.equal(url.protocol, "kite:");
  assert.equal(url.host, "pair");
  assert.equal(url.searchParams.get("addr"), "tc1abc");
  assert.equal(url.searchParams.get("code"), "k3y");
  assert.equal(url.searchParams.get("mac"), "Jack's Mac");
});
