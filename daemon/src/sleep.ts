import { type ChildProcess, spawn } from "node:child_process";

/**
 * Keeps the Mac from idle sleep while a turn runs, as `caffeinate -i` does,
 * and lets it sleep as usual otherwise. Closing a MacBook's lid still sleeps.
 */
export class Awake {
  private child: ChildProcess | undefined;

  set(busy: boolean): void {
    if (process.platform !== "darwin") return;
    if (busy && !this.child) {
      this.child = spawn("/usr/bin/caffeinate", ["-i", "-w", String(process.pid)], { stdio: "ignore" });
      this.child.on("exit", () => (this.child = undefined));
    } else if (!busy && this.child) {
      this.child.kill();
      this.child = undefined;
    }
  }
}
