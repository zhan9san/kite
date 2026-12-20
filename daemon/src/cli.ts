#!/usr/bin/env node
import { spawn, spawnSync } from "node:child_process";
import { mkdirSync, rmSync, writeFileSync } from "node:fs";
import { connect } from "node:net";
import { dirname } from "node:path";
import { createInterface } from "node:readline";
import { fileURLToPath } from "node:url";
import { fromHomebrew, kitePaths, LAUNCH_AGENT_LABEL, stablePath, tilde } from "./paths.ts";
import { VERSION } from "./version.ts";

const USAGE = `kite: use Claude Code on this Mac from the Kite phone app

  kite daemon               run the daemon in this terminal
  kite install              run the daemon at login, as a LaunchAgent
  kite uninstall            remove the LaunchAgent
  kite pair                 show a QR code to pair a phone
  kite devices              list paired phones
  kite devices revoke <id>  unpair a phone
  kite status               show what the daemon is doing
  kite logs                 follow the daemon's log
  kite reload-env           reload your login shell's environment
  kite version              print Kite's version
`;

const paths = kitePaths();

type Reply = { ok: boolean; result?: any; error?: string };

/** Sends one command to the running daemon and passes each reply line on. */
function control(cmd: string, extra: Record<string, unknown>, onReply: (reply: Reply) => void): Promise<void> {
  return new Promise((resolve) => {
    const socket = connect(paths.socket);
    socket.on("error", (error: NodeJS.ErrnoException) => {
      if (error.code === "ENOENT" || error.code === "ECONNREFUSED") {
        console.error("The Kite daemon is not running. Start it with: kite daemon (or kite install)");
      } else {
        console.error(error.message);
      }
      process.exitCode = 1;
      resolve();
    });
    socket.on("connect", () => socket.write(JSON.stringify({ hello: "cli", cmd, ...extra }) + "\n"));
    createInterface({ input: socket }).on("line", (line) => {
      const reply = JSON.parse(line) as Reply;
      if (!reply.ok) {
        console.error(reply.error);
        process.exitCode = 1;
      } else onReply(reply);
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

async function pairCommand(): Promise<void> {
  const QRCode = (await import("qrcode")).default;
  await control("pair", {}, async (reply) => {
    if (reply.result?.link) {
      const qr = await QRCode.toString(reply.result.link, { type: "terminal", small: true });
      const minutes = Math.round((reply.result.expires - Date.now()) / 60_000);
      console.log(qr);
      console.log(`Scan this with the Kite app, or paste the link into it. It works once, for ${minutes} minutes.\n`);
      console.log(reply.result.link + "\n");
      console.log("Waiting for the phone… (Ctrl-C to stop)");
    } else if ("paired" in (reply.result ?? {})) {
      const device = reply.result.paired;
      console.log(device ? `Paired ${device.name} (${device.id}).` : "Pairing ended without a phone.");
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
      return install();
    case "uninstall":
      return uninstall();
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
