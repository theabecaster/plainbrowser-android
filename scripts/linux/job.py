#!/usr/bin/env python3
"""Jobs on the Linux test box: three builds and one emulator job at once, never two of one lane, in the order of arrival, through the shared queue's
host `linux`.

    scripts/linux/job.py [--first] [--emulator] [--limit <s>] [--with <path>]... [--carry] [--back <path>]... [--tree <tree>] [--to <folder>] <lane> '<command>'

From inside your worktree. The last COMMIT goes there (its hash is printed), not your open changes.
The command runs in zsh in the tree's root, with
JAVA_HOME, ANDROID_HOME and the Gradle folder set; use `./gradlew --no-daemon --console=plain ...`.
--emulator  the job starts emulators (scripts/avd-set.sh); without it they are refused. One such job at a time
--with  a file or folder of the worktree that git does not know (a kit in carry/), copied along as it is now, when you hand in
        The content blocker's files go along by themselves, as carry/blocker
--carry the whole of carry/, or if that is over 600 MB only the parts that the command names
--back  a file or folder of the tree there, brought back to --to, else build/linux/<time>/; build/test and every TEST-*.xml come back by itself,
        with the number of cases in the last lines
--tree  a tree of git to test instead of the last commit (scripts/check.sh gives the one it made of the open changes)
--limit default 840 s, at most 1140. Never more than the job needs: others wait.
Exit: the command's own; 3 NOT RUN (box away, closed); 124 over the limit; 125 the connection was lost, so nothing is known. Never a pass."""
import argparse
import atexit
import fcntl
import json
import os
import re
import shlex
import shutil
import signal
import subprocess
import sys
import tempfile
import threading
import time

