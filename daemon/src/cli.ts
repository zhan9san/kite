#!/usr/bin/env node
import { spawn, spawnSync } from "node:child_process";
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { connect } from "node:net";
import { dirname } from "node:path";
import { createInterface, type Interface } from "node:readline";
import { fileURLToPath } from "node:url";
import { fromHomebrew, kitePaths, LAUNCH_AGENT_LABEL, loadedService, servicePid, servicePlist, stablePath, startedBy, tilde } from "./paths.ts";
import * as systemd from "./systemd.ts";
import { VERSION } from "./version.ts";

const USAGE = `kite: use Claude Code on this computer from the Kite phone app

  kite daemon               run the daemon in this terminal
  kite install              run the daemon at login, and on Linux at boot
  kite uninstall            undo kite install
  kite start                start the daemon again after kite stop
  kite stop [--force]       stop the daemon until the next login, boot or kite start
  kite restart              restart the daemon, also from a chat on the phone
  kite pair                 show a QR code to pair a phone
  kite devices              list paired phones
  kite devices revoke <id>  unpair a phone
  kite status               show what the daemon is doing
  kite logs                 follow the daemon's log
  kite reload-env           reload your login shell's environment
  kite version              print Kite's version
`;

const paths = kitePaths();
const linux = process.platform === "linux";

type Reply = { ok: boolean; result?: any; error?: string };

/** The connection a command has open to the daemon, for answering its questions. */
interface DaemonLink {
  /** False once either side has hung up. */
  readonly open: boolean;
  answer(value: unknown): void;
  hangUp(): void;
}

/** Sends one command to the running daemon and passes each reply line on. */
function control(cmd: string, extra: Record<string, unknown>, onReply: (reply: Reply, daemon: DaemonLink) => void): Promise<void> {
  return new Promise((resolve) => {
    const socket = connect(paths.socket);
    socket.on("error", (error: NodeJS.ErrnoException) => {
      if (error.code === "ENOENT" || error.code === "ECONNREFUSED") {
        console.error("The Kite daemon is not running. Start it with: kite start");
      } else {
        console.error(error.message);
      }
      process.exitCode = 1;
      resolve();
    });
    const daemon: DaemonLink = {
      get open() {
        return socket.writable;
      },
      answer: (value) => {
        if (socket.writable) socket.write(JSON.stringify(value) + "\n");
      },
      hangUp: () => socket.destroy(),
    };
    socket.on("connect", () => socket.write(JSON.stringify({ hello: "cli", cmd, ...extra }) + "\n"));
    const lines = createInterface({ input: socket });
    // readline passes on the socket's errors, which are reported above; unhandled, they crash the command.
    lines.on("error", () => {});
    lines.on("line", (line) => {
      const reply = JSON.parse(line) as Reply;
      if (!reply.ok) {
        console.error(reply.error);
        process.exitCode = 1;
      } else onReply(reply, daemon);
    });
    socket.on("close", () => resolve());
    process.once("SIGINT", () => socket.destroy());
  });
}

function pipe(pair: boolean): void {
  const socket = connect(paths.socket);
  socket.on("connect", () => {
    socket.write(JSON.stringify({ hello: "pipe", peer: process.env.TAILCAT_PEER_KEY, pair }) + "\n");
    process.stdin.pipe(socket);
    socket.pipe(process.stdout);
  });
  socket.on("error", () => process.exit(1));
  socket.on("close", () => process.exit(0));
}

/** Asks a yes-or-no question on the terminal; anything but y or yes, or end of input, is no. */
function confirm(question: string, onInterrupt: () => void): { answer: Promise<boolean>; prompt: Interface } {
  const prompt = createInterface({ input: process.stdin, output: process.stdout });
  const answer = new Promise<boolean>((resolve) => {
    prompt.on("close", () => {
      resolve(false);
      // Nothing more is read, and an open stdin would keep `kite pair` from exiting.
      if (typeof process.stdin.unref === "function") process.stdin.unref();
    });
    // Ctrl-C at the prompt reaches readline, not the process.
    prompt.on("SIGINT", () => {
      prompt.close();
      onInterrupt();
    });
    prompt.question(question, (text) => {
      resolve(/^y(es)?$/i.test(text.trim()));
      prompt.close();
    });
  });
  return { answer, prompt };
}

