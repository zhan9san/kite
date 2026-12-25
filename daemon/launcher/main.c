// Kite.app's program: starts the daemon and stays running as its parent.
//
// macOS attributes what a launchd job does to the program launchd started, so
// starting Kite.app instead of node makes permission prompts say "Kite" and
// keeps the answers under a fixed bundle ID. It must not exec node: that would
// replace this program, and macOS would see node again.
//
// The app's ad hoc signature covers these exact bytes, so any change here can
// make macOS ask every user again. See docs/mac-permissions.md.
#include <errno.h>
#include <libgen.h>
#include <limits.h>
#include <mach-o/dyld.h>
#include <signal.h>
#include <spawn.h>
#include <stdio.h>
#include <string.h>
#include <sys/wait.h>

extern char **environ;

#ifdef KITE_TEST_ID  // see build.sh
__attribute__((used)) static const char test_id[] = KITE_TEST_ID;
#endif

static void on_child(int signal) { (void)signal; }

/// Goes up from <prefix>/Kite.app/Contents/MacOS/Kite to <prefix>.
static int find_prefix(char *prefix) {
  char path[PATH_MAX];
  uint32_t size = sizeof path;
  if (_NSGetExecutablePath(path, &size) != 0) return -1;
  for (int i = 0; i < 4; i++) {
    char parent[PATH_MAX];
    if (!dirname_r(path, parent)) return -1;
    strlcpy(path, parent, sizeof path);
  }
  strlcpy(prefix, path, PATH_MAX);
  return 0;
}

int main(int argc, char **argv) {
  // Only the daemon: this is not a way to run other programs under Kite's name.
  if (argc != 2 || strcmp(argv[1], "daemon") != 0) {
    fprintf(stderr, "Kite.app runs the Kite daemon for launchd. Use the kite command instead.\n");
    return 64;
  }

  char prefix[PATH_MAX], node[PATH_MAX], cli[PATH_MAX];
  if (find_prefix(prefix) != 0 ||
      snprintf(node, sizeof node, "%s/libexec/bin/node", prefix) >= (int)sizeof node ||
      snprintf(cli, sizeof cli, "%s/libexec/dist/cli.js", prefix) >= (int)sizeof cli) {
    fprintf(stderr, "Kite.app: could not work out where Kite is installed\n");
    return 1;
  }

  // Blocked before the child exists, so no signal is missed; sigwait takes them.
  sigset_t waited, none;
  sigemptyset(&none);
  sigemptyset(&waited);
  sigaddset(&waited, SIGCHLD);
  sigaddset(&waited, SIGTERM);
  sigaddset(&waited, SIGINT);
  sigprocmask(SIG_BLOCK, &waited, NULL);
  // Without a handler, macOS drops SIGCHLD instead of keeping it for sigwait.
  signal(SIGCHLD, on_child);

  posix_spawnattr_t attributes;
  posix_spawnattr_init(&attributes);
  posix_spawnattr_setsigmask(&attributes, &none);
  posix_spawnattr_setflags(&attributes, POSIX_SPAWN_SETSIGMASK);
  pid_t child;
  int error = posix_spawn(&child, node, NULL, &attributes, (char *[]){node, cli, "daemon", NULL}, environ);
  if (error != 0) {
    fprintf(stderr, "Kite.app: could not start %s: %s\n", node, strerror(error));
    return 1;
  }

  for (;;) {
    int signal_number;
    if (sigwait(&waited, &signal_number) != 0) continue;
    if (signal_number == SIGTERM) kill(child, SIGTERM);
    // Ctrl-C in a terminal reaches node as well, so it is not passed on.
    if (signal_number != SIGCHLD) continue;
    int status;
    pid_t ended = waitpid(child, &status, WNOHANG);
    if (ended == 0 || (ended < 0 && errno == EINTR)) continue;
    if (ended < 0) return 1;
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
  }
}
