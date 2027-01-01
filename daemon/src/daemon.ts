import { chmodSync, existsSync, mkdirSync, readFileSync, unlinkSync } from "node:fs";
import { connect, createServer, type Server, type Socket } from "node:net";
import { hostname } from "node:os";
import { createInterface } from "node:readline";
import { dirname, extname } from "node:path";
import { fileURLToPath } from "node:url";
import { getSessionMessages, listSessions, type Options, query } from "@anthropic-ai/claude-agent-sdk";
import { type ClaudeInfo, findClaude } from "./claude.ts";
import { type Device, deviceName, Devices, fingerprint, hostId, isNodeKey, PairingCode, pairingLink } from "./devices.ts";
import { loginShellEnv, which } from "./env.ts";
import { Log } from "./log.ts";
import { Manager } from "./manager.ts";
import { kitePaths, type Paths, stablePath, tilde, untilde } from "./paths.ts";
import { type AskAnswer, encodeFrame, type Frame, parseFrame, PROTOCOL_VERSION, type SessionSummary } from "./protocol.ts";
import type { Subscriber } from "./session.ts";
import { Awake } from "./sleep.ts";
import { ensureKey, KEY_NAME, redactAddresses, TailcatServer } from "./tailcat.ts";
import { VERSION } from "./version.ts";

/** How to get Tailcat, when it is missing. */
const GET_TAILCAT = process.platform === "darwin" ? "brew install tailcat" : "see https://github.com/tailscale/tailcat/releases";

/** The CLI next to this file: cli.ts when run from source, cli.js once built. */
const CLI = stablePath(fileURLToPath(new URL(`./cli${extname(import.meta.filename)}`, import.meta.url)));

export interface Config {
  /** The folder the phone can start sessions under: the home folder unless config.json sets another. */
  root: string;
  /** Minutes without activity before a session's Claude Code is closed. */
  idleMinutes: number;
  /** A model for new turns; unset uses Claude Code's default. */
  model?: string;
}

export function readConfig(file: string): Config {
  let raw: Partial<Config> = {};
  try {
    raw = JSON.parse(readFileSync(file, "utf8")) as Partial<Config>;
  } catch {
    // No config: defaults.
  }
  return {
    root: untilde(raw.root ?? "~"),
    idleMinutes: raw.idleMinutes ?? 15,
    model: process.env.KITE_MODEL || raw.model,
  };
}

interface Pairing {
  code: PairingCode;
  server: TailcatServer;
  link: string;
  waiters: ((device: Device | undefined) => void)[];
  timer: NodeJS.Timeout;
  /** Asks the person at `kite pair` whether to pair this phone. */
  confirm: (name: string, fingerprint: string) => Promise<boolean>;
}

function send(socket: Socket, value: unknown): void {
  if (!socket.destroyed) socket.write(JSON.stringify(value) + "\n");
}

/** Lines a CLI sends after its first, each answering a question the daemon asked it. */
export class Answers {
  private waiting: ((line: string | undefined) => void) | undefined;
  private closed = false;

  constructor(socket: Socket) {
    socket.once("close", () => {
      this.closed = true;
      this.settle(undefined);
    });
  }

  put(line: string): void {
    this.settle(line);
  }

  /** The next line, or undefined once the CLI has hung up. A line nobody waits for is dropped. */
  next(): Promise<string | undefined> {
    this.settle(undefined);
    if (this.closed) return Promise.resolve(undefined);
    return new Promise((resolve) => (this.waiting = resolve));
  }

  private settle(line: string | undefined): void {
    const waiting = this.waiting;
    this.waiting = undefined;
    waiting?.(line);
  }
}

/** The long-running `kite daemon`. */
export class Daemon {
  readonly paths: Paths;
  readonly log: Log;
  readonly approvals: Log;
  readonly config: Config;
  readonly devices: Devices;
  /** Tells this computer apart from others paired with the same phone. */
  readonly hostId: string;
  env: Record<string, string> = {};
  claude: ClaudeInfo | undefined;
  tailcat: string | undefined;
  main: TailcatServer | undefined;
  manager!: Manager;
  private pairing: Pairing | undefined;
  private startingPairing = false;
  private server: Server | undefined;
  private readonly links = new Set<PhoneLink>();
  private readonly awake = new Awake();

