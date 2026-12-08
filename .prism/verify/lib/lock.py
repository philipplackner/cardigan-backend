#!/usr/bin/env python3
"""Run a command while holding a named, machine-wide exclusive lock.

    lock.py [--timeout <seconds>] <name> -- <command> [<arg>...]

`./prism lock <name> -- <cmd...>` is this. The case it exists for is a device
lane, `produce: ./prism lock device -- ./gradlew {module}:connectedDebugAndroidTest`:
two connected runs on one emulator kill each other, and the casualty is the
coverage data the killed run could not pull back. Retrying does not help -- by
the time the first run reports a failure its data is already gone. Only not
starting the second run until the first has finished does, which is this.

MACHINE-WIDE, NOT PER CHECKOUT. 0.8.1's device_lock.py kept its lock in the
checkout (`.prism/verify/state/device.lock`), so two clones of one repository
-- or two repositories -- driving the same emulator never saw each other. The
things a named lock protects (a device, a port, a local database) belong to the
machine, and serialising one checkout's builds is already the gate's run lock
(gate.py). So the file is `<lock dir>/<name>.lock`, the lock dir being
$PRISM_LOCK_DIR, else `prism-locks` in the user's temp directory: per user,
shared by every checkout.

A KERNEL LOCK, NOT A LOCK DIRECTORY. `fcntl.flock`, or `msvcrt.locking` on
Windows, where there is no fcntl. The kernel releases it when the holder dies,
so a crashed or ^C-ed run cannot leave the lock held, and there is no pid to
probe and no stale-holder rule to get wrong. The holder writes one line, `pid
<n> since <time> in <folder>: <command>`, which a waiter prints so a wait is
never a silent hang; a line left by a killed holder is just overwritten.

EXIT STATUS: the command's own, so a caller treats a failing build exactly as
before. 75 (EX_TEMPFAIL) when the lock was not free within --timeout (default
$PRISM_LOCK_WAIT, else 3600 s): nothing was run. 127 when the command cannot be
started. 2 for usage: a missing command, or a name that is not
`[A-Za-z0-9][A-Za-z0-9._-]*` (it becomes a file name).
"""
import errno
import os
import re
import subprocess
import sys
import tempfile
import time

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(newline="\n")
if hasattr(sys.stderr, "reconfigure"):
    sys.stderr.reconfigure(newline="\n")

try:
    import fcntl
    msvcrt = None
except ImportError:  # Windows has neither fcntl nor flock
    fcntl = None
    import msvcrt

NAME = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")
GAVE_UP = 75

# Windows byte-range locks are MANDATORY, not advisory: a holder of byte 0
# would make a waiter's read of the holder line fail with PermissionError
# instead of saying who to wait for. So the lock sits a gigabyte past anything
# this file will ever contain, and the holder line at offset 0 stays readable.
_LOCK_OFFSET = 1 << 30
_LOCK_LENGTH = 1


def take(handle):
    """True when this process now holds the lock, False when somebody else does.

    Raises for anything that is not contention: "could not tell" must never
    read as "it is free".
    """
    if fcntl is not None:
        try:
            fcntl.flock(handle.fileno(), fcntl.LOCK_EX | fcntl.LOCK_NB)
            return True
        except OSError as error:
            if error.errno not in (errno.EACCES, errno.EAGAIN):
                raise
            return False
    handle.seek(_LOCK_OFFSET)
    try:
        msvcrt.locking(handle.fileno(), msvcrt.LK_NBLCK, _LOCK_LENGTH)
        return True
    except OSError as error:
        if error.errno not in (errno.EACCES, errno.EAGAIN, errno.EDEADLOCK):
            raise
        return False


def release(handle):
    if fcntl is not None:
        fcntl.flock(handle.fileno(), fcntl.LOCK_UN)
        return
    handle.seek(_LOCK_OFFSET)
    msvcrt.locking(handle.fileno(), msvcrt.LK_UNLCK, _LOCK_LENGTH)


def lock_dir():
    return os.environ.get("PRISM_LOCK_DIR") or os.path.join(tempfile.gettempdir(), "prism-locks")


def lock_path(name):
    return os.path.join(lock_dir(), name + ".lock")


def run(name, command, timeout):
    """Exit status: the command's, or GAVE_UP, or 127."""
    path = lock_path(name)
    try:
        os.makedirs(os.path.dirname(path), exist_ok=True)
        handle = open(path, "a+", encoding="utf-8")
    except OSError as error:
        sys.stderr.write("prism: cannot open the lock `%s` at %s (%s); nothing was run.\n"
                         % (name, path, error.strerror))
        return GAVE_UP
    with handle:
        deadline = time.monotonic() + timeout
        announced = False
        while not take(handle):
            if not announced:
                handle.seek(0)
                holder = handle.read().strip() or "another run"
                # Said out loud: a silent wait is indistinguishable from a hang,
                # and this one can legitimately last a whole test suite.
                sys.stderr.write("prism: the lock `%s` is busy — waiting for [%s].\n" % (name, holder))
                sys.stderr.flush()
                announced = True
            if time.monotonic() >= deadline:
                sys.stderr.write("prism: gave up after %.0fs waiting for the lock `%s` (%s); nothing was run.\n"
                                 % (timeout, name, path))
                return GAVE_UP
            time.sleep(min(2.0, max(0.05, deadline - time.monotonic())))
        try:
            handle.seek(0)
            handle.truncate()
            handle.write("pid %d since %s in %s: %s\n"
                         % (os.getpid(), time.strftime("%H:%M:%S"), os.getcwd(), " ".join(command)))
            handle.flush()
            try:
                return subprocess.call(command)
            except OSError as error:
                sys.stderr.write("prism: cannot start %s: %s\n" % (command[0], error.strerror))
                return 127
        finally:
            handle.seek(0)
            handle.truncate()
            handle.flush()
            release(handle)


def usage(message):
    sys.stderr.write("prism: %s\nUsage: ./prism lock <name> -- <command> [<arg>...]\n" % message)
    return 2


def main(argv=None):
    args = list(sys.argv[1:] if argv is None else argv)
    try:
        timeout = float(os.environ.get("PRISM_LOCK_WAIT", "3600"))
    except ValueError:
        timeout = 3600.0
    if args[:1] == ["--timeout"]:
        try:
            timeout = float(args[1])
        except (IndexError, ValueError):
            return usage("--timeout needs a number of seconds.")
        args = args[2:]
    if not args or args[0] == "--":
        return usage("name the lock.")
    name, rest = args[0], args[1:]
    if not NAME.match(name):
        return usage("`%s` is not a lock name: use letters, digits, `.`, `_` and `-`." % name)
    if rest[:1] == ["--"]:
        rest = rest[1:]
    if not rest:
        return usage("no command to run; give it after `--`.")
    return run(name, rest, timeout)


if __name__ == "__main__":
    sys.exit(main())
