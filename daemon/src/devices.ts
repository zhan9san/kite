import { randomBytes, timingSafeEqual } from "node:crypto";
import { mkdirSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { dirname } from "node:path";

export interface Device {
  id: string;
  name: string;
  /** The phone's Tailcat client key, "nodekey:…". */
  key: string;
  added: string;
  lastSeen?: string;
}

const KEY = /^nodekey:[0-9a-f]{64}$/;

export function isNodeKey(value: unknown): value is string {
  return typeof value === "string" && KEY.test(value);
}

/**
 * A short code for a phone's key: its first 8 bytes in hex, in groups of
 * four. `kite pair` and the phone both show it, so the person pairing can
 * check that the phone asking is theirs.
 */
export function fingerprint(key: string): string {
  return key.slice("nodekey:".length, "nodekey:".length + 16).replace(/(.{4})(?=.)/g, "$1 ");
}

/** Control characters, and format characters that reorder or hide text. */
const UNSAFE = /[\p{Cc}\p{Cf}\u2028\u2029]/gu;

/**
 * A phone's name as the phone sent it, made safe to print in a terminal and
 * to write as one log line: at most 60 characters, "Phone" when empty.
 */
export function deviceName(value: unknown): string {
  const name = typeof value === "string" ? [...value.replace(UNSAFE, "").trim()].slice(0, 60).join("").trim() : "";
  return name || "Phone";
}

/** Paired phones, kept in devices.json. */
export class Devices {
  private readonly file: string;
  private list: Device[];

  constructor(file: string) {
    this.file = file;
    try {
      const data = JSON.parse(readFileSync(file, "utf8")) as { devices?: Device[] };
      this.list = (data.devices ?? []).filter((d) => isNodeKey(d.key)).map((d) => ({ ...d, name: deviceName(d.name) }));
    } catch {
      this.list = [];
    }
  }

  all(): Device[] {
    return [...this.list];
  }

  keys(): string[] {
    return this.list.map((d) => d.key);
  }

  find(key: string): Device | undefined {
    return this.list.find((d) => d.key === key);
  }

  /** Adds a phone, or renames it if its key is already paired. */
  add(name: string, key: string): Device {
    if (!isNodeKey(key)) throw new Error("not a Tailcat node key");
    name = deviceName(name);
    const known = this.find(key);
    if (known) {
      known.name = name;
      this.save();
      return known;
    }
    const device: Device = { id: randomBytes(3).toString("hex"), name, key, added: new Date().toISOString() };
    this.list.push(device);
    this.save();
    return device;
  }

  /** Removes the phone whose id or name matches. */
  revoke(idOrName: string): Device | undefined {
    const device = this.list.find((d) => d.id === idOrName) ?? this.list.find((d) => d.name === idOrName);
    if (!device) return undefined;
    this.list = this.list.filter((d) => d !== device);
    this.save();
    return device;
  }

  seen(key: string): void {
    const device = this.find(key);
    if (!device) return;
    device.lastSeen = new Date().toISOString();
    this.save();
  }

  private save(): void {
    mkdirSync(dirname(this.file), { recursive: true, mode: 0o700 });
    const temp = `${this.file}.tmp`;
    writeFileSync(temp, JSON.stringify({ devices: this.list }, null, 2) + "\n", { mode: 0o600 });
    renameSync(temp, this.file);
  }
}

const HOST_ID = /^[0-9a-f]{32}$/;

/**
 * This computer's ID, made once and kept in [file]. A phone paired with
 * several computers tells them apart by it, so pairing again after the
 * address changed replaces the old entry instead of adding a second one.
 */
export function hostId(file: string): string {
  try {
    const saved = readFileSync(file, "utf8").trim();
    if (HOST_ID.test(saved)) return saved;
  } catch {
    // Not made yet.
  }
  const id = randomBytes(16).toString("hex");
  mkdirSync(dirname(file), { recursive: true, mode: 0o700 });
  writeFileSync(file, id + "\n", { mode: 0o600 });
  return id;
}

const ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789";

/** A one-time pairing code, valid for a few minutes. */
export class PairingCode {
  readonly code: string;
  readonly expires: number;
  private used = false;

  constructor(ttlMs = 5 * 60 * 1000, now = Date.now()) {
    const bytes = randomBytes(10);
    this.code = [...bytes].map((b) => ALPHABET[b % ALPHABET.length]).join("");
    this.expires = now + ttlMs;
  }

  /** Checks a code once; a used or expired code never matches again. */
  redeem(candidate: unknown, now = Date.now()): boolean {
    if (this.used || now > this.expires || typeof candidate !== "string") return false;
    const a = Buffer.from(candidate);
    const b = Buffer.from(this.code);
    if (a.length !== b.length || !timingSafeEqual(a, b)) return false;
    this.used = true;
    return true;
  }
}

/** The link in the pairing QR code. */
export function pairingLink(address: string, code: string, mac: string): string {
  const params = new URLSearchParams({ addr: address, code, mac });
  return `kite://pair?${params.toString()}`;
}