  constructor(paths = kitePaths()) {
    this.paths = paths;
    mkdirSync(paths.state, { recursive: true, mode: 0o700 });
    this.log = new Log(paths.log);
    this.approvals = new Log(paths.approvals, false);
    this.config = readConfig(paths.config);
    this.devices = new Devices(paths.devices);
    this.hostId = hostId(paths.hostId);
  }

  async start(): Promise<void> {
    // Versions up to 0.2.2 logged the Tailcat address; hide it in what they wrote.
    this.log.scrub(redactAddresses);
    this.log.info(`kite ${VERSION} starting`);
    await this.reloadEnv();
    this.manager = new Manager({
      root: this.config.root,
      idleMs: this.config.idleMinutes * 60_000,
      query,
      listSessions: () => listSessions(),
      history: (id, cwd) => getSessionMessages(id, { dir: cwd }),
      baseOptions: () => this.baseOptions(),
      log: this.log,
      approvals: this.approvals,
      changed: (summary) => this.broadcast(summary),
      busy: (running) => this.awake.set(running > 0),
    });
    // A missing root only stops sessions; the daemon stays up so `kite status` and the phone can say why.
    const problem = this.rootProblem();
    if (problem) this.log.error(problem);
    this.manager.start();
    if (!this.tailcat) {
      this.log.error("tailcat was not found on your login shell's PATH; install it: " + GET_TAILCAT);
    } else {
      await ensureKey(this.tailcat, this.env, this.log);
      this.main = this.makeServer(KEY_NAME, this.devices.keys(), ["pipe"], true, "main");
      this.main.start();
    }
    // Listen last, so `kite pair` and phones only arrive once everything is ready.
    await this.listen();
    this.log.info(`root ${tilde(this.config.root)}, ${this.devices.all().length} paired phone(s)`);
  }

  async stop(): Promise<void> {
    this.manager?.stop();
    await this.pairing?.server.stop();
    await this.main?.stop();
    this.server?.close();
    this.awake.set(false);
  }

  /** Captures the login shell's environment again, and finds claude and tailcat on its PATH. */
  async reloadEnv(): Promise<void> {
    this.env = await loginShellEnv();
    if (process.env.KITE_HOME) this.env.KITE_HOME = process.env.KITE_HOME;
    this.claude = await findClaude(this.env);
    // The Linux installer puts Tailcat next to the Node.js it brings.
    this.tailcat = (await which("tailcat", this.env.PATH)) ?? (await which("tailcat", dirname(process.execPath)));
    const claude = this.claude.path ? `${tilde(this.claude.path)} ${this.claude.version ?? "(unknown version)"}` : "not found";
    this.log.info(`environment loaded: claude ${claude}, Agent SDK ${this.claude.sdkVersion}`);
    if (this.claude.warning) this.log.warn(this.claude.warning);
  }

  baseOptions(): Options {
    const options: Options = {
      settingSources: ["user", "project", "local"],
      systemPrompt: { type: "preset", preset: "claude_code" },
      includePartialMessages: true,
      enableFileCheckpointing: true,
      permissionMode: "auto",
      askWhenAutoModeCannotCheck: true,
      env: { ...this.env, CLAUDE_AGENT_SDK_CLIENT_APP: `kite/${VERSION}` },
      stderr: (data: string) => {
        const text = data.trim();
        if (text) this.log.warn(`claude: ${text.slice(0, 500)}`);
      },
    };
    if (this.claude?.path) options.pathToClaudeCodeExecutable = this.claude.path;
    if (this.config.model) options.model = this.config.model;
    return options;
  }

  /** Why the phone can't start sessions under the root, or undefined when it can. */
  rootProblem(): string | undefined {
    if (existsSync(this.config.root)) return undefined;
    return `the root folder ${tilde(this.config.root)} does not exist; create it, or set "root" in ${tilde(this.paths.config)} and run kite restart`;
  }

  status(): Record<string, unknown> {
    return {
      version: VERSION,
      root: tilde(this.config.root),
      rootProblem: this.rootProblem() ?? null,
      claude: this.claude?.path ? tilde(this.claude.path) : null,
      claudeVersion: this.claude?.version ?? null,
      sdkVersion: this.claude?.sdkVersion ?? null,
      warning: this.claude?.warning ?? null,
      tailcat: this.tailcat ? tilde(this.tailcat) : null,
      server: this.main?.running ? "running" : "stopped",
      phones: this.devices.all().length,
      connected: this.links.size,
      sessions: [...this.manager.sessions.values()].map((s) => ({ id: s.id, status: s.status, open: s.open })),
      log: tilde(this.paths.log),
    };
  }

