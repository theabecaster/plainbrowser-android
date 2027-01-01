#!/usr/bin/env python3
"""Runs a command and leaves nothing of it behind. `swift test` starts its test helper in a process group of its own, so a signal to the group of `swift test`
does not reach the helper: one with a loop without an end then runs on for hours.

A second process, the keeper, stands beside the command. It knows every process that belongs to it: all of its session, and each child of one of these that it
has seen beside its parent, also when that parent has gone since. It looks about three times a second: one that leaves the session and loses its parent between
two looks stays unknown. It ends them all (TERM, then KILL) when the command is over, when it is told to, and when the program that asked for it is gone, in
whatever way: that one holds the other end of a pipe.

    keeper.py <command>...          the keeper itself; its stdin is the pipe
"""
import os
import select
import signal
import subprocess
import sys
import time

GRACE, LAST = 4, 10         # seconds from TERM to KILL, and from KILL to giving up. The queue gives a stopped job 30
LEFT = 97                   # the keeper's own code when something would not end


def table():
    """Every process that is not over: its parent, and when it started, so that a number that is used again is another process."""
    found = {}
    for line in subprocess.run(["/bin/ps", "-A", "-o", "pid=,ppid=,stat=,lstart="], capture_output=True, text=True, check=True).stdout.splitlines():
        pid, parent, state, started = line.split(None, 3)
        if not state.startswith("Z"):
            found[int(pid)] = (int(parent), started.strip())
    return found


def session(pid):
    try:
        return os.getsid(pid)
    except OSError:
        return None


class Tree:
    """The processes of a command, by number and start."""
    def __init__(self, leader):
        self.leader, self.known = leader, {}

    def left(self):
        now, me = table(), os.getpid()
        here = {pid for pid, started in self.known.items() if pid in now and now[pid][1] == started}
        here |= {pid for pid in now if session(pid) == self.leader}
        grown = True
        while grown:
            more = {pid for pid, (parent, _) in now.items() if parent in here and pid not in here}
            grown, here = bool(more), here | more
        here.discard(me)
        self.known.update({pid: now[pid][1] for pid in here if pid in now})
        return here & set(now)

    def signal(self, number):
        for pid in self.left():
            try:
                os.kill(pid, number)
            except OSError:
                pass

    def end(self, reap):
        """TERM, KILL, and True when none is left."""
        for number, seconds in ((signal.SIGTERM, GRACE), (signal.SIGKILL, LAST)):
            until = time.monotonic() + seconds
            self.signal(number)
            while time.monotonic() < until:
                reap()
                if not self.left():
                    return True
                if number == signal.SIGKILL:
                    self.signal(number)         # one that was started in between
                time.sleep(0.1)
        return not self.left()


def keep(command):
    told, (bell, ring) = [], os.pipe()
    os.set_blocking(ring, False)
    signal.set_wakeup_fd(ring)                  # any signal ends the wait below at once, the end of the command too
    signal.signal(signal.SIGCHLD, lambda number, _: None)
    for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        signal.signal(number, lambda number, _: told.append(number))
    job = subprocess.Popen(command, stdin=subprocess.DEVNULL, start_new_session=True)
    tree = Tree(job.pid)
    while job.poll() is None and not told:
        tree.left()                             # learns who belongs to it while the parents are still there
        ready = select.select([0, bell], [], [], 0.3)[0]
        if bell in ready:
            os.read(bell, 4096)
        if 0 in ready and not os.read(0, 4096):
            break                               # who asked for this is gone, or wants an end
    if not tree.end(job.poll):
        print("keeper: these would not end: %s" % sorted(tree.left()), file=sys.stderr, flush=True)
        return LEFT
    return job.returncode if job.returncode is not None and job.returncode >= 0 else 128 + abs(job.returncode or 0)


class Kept:
    """A command with its keeper. Whoever made it calls stop() in a `finally`."""
    def __init__(self, command, folder, said, extra):
        theirs, self.life = os.pipe()
        try:
            self.keeper = subprocess.Popen([sys.executable, os.path.abspath(__file__)] + command, cwd=str(folder), stdin=theirs, stdout=said, stderr=said, start_new_session=True, env={**os.environ, **extra})
        except BaseException:
            os.close(self.life)
            raise
        finally:
            os.close(theirs)

    def poll(self):
        return self.keeper.poll()

    def wait(self, seconds):
        return self.keeper.wait(timeout=seconds)

    def stop(self):
        """Everything of the command is over after this. The code of the command, or LEFT."""
        if self.life is not None:
            os.close(self.life)
            self.life = None
        return self.keeper.wait(timeout=GRACE + LAST + 15)


def helpers(places):
    """The test helpers that run a package under one of these folders."""
    found = []
    for line in subprocess.run(["/bin/ps", "-axww", "-o", "pid=,command="], capture_output=True, text=True, errors="replace", check=True).stdout.splitlines():
        pid, _, command = line.strip().partition(" ")
        if any(str(place) + "/" in command for place in places) and ("swiftpm-testing-helper" in command or ".xctest" in command):
            found.append(int(pid))
    return found


if __name__ == "__main__":
    sys.exit(keep(sys.argv[1:]))