HERE = os.path.dirname(os.path.realpath(__file__))
QUEUE = os.path.expanduser("~/.claude/scripts/plain-remote.zsh")
PLACES, NEEDS_GB = {"build": 3, "emulator": 1}, 14
SSH = ["ssh", "-T", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", "-o", "ServerAliveInterval=10", "-o", "ServerAliveCountMax=4"]


def fail(text, code=3):
    print("linux-job: " + text, file=sys.stderr, flush=True)
    sys.exit(code)


def git(*words):
    return subprocess.run(["git", *words], capture_output=True, text=True).stdout.strip()


# One line for all worktrees: in the main checkout, where the lead keeps the lines of the other machines too.
folder = os.path.join(os.path.dirname(git("rev-parse", "--path-format=absolute", "--git-common-dir") or "/"), "build/lead")


def tools():
    """What goes along beside the tree: the runner, and the emulator scripts for a branch whose own do not know this box yet."""
    root = HERE if os.path.exists(os.path.join(HERE, "avd-set.sh")) else os.path.dirname(HERE)
    return ["-C", HERE, "box.py", "side-by-side.sh", "-C", root, "avd-set.sh", "mac-only.txt" if root == HERE else "linux/mac-only.txt", *("lib/" + name for name in ("avd.zsh", "avd-guard.pl", "avd-limit.pl", "avd-profiles.tsv"))]


def closed(limit):
    """linux-closed: nothing goes there. linux-until: a time, "2026-12-31 08:45"; no job may still run then."""
    if os.path.exists(os.path.join(folder, "linux-closed")):
        return "NOT RUN: the box is closed for us (build/lead/linux-closed)"
    try:
        until = open(os.path.join(folder, "linux-until")).read().strip()
    except FileNotFoundError:
        return None
    if time.time() + limit + 60 > time.mktime(time.strptime(until, "%Y-%m-%d %H:%M")):
        return f"NOT RUN: the box is ours until {until}, and this job may take {limit} s"
    return None


def alive(pid):
    try:
        os.kill(pid, 0)
        return True
    except PermissionError:
        return True
    except ProcessLookupError:
        return False


# In the queue's slot, on this Mac: carries the tree over, runs, brings the results back, tidies up.
def drive(job):
    if os.environ.get("PLAIN_ON_LINUX") != "1":
        fail("NOT RUN: this is not the Linux box's slot")
    said = closed(job["limit"])
    if said:
        fail(said)
    kind = job.get("kind", "build")
    box, lane, ended = os.environ["PLAIN_LINUX_HOST"], job["lane"], threading.Event()
    place = f"plain-android/lanes/{lane}"
    current = []

    def stop(*_):
        ended.set()
        for process in current:
            if process.stdin:
                try:
                    process.stdin.close()       # box.py stops the job on this, ends with its last line, and ssh with it
                except (OSError, ValueError):
                    pass
    for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        signal.signal(number, stop)

    def send(source, target):
        """Copies a tar stream into a folder there; both ends must be well."""
        with subprocess.Popen(source, stdout=subprocess.PIPE) as out:
            code = subprocess.run([*SSH, box, f"mkdir -p {target} && /usr/bin/tar -xf - -C {target}"], stdin=out.stdout).returncode
        if code or out.returncode:
            fail(f"NOT RUN: the copy to {target} failed ({out.returncode}, {code})")

    def tidy():
        subprocess.run([*SSH, box, f"/usr/bin/rm -rf {place}"], stdin=subprocess.DEVNULL, timeout=120)

    began = time.time()
    tar = ["/usr/bin/tar", "--no-mac-metadata", "--no-xattrs", "-cf", "-"]
    # Held until this process has tidied up: a job of the same lane that was stopped may still be at it, and would take this one's folder away.
    os.makedirs(os.path.join(folder, "linux-locks"), exist_ok=True)
    lock = open(os.path.join(folder, "linux-locks", lane), "a")
    for turn in range(120):
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            break
        except OSError:
            time.sleep(1)
    else:
        fail("NOT RUN: a job of this lane from before does not end")
    # On the box one whose client died may still be there for a minute.
    subprocess.run([*SSH, box, f"/usr/bin/systemctl --user stop plain-{lane}.service 2>/dev/null; /usr/bin/rm -rf {place}"], stdin=subprocess.DEVNULL, check=True, timeout=120)
    try:
        send(["git", "archive", "--format=tar", job["commit"]], place + "/src")
        send([*tar, *tools()], place + "/tools")
        if job["with"]:
            send([*tar, "-C", job.get("kit") or ".", *job["with"]], place + "/src")
        if ended.is_set():
            return 143
        print(f"linux-job: {lane} at {job['commit'][:10]}, copied in {time.time() - began:.0f} s", file=sys.stderr, flush=True)
        client = subprocess.Popen([*SSH, box, f"/usr/bin/python3 -B {place}/tools/box.py {lane} {job['limit']}"], stdin=subprocess.PIPE, stdout=subprocess.PIPE, bufsize=0)
        current.append(client)
        client.stdin.write((json.dumps({"command": job["command"], "kind": kind, "with": job["with"]}) + "\n").encode())

        def beat():
            while client.poll() is None:
                # linux-job.py itself was killed with no chance to pass a signal on
                if not alive(job["pid"]) or ended.is_set():
                    stop()
                    return
                try:
                    client.stdin.write(b".\n")
                except (OSError, ValueError):
                    return
                ended.wait(5)
        threading.Thread(target=beat, daemon=True).start()
        last = b""
        for line in client.stdout:
            sys.stdout.buffer.write(line)
            sys.stdout.buffer.flush()
            last = line if line.strip() else last
            if line.startswith(b"linux-box: LOW MEMORY"):
                with open(os.path.join(folder, "linux-memory.log"), "a") as file:
                    file.write(f"{time.strftime('%F %T')} {lane}: {line.decode().strip()}\n")
        code = client.wait()
        end = re.match(rb"linux-box: END \S+ exit=(\d+) ", last)
        if ended.is_set():
            return 143
        if last.startswith(b"linux-box: NOT RUN"):
            return 3
        if not end or int(end.group(1)) != code:
            print(f"linux-job: UNKNOWN, no pass: the job's last line did not come back (ssh ended with {code})", file=sys.stderr, flush=True)
            return 125
        bring(box, place, job)
        return code
    finally:
        tidy()


def bring(box, place, job):
    wanted = ["build/test", *job["back"]]
    names = " ".join(shlex.quote(path) for path in wanted)
    target = job.get("to") or os.path.join("build/linux", time.strftime("%Y%m%d-%H%M%S") + f"-{os.getpid()}")
    listed = subprocess.run([*SSH, box, f"cd {place}/src && for f in {names}; do [ -e \"$f\" ] && printf '%s\\n' \"$f\"; done; true"], capture_output=True, text=True, stdin=subprocess.DEVNULL).stdout.split("\n")
    there = [path for path in wanted if path in listed]
    reports = json.loads(subprocess.run([*SSH, box, f"/usr/bin/cat {place}/reports.json"], capture_output=True, text=True, stdin=subprocess.DEVNULL).stdout or "[]")
    for path in job["back"]:
        if path not in there:
            print(f"linux-job: {path} was not there to bring back", file=sys.stderr, flush=True)
    there += reports
    if there:
        os.makedirs(target, exist_ok=True)
        names = tempfile.TemporaryFile()        # thousands of names are too long for a command
        names.write("\n".join(there).encode())
        names.seek(0)
        with subprocess.Popen([*SSH, box, f"/usr/bin/tar -C {place}/src -czf - --verbatim-files-from -T -"], stdin=names, stdout=subprocess.PIPE) as out:
            code = subprocess.run(["/usr/bin/tar", "-xzf", "-", "-C", target], stdin=out.stdout).returncode
        print(f"linux-job: results in {target}" if not code and not out.returncode else "linux-job: the results did NOT come back whole", file=sys.stderr, flush=True)


def ahead_of(line, mine, kind):
    """The tickets that this one waits for. A ticket <rank>.<time>.<pid>.<lane>:<kind> lives as long as its process, so also while its job runs."""
    own = mine.split(".", 3)[3].rsplit(":", 1)[0]
    lanes, same, others = set(), [], []
    for name in sorted(os.listdir(line)):
        if not alive(int(name.split(".")[2])):
            try:
                os.unlink(os.path.join(line, name))
            except FileNotFoundError:
                pass
            continue
        if name >= mine:
            break
        lane, _, sort = name.split(".", 3)[3].partition(":")
        if lane == own:
            same.append(lane)
        elif lane not in lanes and sort == kind:        # one that waits for its own lane holds nobody up
            others.append(lane)
        lanes.add(lane)
    return same or (others if len(others) >= PLACES[kind] else [])


def free_gb():
    """The memory that the box has left, or None when it does not say."""
    box = os.environ.get("PLAIN_LINUX_HOST") or next(iter(re.findall(r"^PLAIN_LINUX_HOST=([\w.@-]+)", open(os.path.expanduser("~/plainbrowser/scripts/local.env")).read(), re.M)), "")
    try:
        said = subprocess.run([*SSH, box, "/usr/bin/cat /proc/meminfo"], capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=30).stdout
    except subprocess.TimeoutExpired:
        return None
    found = re.search(r"MemAvailable: +(\d+)", said)
    return int(found.group(1)) / 1048576 if found else None


def wait(line, mine, kind):
    said = None
    while True:
        ahead = ahead_of(line, mine, kind)
        if not ahead:
            free = free_gb()
            if free is None or free >= NEEDS_GB:        # a box that does not answer is the queue's to judge
                return
            ahead = [f"other work: {free:.0f} GB of memory are free, {NEEDS_GB} are needed"]
            time.sleep(12)
        if ahead != said:
            print("linux-job: behind " + ", ".join(ahead), file=sys.stderr, flush=True)
            said = ahead
        time.sleep(3)


def main():
    if sys.argv[1:2] == ["--drive"]:
        return drive(json.loads(sys.argv[2]))
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--first", action="store_true")
    parser.add_argument("--emulator", action="store_true")
    parser.add_argument("--limit", type=int, default=840)
    parser.add_argument("--with", action="append", default=[], dest="extra")
    parser.add_argument("--carry", action="store_true")
    parser.add_argument("--back", action="append", default=[])
    parser.add_argument("--tree")
    parser.add_argument("--to")
    parser.add_argument("lane")
    parser.add_argument("command")
    args = parser.parse_args()
    root = git("rev-parse", "--show-toplevel") or "/"
    # It must never run in another checkout, the iPhone's repo above all.
    if not os.path.exists(os.path.join(root, "gradle/modules.tsv")) or not os.path.isdir(folder):
        fail("start it inside a worktree of Plain for Android, not in " + os.getcwd(), 2)
    os.chdir(root)
    lane = args.lane if args.lane.startswith("android-") else "android-" + args.lane
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", lane):
        fail("a lane is letters, digits, . _ -", 2)
    if not 0 < args.limit <= 1140:
        fail("--limit is at most 1140 s", 2)
    if args.carry and os.path.isdir("carry"):
        size = int(subprocess.run(["/usr/bin/du", "-sk", "carry"], capture_output=True, text=True).stdout.split()[0]) // 1024
        named = sorted({"carry/" + name for name in re.findall(r"\bcarry/([\w.@+-]+)", args.command)})
        args.extra += ["carry"] if size <= 600 else named
        if size > 600:
            print(f"linux-job: carry/ holds {size} MB, so only what the command names goes along: {' '.join(named) or 'nothing'}. Name the rest with --with", file=sys.stderr, flush=True)
    # The box cannot build the content blocker's files, and no app is packaged without them. They are checked again there.
    if os.path.exists("tools/blocklists/store.py"):
        found = subprocess.run([sys.executable, "-B", "tools/blocklists/store.py", "carry"], capture_output=True, text=True)
        if found.returncode:
            print("linux-job: the content blocker's files do not go along, so no app can be packaged there: " + found.stderr.strip(), file=sys.stderr, flush=True)
        elif not {"carry", "carry/blocker"} & set(args.extra):
            args.extra.append("carry/blocker")
    for path in args.extra + args.back:
        if path.startswith(("/", "-")) or ".." in path.split("/"):
            fail(f"{path} is not a path inside the worktree", 2)
    for path in args.extra:
        if not os.path.exists(path):
            fail(f"{path} is not there", 2)
    said = closed(args.limit)
    if said:
        fail(said)
    for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
        signal.signal(number, lambda number, _: sys.exit(128 + number))
    commit = git("rev-parse", "--verify", (args.tree or "HEAD") + ("^{tree}" if args.tree else "^{commit}"))
    if not commit:
        fail(f"git does not know {args.tree or 'HEAD'}", 2)
    if not args.tree and git("status", "--porcelain", "-uno"):
        print(f"linux-job: your open changes are NOT tested, only the commit {commit[:10]}", file=sys.stderr, flush=True)

    # Frozen now: what you write into carry/ while the job waits is not tested. A clone costs no space.
    kit = None
    if args.extra:
        kit = os.path.join(root, "build/linux", f"kit-{os.getpid()}")
        for path in args.extra:
            os.makedirs(os.path.join(kit, os.path.dirname(path)), exist_ok=True)
            subprocess.run(["/bin/cp", "-Rc", path, os.path.join(kit, path)], check=True)
        atexit.register(shutil.rmtree, kit, ignore_errors=True)
    kind = "emulator" if args.emulator else "build"
    line = os.path.join(folder, "linux-line")
    os.makedirs(line, exist_ok=True)
    mine = "%d.%020d.%d.%s:%s" % (0 if args.first else 1, time.time_ns(), os.getpid(), lane, kind)
    open(os.path.join(line, mine), "x").close()
    wait(line, mine, kind)
    said = closed(args.limit)
    if said:
        fail(said)
    job = {"lane": lane, "commit": commit, "command": args.command, "limit": args.limit, "with": args.extra, "kit": kit, "back": args.back, "to": args.to, "kind": kind, "pid": os.getpid()}
    # On a Mac, where the queue sends the job when the box is away, this says so and ends.
    words = ('[ "${PLAIN_ON_LINUX:-}" = 1 ] || { echo "linux-job: NOT RUN: the Linux box is away; nothing was tested" >&2; exit 3; }; '
             f"exec /usr/bin/python3 -B {shlex.quote(os.path.join(HERE, 'job.py'))} --drive {shlex.quote(json.dumps(job))}")
    os.environ["PLAIN_REMOTE_KIND"] = "build" if kind == "build" else "sim"
    client = subprocess.Popen([QUEUE, "linux", lane, words])
    for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):       # until here a signal ends the wait, below it ends the job
        signal.signal(number, lambda *_: client.send_signal(signal.SIGTERM))
    code = client.wait()
    return code if code >= 0 else 128 - code


if __name__ == "__main__":
    sys.exit(main())