  private makeServer(key: string, allow: string[] | undefined, command: string[], restart: boolean, name: string): TailcatServer {
    return new TailcatServer({
      tailcat: this.tailcat!,
      env: this.env,
      key,
      allow,
      command: [stablePath(process.execPath), CLI, ...command],
      log: this.log,
      name,
      restart,
    });
  }

  private async listen(): Promise<void> {
    const path = this.paths.socket;
    if (existsSync(path)) {
      const alive = await new Promise<boolean>((resolve) => {
        const probe = connect(path);
        probe.once("connect", () => {
          probe.destroy();
          resolve(true);
        });
        probe.once("error", () => resolve(false));
      });
      if (alive) throw new Error("another kite daemon is already running");
      unlinkSync(path);
    }
    this.server = createServer((socket) => this.accept(socket));
    return new Promise((resolve, reject) => {
      this.server!.once("error", reject);
      this.server!.listen(path, () => {
        chmodSync(path, 0o600);
        resolve();
      });
    });
  }

  private accept(socket: Socket): void {
    socket.on("error", () => socket.destroy());
    const lines = createInterface({ input: socket, crlfDelay: Infinity });
    let handler: ((line: string) => void) | undefined;
    lines.on("line", (line) => {
      if (handler) return handler(line);
      let hello: Record<string, unknown>;
      try {
        hello = JSON.parse(line) as Record<string, unknown>;
      } catch {
        socket.destroy();
        return;
      }
      if (hello.hello === "pipe") {
        handler = this.acceptPhone(socket, hello);
      } else if (hello.hello === "cli") {
        const answers = new Answers(socket);
        handler = (line) => answers.put(line);
        void this.control(socket, hello, answers);
      } else {
        socket.destroy();
      }
    });
  }

  private acceptPhone(socket: Socket, hello: Record<string, unknown>): ((line: string) => void) | undefined {
    const key = hello.peer;
    if (!isNodeKey(key)) {
      socket.destroy();
      return undefined;
    }
    if (hello.pair === true) return (line) => void this.pairPhone(socket, key, line);
    const device = this.devices.find(key);
    if (!device) {
      this.log.warn("refused a phone that is not paired");
      socket.destroy();
      return undefined;
    }
    this.devices.seen(key);
    const link = new PhoneLink(this, socket, device);
    this.links.add(link);
    this.log.info(`${device.name} connected`);
    socket.on("close", () => {
      this.links.delete(link);
      link.closed();
      this.log.info(`${device.name} disconnected`);
    });
    return (line) => void link.handle(line);
  }

  private async pairPhone(socket: Socket, key: string, line: string): Promise<void> {
    let frame: Frame;
    try {
      frame = parseFrame(line);
    } catch {
      socket.destroy();
      return;
    }
    const reply = (body: unknown) => socket.write(encodeFrame({ v: PROTOCOL_VERSION, type: "reply", id: frame.id, body }));
    const params = (frame.body as { method?: string; params?: { code?: unknown; name?: unknown } } | undefined) ?? {};
    const pairing = this.pairing;
    if (params.method !== "pair" || !pairing || !pairing.code.redeem(params.params?.code)) {
      this.log.warn("refused a pairing attempt with a wrong or expired code");
      reply({ ok: false, error: "The pairing code is wrong or has expired. Run kite pair again." });
      socket.end();
      return;
    }
    // Whoever saw the QR code could have used it first, so the person at `kite pair` checks the phone's key.
    const name = deviceName(params.params?.name);
    const code = fingerprint(key);
    this.log.info(`asking at kite pair to confirm ${name} (${code})`);
    const gone = new Promise<"gone">((resolve) => socket.once("close", () => resolve("gone")));
    const answer = await Promise.race([pairing.confirm(name, code).then((yes) => (yes ? "yes" : "no")), gone]);
    if (answer !== "yes") {
      this.log.warn(answer === "no" ? `refused ${name} (${code}) at kite pair` : `${name} left before it was confirmed`);
      reply({ ok: false, error: "Pairing was refused on the computer. Run kite pair again." });
      socket.end();
      // The code is used up either way.
      if (this.pairing === pairing) this.endPairing(undefined);
      return;
    }
    const device = this.devices.add(name, key);
    this.log.info(`paired ${device.name} (${device.id}, ${code})`);
    try {
      await this.main!.restart(this.devices.keys());
      const address = await this.main!.waitForAddress();
      reply({ ok: true, result: { address, mac: hostname().replace(/\.local$/, ""), hostId: this.hostId, device: device.id } });
    } catch (error) {
      reply({ ok: false, error: error instanceof Error ? error.message : String(error) });
    }
    // Stopping the pairing server at once could cut off the reply, so wait for the phone to hang up.
    await new Promise<void>((resolve) => {
      const timer = setTimeout(resolve, 10_000);
      socket.once("close", () => {
        clearTimeout(timer);
        resolve();
      });
    });
    socket.destroy();
    this.endPairing(device);
  }