async function pairCommand(): Promise<void> {
  const QRCode = (await import("qrcode")).default;
  let asking: Interface | undefined;
  let refused = false;
  let over = false;
  await control("pair", {}, async (reply, daemon) => {
    if (reply.result?.confirm) {
      const { name, fingerprint } = reply.result.confirm as { name: string; fingerprint: string };
      console.log(`\nA phone named "${name}" wants to pair. Its code is:\n\n    ${fingerprint}\n`);
      const { answer, prompt } = confirm("Does Kite on your phone show the same code? Pair it? [y/N] ", () => daemon.hangUp());
      asking = prompt;
      const yes = await answer;
      asking = undefined;
      // Pairing ended while asking, or Ctrl-C hung up: nothing to answer.
      if (over || !daemon.open) return;
      daemon.answer({ confirm: yes });
      if (!yes) {
        refused = true;
        process.exitCode = 1;
        console.log("Not paired. If that was not your phone, someone else saw the QR code. Run kite pair again for a new one.");
      }
    } else if (reply.result?.link) {
      const qr = await QRCode.toString(reply.result.link, { type: "terminal", small: true });
      const minutes = Math.round((reply.result.expires - Date.now()) / 60_000);
      console.log(qr);
      console.log(`Scan this with the Kite app, or paste the link into it. It works once, for ${minutes} minutes.\n`);
      console.log(reply.result.link + "\n");
      console.log("Waiting for the phone… (Ctrl-C to stop)");
    } else if ("paired" in (reply.result ?? {})) {
      // Pairing can end while the question is open, when the code expires or the phone leaves.
      over = true;
      asking?.close();
      const device = reply.result.paired;
      if (device) console.log(`Paired ${device.name} (${device.id}).`);
      else if (!refused) console.log("Pairing ended without a phone.");
      if (!device) process.exitCode = 1;
    }
  });
}

function printStatus(s: Record<string, any>): void {
  const lines = [
    `Kite ${s.version}`,
    `Root:        ${s.root}`,
    `Claude Code: ${s.claude ?? "not found"} ${s.claudeVersion ?? ""} (Agent SDK ${s.sdkVersion})`,
    `Tailcat:     ${s.tailcat ?? "not found"}, server ${s.server}`,
    `Phones:      ${s.phones} paired, ${s.connected} connected`,
    `Sessions:    ${s.sessions.length ? s.sessions.map((x: any) => `${x.id.slice(0, 8)} ${x.status}${x.open ? "" : " (closed)"}`).join(", ") : "none open"}`,
    `Log:         ${s.log}`,
  ];
  if (s.rootProblem) lines.push(`Warning:     ${s.rootProblem}`);
  if (s.warning) lines.push(`Warning:     ${s.warning}`);
  console.log(lines.join("\n"));
}