  private async startPairing(confirm: Pairing["confirm"]): Promise<Pairing> {
    // One `kite pair` at a time, so a phone's confirmation goes to the terminal that showed its code.
    if (this.pairing || this.startingPairing) throw new Error("kite pair is already running in another terminal");
    if (!this.tailcat || !this.main) throw new Error(`tailcat is not installed; install it: ${GET_TAILCAT}`);
    this.startingPairing = true;
    const server = this.makeServer("new", undefined, ["pipe", "--pair"], false, "pairing");
    try {
      server.start();
      const address = await server.waitForAddress();
      const code = new PairingCode();
      const pairing: Pairing = {
        code,
        server,
        link: pairingLink(address, code.code, hostname().replace(/\.local$/, "")),
        waiters: [],
        timer: setTimeout(() => this.endPairing(undefined), code.expires - Date.now()),
        confirm,
      };
      this.pairing = pairing;
      this.log.info("pairing started");
      return pairing;
    } catch (error) {
      // The pairing server lets anyone in; never leave it running without a pairing.
      await server.stop();
      throw error;
    } finally {
      this.startingPairing = false;
    }
  }

  private endPairing(device: Device | undefined): void {
    const pairing = this.pairing;
    if (!pairing) return;
    this.pairing = undefined;
    clearTimeout(pairing.timer);
    void pairing.server.stop();
    for (const waiter of pairing.waiters) waiter(device);
    if (!device) this.log.info("pairing ended without a phone");
  }

  /** Commands from the `kite` CLI on this computer. */
  private async control(socket: Socket, request: Record<string, unknown>, answers: Answers): Promise<void> {
    try {
      switch (request.cmd) {
        case "status":
          send(socket, { ok: true, result: this.status() });
          break;
        case "devices":
          send(socket, { ok: true, result: this.devices.all() });
          break;
        case "revoke": {
          const device = this.devices.revoke(String(request.id ?? ""));
          if (!device) throw new Error(`no phone named or numbered ${String(request.id)}`);
          for (const link of this.links) if (link.device.key === device.key) link.close();
          await this.main?.restart(this.devices.keys());
          this.log.info(`revoked ${device.name} (${device.id})`);
          send(socket, { ok: true, result: device });
          break;
        }
        case "reload-env":
          await this.reloadEnv();
          send(socket, { ok: true, result: { claude: this.claude?.path ?? null, warning: this.claude?.warning ?? null } });
          break;
        case "pair": {
          const pairing = await this.startPairing(async (name, code) => {
            send(socket, { ok: true, result: { confirm: { name, fingerprint: code } } });
            const line = await answers.next();
            try {
              return (JSON.parse(line ?? "null") as { confirm?: unknown } | null)?.confirm === true;
            } catch {
              return false;
            }
          });
          send(socket, { ok: true, result: { link: pairing.link, expires: pairing.code.expires } });
          const device = await new Promise<Device | undefined>((resolve) => {
            pairing.waiters.push(resolve);
            // Stopping `kite pair` ends pairing.
            socket.once("close", () => {
              if (this.pairing === pairing) this.endPairing(undefined);
              resolve(undefined);
            });
          });
          send(socket, { ok: true, result: { paired: device ?? null } });
          break;
        }
        default:
          throw new Error(`unknown command ${String(request.cmd)}`);
      }
    } catch (error) {
      send(socket, { ok: false, error: error instanceof Error ? error.message : String(error) });
    }
    socket.end();
  }

  private broadcast(summary: SessionSummary): void {
    for (const link of this.links) link.write({ v: PROTOCOL_VERSION, type: "session", body: summary });
  }
}

/** A phone that has sent nothing for this long is gone; the app pings every 20 seconds. */
export const SILENCE_MS = 70_000;

/** One phone connected through `kite pipe`. */
export class PhoneLink {
  readonly device: Device;
  private readonly daemon: Daemon;
  private readonly socket: Socket;
  private readonly subscriber: Subscriber;
  private lastHeard = Date.now();
  private readonly watchdog: NodeJS.Timeout;

  constructor(daemon: Daemon, socket: Socket, device: Device) {
    this.daemon = daemon;
    this.socket = socket;
    this.device = device;
    this.subscriber = (session, seq, body) => this.write({ v: PROTOCOL_VERSION, type: "event", session, seq, body });
    // A phone that loses its network sends no goodbye, and Tailcat keeps `kite pipe` open.
    this.watchdog = setInterval(() => {
      if (Date.now() - this.lastHeard > SILENCE_MS) {
        this.daemon.log.info(`${device.name} went quiet; closing its connection`);
        this.close();
      }
    }, 10_000);
    this.watchdog.unref();
  }

  write(frame: Frame): void {
    if (!this.socket.destroyed) this.socket.write(encodeFrame(frame));
  }

  close(): void {
    this.socket.destroy();
  }

  closed(): void {
    clearInterval(this.watchdog);
    this.daemon.manager.unsubscribe(this.subscriber);
  }

  async handle(line: string): Promise<void> {
    this.lastHeard = Date.now();
    let frame: Frame;
    try {
      frame = parseFrame(line);
    } catch {
      return;
    }
    if (frame.type !== "call") return;
    const { method, params } = (frame.body ?? {}) as { method?: string; params?: Record<string, unknown> };
    try {
      const result = await this.call(method ?? "", params ?? {});
      this.write({ v: PROTOCOL_VERSION, type: "reply", id: frame.id, body: { ok: true, result } });
    } catch (error) {
      const message = error instanceof Error ? error.message : String(error);
      this.write({ v: PROTOCOL_VERSION, type: "reply", id: frame.id, body: { ok: false, error: message } });
    }
  }

  private async call(method: string, p: Record<string, unknown>): Promise<unknown> {
    const manager = this.daemon.manager;
    const session = () => {
      if (typeof p.session !== "string") throw new Error("session is required");
      return p.session;
    };
    const text = () => {
      if (typeof p.text !== "string" || !p.text.trim()) throw new Error("text is required");
      return p.text;
    };
    switch (method) {
      case "hello":
        return {
          mac: hostname().replace(/\.local$/, ""),
          hostId: this.daemon.hostId,
          version: VERSION,
          protocol: PROTOCOL_VERSION,
          root: tilde(this.daemon.config.root),
          device: this.device.id,
        };
      case "ping":
        return {};
      case "sessions":
        return await manager.list();
      case "folders":
        return await manager.folders(typeof p.path === "string" ? p.path : "");
      case "new":
        return { session: await manager.create(typeof p.folder === "string" ? p.folder : "", text()) };
      case "open":
        return await manager.open(session(), this.subscriber, typeof p.after === "number" ? p.after : undefined);
      case "close":
        manager.unsubscribe(this.subscriber, session());
        return {};
      case "send":
        await manager.send(session(), text());
        return {};
      case "picture":
        if (typeof p.picture !== "string") throw new Error("picture is required");
        return await manager.picture(session(), p.picture, typeof p.offset === "number" ? p.offset : 0);
      case "stop":
        await manager.interrupt(session());
        return {};
      case "answer": {
        const answer = p.answer as AskAnswer | undefined;
        if (!answer || !["allow", "always", "deny"].includes(answer.decision)) throw new Error("answer is required");
        if (!manager.answer(session(), String(p.ask), answer, this.device.name)) throw new Error("that question was already answered");
        return {};
      }
      default:
        throw new Error(`unknown method ${method}`);
    }
  }
}