/** An ISO time as local "YYYY-MM-DD HH:MM". */
function local(iso: string): string {
  const d = new Date(iso);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function xml(text: string): string {
  return text.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");
}

function install(): void {
  const cli = stablePath(fileURLToPath(import.meta.url));
  if (fromHomebrew(cli)) {
    console.error("Kite came from Homebrew, which runs it at login itself: brew services start kite");
    process.exitCode = 1;
    return;
  }
  const node = stablePath(process.execPath);
  mkdirSync(paths.logs, { recursive: true, mode: 0o700 });
  const env = process.env.KITE_HOME
    ? `  <key>EnvironmentVariables</key>\n  <dict><key>KITE_HOME</key><string>${xml(process.env.KITE_HOME)}</string></dict>\n`
    : "";
  const plist = `<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
  <key>Label</key><string>${LAUNCH_AGENT_LABEL}</string>
  <key>ProgramArguments</key>
  <array><string>${xml(node)}</string><string>${xml(cli)}</string><string>daemon</string></array>
${env}  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ProcessType</key><string>Interactive</string>
  <key>StandardOutPath</key><string>${xml(paths.logs)}/launchd.log</string>
  <key>StandardErrorPath</key><string>${xml(paths.logs)}/launchd.log</string>
</dict>
</plist>
`;
  const domain = `gui/${process.getuid!()}`;
  spawnSync("launchctl", ["bootout", `${domain}/${LAUNCH_AGENT_LABEL}`], { stdio: "ignore" });
  mkdirSync(dirname(paths.launchAgent), { recursive: true });
  writeFileSync(paths.launchAgent, plist);
  const result = spawnSync("launchctl", ["bootstrap", domain, paths.launchAgent], { encoding: "utf8" });
  if (result.status !== 0) {
    console.error(`launchctl bootstrap failed: ${result.stderr.trim()}`);
    process.exitCode = 1;
    return;
  }
  console.log(`Installed ${tilde(paths.launchAgent)}. The daemon runs now and at every login.`);
  if (node === process.execPath) console.log(`It uses ${tilde(node)}; run kite install again after changing Node versions.`);
}

function uninstall(): void {
  spawnSync("launchctl", ["bootout", `gui/${process.getuid!()}/${LAUNCH_AGENT_LABEL}`], { stdio: "ignore" });
  rmSync(paths.launchAgent, { force: true });
  console.log("Removed the LaunchAgent. The daemon no longer runs at login.");
}

/** What launchd says about a service in [domain], or undefined when it is not loaded. */
function printService(domain: string, label: string): string | undefined {
  const result = spawnSync("launchctl", ["print", `${domain}/${label}`], { encoding: "utf8" });
  return result.status === 0 ? result.stdout : undefined;
}

/** Starts the daemon by loading the LaunchAgent that kite stop unloaded. */
function start(): void {
  const domain = `gui/${process.getuid!()}`;
  if (loadedService((l) => printService(domain, l) !== undefined)) {
    console.log("Kite is already running.");
    return;
  }
  const plist = servicePlist();
  if (!plist) {
    console.error("Kite is not set up to run at login. Set it up with: brew services start kite (or kite install)");
    process.exitCode = 1;
    return;
  }
  const result = spawnSync("launchctl", ["bootstrap", domain, plist], { encoding: "utf8" });
  if (result.status !== 0) {
    console.error(`launchctl bootstrap failed: ${result.stderr.trim()}`);
    process.exitCode = 1;
    return;
  }
  console.log("Started.");
}

/**
 * Stops the daemon by unloading its LaunchAgent. The plist stays, so launchd
 * loads it again at the next login. Stopping ends every process the daemon
 * started, and a phone cannot start it again, so a chat has to pass --force.
 */
async function stop(force: boolean): Promise<void> {
  const domain = `gui/${process.getuid!()}`;
  const label = loadedService((l) => printService(domain, l) !== undefined);
  if (!label) {
    console.error("Kite is not running as a LaunchAgent, so there is nothing to stop.");
    process.exitCode = 1;
    return;
  }
  const pid = servicePid(printService(domain, label) ?? "");
  const processes = spawnSync("ps", ["-axo", "pid=,ppid="], { encoding: "utf8" }).stdout ?? "";
  if (!force && pid !== undefined && startedBy(process.pid, pid, processes)) {
    console.error(
      "This chat runs through Kite, so stopping Kite ends it, and only the Mac can start Kite again. To stop it anyway: kite stop --force",
    );
    process.exitCode = 1;
    return;
  }
  console.log("Stopping the Kite daemon and its chats. It starts again at the next login, or with: kite start");
  // In its own process group, like restart's launchctl, so it outlives a chat that ran this.
  const bootout = spawn("launchctl", ["bootout", `${domain}/${label}`], { detached: true, stdio: ["ignore", "ignore", "pipe"] });
  let problem = "";
  bootout.stderr.on("data", (data) => (problem += data));
  await new Promise<void>((resolve) => {
    bootout.on("error", (error) => {
      problem = error.message;
      resolve();
    });
    bootout.on("close", () => resolve());
  });
  // launchctl can return while the daemon is still quitting; kite start fails until it is gone.
  for (let i = 0; i < 100; i++) {
    if (printService(domain, label) === undefined) {
      console.log("Stopped.");
      return;
    }
    await new Promise((resolve) => setTimeout(resolve, 100));
  }
  console.error(`Kite did not stop. ${problem.trim()}`.trim());
  process.exitCode = 1;
}

/**
 * Restarts the daemon through launchd. `brew services restart kite` stops the
 * daemon and then starts it, but stopping it ends every process it started:
 * run from a Claude session on the phone, that includes brew itself, so the
 * daemon never starts again. launchd does both steps here, and launchctl runs
 * in its own process group, so the restart finishes even when this command
 * does not.
 */
function restart(): void {
  const domain = `gui/${process.getuid!()}`;
  const label = loadedService((l) => printService(domain, l) !== undefined);
  if (!label) {
    console.error("Kite is not running as a LaunchAgent. Start it with: kite start");
    process.exitCode = 1;
    return;
  }
  console.log("Restarting the Kite daemon. A phone reconnects on its own; a chat that ran this command stops here.");
  const kickstart = spawn("launchctl", ["kickstart", "-k", `${domain}/${label}`], { detached: true, stdio: "ignore" });
  kickstart.on("error", (error) => {
    console.error(`launchctl kickstart failed: ${error.message}`);
    process.exitCode = 1;
  });
  kickstart.on("exit", (code) => {
    if (code === 0) console.log("Restarted.");
    else {
      console.error(`launchctl kickstart failed with exit code ${code}`);
      process.exitCode = 1;
    }
  });
}

async function main(): Promise<void> {
  const [command, ...args] = process.argv.slice(2);
  switch (command) {
    case "daemon": {
      const { Daemon } = await import("./daemon.ts");
      const daemon = new Daemon(paths);
      const quit = async () => {
        await daemon.stop();
        process.exit(0);
      };
      process.on("SIGINT", () => void quit());
      process.on("SIGTERM", () => void quit());
      try {
        await daemon.start();
      } catch (error) {
        daemon.log.error("could not start", error);
        await daemon.stop();
        process.exit(1);
      }
      return;
    }
    case "pipe":
      return pipe(args.includes("--pair"));
    case "pair":
      return pairCommand();
    case "devices":
      if (args[0] === "revoke") {
        if (!args[1]) {
          console.error("usage: kite devices revoke <id>");
          process.exitCode = 1;
          return;
        }
        return control("revoke", { id: args[1] }, (r) => console.log(`Unpaired ${r.result.name} (${r.result.id}).`));
      }
      return control("devices", {}, (r) => {
        if (!r.result.length) console.log("No phones paired. Run kite pair.");
        for (const d of r.result) console.log(`${d.id}  ${d.name}  paired ${local(d.added)}${d.lastSeen ? `, last seen ${local(d.lastSeen)}` : ""}`);
      });
    case "status":
      return control("status", {}, (r) => printStatus(r.result));
    case "reload-env":
      return control("reload-env", {}, (r) => {
        console.log(`Reloaded. Claude Code: ${r.result.claude ?? "not found"}`);
        if (r.result.warning) console.log(`Warning: ${r.result.warning}`);
      });
    case "logs":
      spawn("tail", ["-n", "50", "-F", paths.log], { stdio: "inherit" });
      return;
    case "install":
      return linux ? systemd.install(paths) : install();
    case "uninstall":
      return linux ? systemd.uninstall(paths) : uninstall();
    case "start":
      return linux ? systemd.start(paths) : start();
    case "stop":
      return linux ? systemd.stop(args.includes("--force")) : stop(args.includes("--force"));
    case "restart":
      return linux ? systemd.restart() : restart();
    case "version":
    case "--version":
      console.log(VERSION);
      return;
    default:
      process.stdout.write(USAGE);
      if (command && command !== "help" && command !== "--help") process.exitCode = 1;
  }
}

void main();
