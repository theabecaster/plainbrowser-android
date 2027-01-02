#!/usr/bin/env python3
"""Jobs on the Linux test box: four at once, one to three of them on emulators, never two of one lane, in the order of arrival, through the shared
queue's host `linux`. build/lead/linux-emulators holds how many emulator jobs: 2, else one (and three builds).
With 2, build/lead/linux-third, a time as "2026-12-31 08:45", lets a third one run beside them until then, on a set of its own that has phone:37.2
alone. One build runs beside the three. All work of the iPhone project there goes before it, and the file goes by itself when the box gets too full.

    scripts/linux/job.py [--first] [--emulator] [--both] [--limit <s>] [--with <path>]... [--carry] [--back <path>]... [--tree <tree>] [--to <folder>] <lane> '<command>'

From inside your worktree. The last COMMIT goes there (its hash is printed), not your open changes.
The command runs in zsh in the tree's root, with
JAVA_HOME, ANDROID_HOME and the Gradle folder set; use `./gradlew --no-daemon --console=plain ...`.
--emulator  the job starts emulators (scripts/avd-set.sh); without it they are refused
--both  it starts two emulators side by side, so no other emulator job runs beside it. Known by itself when the command, or a file
        of --with that it names, says so
--with  a file or folder of the worktree that git does not know (a kit in carry/), copied along as it is now, when you hand in
        The content blocker's files go along by themselves, as carry/blocker
--carry the whole of carry/, or if that is over 600 MB only the parts that the command names
--back  a file or folder of the tree there, brought back to --to, else build/linux/<time>/; build/test and every TEST-*.xml come back by itself,
        with the number of cases in the last lines
--tree  a tree of git to test instead of the last commit (scripts/check.sh gives the one it made of the open changes)
--limit default 840 s, at most 1140. Never more than the job needs: others wait.
Exit: the command's own; 3 NOT RUN (box away, the time of linux-until, or the box was closed while it ran); 124 over the limit; 125 the connection was lost, so nothing is known. Never a pass."""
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
from pathlib import Path

HERE = os.path.dirname(os.path.realpath(__file__))
QUEUE = os.path.expanduser("~/.claude/scripts/plain-remote.zsh")
JOBS, NEEDS_GB = 4, 14
THIRD = "phone:37.2"                    # the one emulator of the third set
BESIDE_GB, BESIDE_LOAD = 20, 32         # what must be free, and the load that must not be reached, before an emulator job starts beside another
TWO = re.compile(r"side-by-side\.sh|PLAIN_EMULATORS=[2-9]|avd-set\.sh +--run +[^\s,]+,")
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


COPY_LIMIT = 300    # seconds on the box; the largest kit so far took 48
CLOSED = os.environ.get("PLAIN_LINUX_CLOSED") or os.path.join(folder, "linux-closed")


def shut(file):
    """linux-closed: what runs there is stopped, and what waits keeps its place until the file is gone. PLAIN_LINUX_CLOSED names another file for one ticket alone: a
    proof of the stop."""
    return f"the box is closed for us ({file})" if os.path.exists(file) else None


def ends_soon(limit):
    """linux-until: a time, "2026-12-31 08:45"; no job may still run then."""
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
    said = ends_soon(job["limit"])
    if said:
        fail(said)
    said = shut(job.get("closed", CLOSED))
    if said:
        if "ticket" not in job:                 # handed in by an older client, which does not wait again
            fail("NOT RUN: " + said)
        with open(job["ticket"], "w") as file:
            file.write(f"{job['need']}\n")       # gives the slot back: main() waits again
        return 3
    kind = job.get("kind", "build")
    box, lane, ended = os.environ["PLAIN_LINUX_HOST"], job["lane"], threading.Event()
    place = f"plain-android/lanes/{lane}"
    current, sent_away = [], []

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
        """Copies a tar stream into a folder there; both ends must be well. A link that breaks without a word leaves the other end waiting: it has an end of its own."""
        with subprocess.Popen(source, stdout=subprocess.PIPE) as out:
            code = subprocess.run([*SSH, box, f"mkdir -p {target} && exec /usr/bin/timeout {COPY_LIMIT} /usr/bin/tar -xf - -C {target}"], stdin=out.stdout).returncode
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
        client.stdin.write((json.dumps({"command": job["command"], "kind": kind, "place": job.get("place", 1), "with": job["with"]}) + "\n").encode())

        def beat():
            while client.poll() is None:
                said = shut(job.get("closed", CLOSED))
                if said:
                    sent_away.append(said)
                # job.py itself was killed with no chance to pass a signal on
                if said or not alive(job["pid"]) or ended.is_set():
                    stop()
                    return
                try:
                    client.stdin.write(b".\n")
                except (OSError, ValueError):
                    return
                ended.wait(2)
        threading.Thread(target=beat, daemon=True).start()
        last = b""
        for line in client.stdout:
            sys.stdout.buffer.write(line)
            sys.stdout.buffer.flush()
            last = line if line.strip() else last
            if line.startswith(b"linux-box: LOW MEMORY"):
                with open(os.path.join(folder, "linux-memory.log"), "a") as file:
                    file.write(f"{time.strftime('%F %T')} {lane}: {one_again(line.decode().strip())}\n")
            if line.startswith(b"linux-box: TOO FULL FOR THREE"):
                with open(os.path.join(folder, "linux-memory.log"), "a") as file:
                    file.write(f"{time.strftime('%F %T')} {lane}: {two_again(line.decode().strip())}\n")
        code = client.wait()
        end = re.match(rb"linux-box: END \S+ exit=(\d+) ", last)
        if sent_away and (not end or b": its client is gone" in last):
            print(f"linux-job: NOT RUN: {sent_away[0]}; it was stopped on its way, and nothing counts of what it said. Hand it in again later", file=sys.stderr, flush=True)
            return 3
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
        with subprocess.Popen([*SSH, box, f"exec /usr/bin/timeout {COPY_LIMIT} /usr/bin/tar -C {place}/src -czf - --verbatim-files-from -T -"], stdin=names, stdout=subprocess.PIPE) as out:
            code = subprocess.run(["/usr/bin/tar", "-xzf", "-", "-C", target], stdin=out.stdout).returncode
        print(f"linux-job: results in {target}" if not code and not out.returncode else "linux-job: the results did NOT come back whole", file=sys.stderr, flush=True)


def emulators():
    """How many emulator jobs may run at once: the one number that is changed to go back to one."""
    try:
        with open(os.path.join(folder, "linux-emulators")) as file:
            return 2 if file.read().strip() == "2" else 1
    except FileNotFoundError:
        return 1


def one_again(why):
    """Short of memory: one emulator place from now on, until somebody writes 2 again."""
    if emulators() == 2:
        with open(os.path.join(folder, "linux-emulators"), "w") as file:
            file.write("1\n")
        return f"{why}; BACK TO ONE emulator place (build/lead/linux-emulators)"
    return why


def third_is_open(limit):
    """linux-third: until when a third emulator job may run. One that could still run then does not begin."""
    try:
        with open(os.path.join(folder, "linux-third")) as file:
            until = time.mktime(time.strptime(file.read().strip(), "%Y-%m-%d %H:%M"))
    except (FileNotFoundError, ValueError):
        return False
    return emulators() == 2 and time.time() + limit + 60 <= until


def two_again(why):
    """The box is too full for three: no third one begins from now on, until somebody writes the file again."""
    try:
        os.unlink(os.path.join(folder, "linux-third"))
    except FileNotFoundError:
        return why
    return f"{why}; BACK TO TWO emulator places (build/lead/linux-third is gone)"


THIRDS = []                             # the lock of the third place, held while this process lives


def take_third():
    file = open(os.path.join(folder, "linux-locks-third"), "a")
    try:
        fcntl.flock(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        file.close()
        return False
    THIRDS.append(file)
    return True


def let_go():
    while THIRDS:
        THIRDS.pop().close()


def running(line, mine, all):
    """How many builds run, and whether an emulator job has the third place: its ticket counts for none of the two."""
    found = [read(line, name, all)[1:] for name in os.listdir(line) if name != mine and alive(int(name.split(".")[2]))]
    return sum(kind == "build" and bool(slot) for kind, _, slot in found), any(kind == "emulator" and not count and slot for kind, count, slot in found)


def may_be_third(line, mine, ahead, limit, all):
    """Whether this job, for which the two places are taken, begins as the third."""
    if mine.split(".", 3)[3].rsplit(":", 1)[0] in ahead or not third_is_open(limit) or not all:
        return False
    builds, is_taken = running(line, mine, all)
    if is_taken or builds > JOBS - 3 or any(not lane.startswith("android-") for lane in map(asked_of, (command for _, command in all.values())) if lane):
        return False
    return not held_back(asked_box(), True, all) and take_third()


def processes():
    """This Mac's processes, pid: (parent, command), or None when ps does not say."""
    found = {}
    for row in subprocess.run(["/bin/ps", "-ww", "-Ao", "pid=,ppid=,command="], capture_output=True, text=True, errors="replace").stdout.splitlines():
        words = row.split(None, 2)
        if len(words) == 3:
            found[int(words[0])] = (int(words[1]), words[2])
    return found if os.getpid() in found else None


def asked_of(command):
    """The lane of a process that is the shared queue's script at work for the box, or None."""
    found = re.match(r"(?:\S*zsh )?\S*/plain-remote\.zsh linux (\S+)", command)
    return found and found.group(1)


def others_there(all):
    """Whose work on the box lets no second emulator start: a measuring job, in line too, or a simulator, which holds the queue's first slot."""
    for pid, (parent, command) in all.items():
        if asked_of(command) == "server-load":
            return "server-load"
        if re.match(r"/usr/bin/lockf -s -t 0 -k \S+/plain-linux\.lock ", command):
            while pid in all and not asked_of(all[pid][1]):
                pid = all[pid][0]
            lane = asked_of(all[pid][1]) if pid in all else "unknown"
            if not lane.startswith("android-"):
                return f"a simulator job ({lane})"
    return None


def read(line, name, all):
    """A ticket <rank>.<time>.<pid>.<lane>:<kind>: its lane, its kind, its emulators, and the queue's slot that it has taken: sim, build or none yet.
    An empty one is from before there were two places: it counts as two emulators, and runs once the queue's script is its child."""
    pid, rest = name.split(".", 3)[2:]
    lane, _, kind = rest.partition(":")
    try:
        with open(os.path.join(line, name)) as file:
            words = file.read().split()
    except FileNotFoundError:
        words = []
    if words:
        return lane, kind, int(words[0]), words[1] if len(words) > 1 else ""
    runs = all is None or any(parent == int(pid) and asked_of(command) for parent, command in all.values())
    return lane, kind, 2, ("sim" if kind == "emulator" else "build") if runs else ""


def ahead_of(line, mine, kind, need, places, all):
    """The lanes that this ticket waits for, and the slots of the emulator jobs that run. A ticket lives as long as its process, so also while its job runs."""
    own = mine.split(".", 3)[3].rsplit(":", 1)[0]
    lanes, same, others, slots = set(), [], [], []
    for name in sorted(os.listdir(line)):
        if name == mine:
            continue
        if not alive(int(name.split(".")[2])):
            try:
                os.unlink(os.path.join(line, name))
            except FileNotFoundError:
                pass
            continue
        lane, sort, emulated, slot = read(line, name, all)
        if name > mine and not slot:            # one that came later counts only once it runs: a --first came after it
            continue
        if lane == own:
            same.append(lane)
        elif sort == kind and (slot or lane not in lanes):        # one that waits for its own lane holds nobody up
            others.append((lane, min(emulated, places) if kind == "emulator" else 1, slot))
            slots += [slot] if slot and kind == "emulator" else []
        lanes.add(lane)
    full = sum(count for _, count, _ in others) + min(need, places) > places
    if not same and not full and any(not slot for _, _, slot in others) and kind == "emulator":
        full = True                             # the one before this takes its slot first
    return same or ([lane for lane, _, _ in others] if full else []), slots


def asked_box():
    """The memory that the box has left in GB and its load, or None when it does not say."""
    box = os.environ.get("PLAIN_LINUX_HOST") or next(iter(re.findall(r"^PLAIN_LINUX_HOST=([\w.@-]+)", open(os.path.expanduser("~/plainbrowser/scripts/local.env")).read(), re.M)), "")
    try:
        said = subprocess.run([*SSH, box, "/usr/bin/cat /proc/meminfo /proc/loadavg"], capture_output=True, text=True, stdin=subprocess.DEVNULL, timeout=30).stdout
    except subprocess.TimeoutExpired:
        return None
    free, load = re.search(r"MemAvailable: +(\d+)", said), re.search(r"^([\d.]+) [\d.]+ [\d.]+ \d+/\d+ ", said, re.M)
    return (int(free.group(1)) / 1048576, float(load.group(1))) if free and load else None


def held_back(box, beside, all):
    """Why a job whose turn it is does not start yet. [beside]: an emulator job that starts while another runs; for it nothing may stay unknown."""
    if beside:
        other = others_there(all) if all else "unknown work: ps does not say what runs"
        if other:
            return f"{other}: no second emulator beside it"
        if not box:
            return "the box does not say how much is free: no second emulator"
        if box[1] >= BESIDE_LOAD:
            return f"other work: the load is {box[1]:.0f}, a second emulator starts under {BESIDE_LOAD}"
    needed = BESIDE_GB if beside else NEEDS_GB
    if box and box[0] < needed:                 # for the rest a box that does not answer is the queue's to judge
        return f"other work: {box[0]:.0f} GB of memory are free, {needed} are needed"
    return None


def wait(line, mine, kind, need, limit=None):
    """Until it is this ticket's turn. The queue's slot for it: an emulator job beside another takes one of the builds' slots (job.py alone may ask for that).
    [limit] is there when it may also be the third: so many seconds it takes at most."""
    said = None
    while True:
        all = processes()
        places = emulators()
        ahead, slots = ahead_of(line, mine, kind, need, places if kind == "emulator" else JOBS - places - running(line, mine, all)[1], all)
        held = shut(CLOSED)
        if held:
            ahead = []
        elif ahead and limit and need == 1 and may_be_third(line, mine, ahead, limit, all):
            with open(os.path.join(line, mine), "w") as file:
                file.write("0 build\n")
            return "third"
        elif not ahead:
            held = held_back(asked_box(), bool(slots), all)
            if not held:
                slot = "build" if kind == "build" or "sim" in slots else "sim"
                with open(os.path.join(line, mine), "w") as file:
                    file.write(f"{need} {slot}\n")
                return slot
        reason = ", ".join(ahead) or held
        if reason != said:
            print("linux-job: behind " + reason, file=sys.stderr, flush=True)
            said = reason
        time.sleep(3 if ahead else 15)          # each of these asked the box


def wants_two(command, kit):
    """Whether the command starts two emulators at once, by its own words or those of a script from the kit that it names."""
    named = [os.path.join(kit, path) for path in re.findall(r"[\w./@+-]+", command) if not path.startswith("/") and ".." not in path] if kit else []
    return any(TWO.search(text) for text in [command, *(Path(path).read_text(errors="replace") for path in named if os.path.isfile(path))])


def fits_third(command, kit):
    """Whether all emulators that the command names, by its own words or those of a script from the kit, are the third set's. One that names none waits for the other two."""
    named = [os.path.join(kit, path) for path in re.findall(r"[\w./@+-]+", command) if not path.startswith("/") and ".." not in path] if kit else []
    wanted = [spec for text in [command, *(Path(path).read_text(errors="replace") for path in named if os.path.isfile(path))] for spec in re.findall(r"avd-set\.sh +--run +(\S+)", text)]
    return bool(wanted) and set(wanted) == {THIRD}


def main():
    if sys.argv[1:2] == ["--drive"]:
        return drive(json.loads(sys.argv[2]))
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--first", action="store_true")
    parser.add_argument("--emulator", action="store_true")
    parser.add_argument("--both", action="store_true")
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
    said = ends_soon(args.limit)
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
    need = 2 if args.emulator and (args.both or wants_two(args.command, kit)) else 1
    line = os.path.join(folder, "linux-line")
    os.makedirs(line, exist_ok=True)
    mine = "%d.%020d.%d.%s:%s" % (0 if args.first else 1, time.time_ns(), os.getpid(), lane, kind)
    with open(os.path.join(line, mine), "x") as file:
        file.write(f"{need}\n")
    atexit.register(lambda: os.path.exists(os.path.join(line, mine)) and os.unlink(os.path.join(line, mine)))
    limit = args.limit if args.emulator and fits_third(args.command, kit) else None
    while True:
        let_go()
        slot = wait(line, mine, kind, need, limit)
        said = ends_soon(args.limit)
        if said:
            fail(said)
        beside = kind == "emulator" and slot != "sim"
        job = {"lane": lane, "commit": commit, "command": args.command, "limit": args.limit, "with": args.extra, "kit": kit, "back": args.back, "to": args.to, "kind": kind, "place": 3 if slot == "third" else 2 if beside else 1, "closed": CLOSED, "ticket": os.path.join(line, mine), "need": need, "pid": os.getpid()}
        # On a Mac, where the queue sends the job when the box is away, this says so and ends.
        words = ('[ "${PLAIN_ON_LINUX:-}" = 1 ] || { echo "linux-job: NOT RUN: the Linux box is away; nothing was tested" >&2; exit 3; }; '
                 f"exec /usr/bin/python3 -B {shlex.quote(os.path.join(HERE, 'job.py'))} --drive {shlex.quote(json.dumps(job))}")
        os.environ["PLAIN_REMOTE_KIND"] = "build" if beside else slot
        # The queue has one slot for emulators there. The second job has the builds' kind, and a name that says what it is; on a Mac avd.zsh refuses that.
        client = subprocess.Popen([QUEUE, "linux", lane + "-emulator" if beside else lane, words])
        for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):       # until here a signal ends the wait, below it ends the job
            signal.signal(number, lambda *_: client.send_signal(signal.SIGTERM))
        code = client.wait()
        with open(os.path.join(line, mine)) as file:
            if len(file.read().split()) > 1 or code != 3:
                break
        for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP):
            signal.signal(number, lambda number, _: sys.exit(128 + number))
    return code if code >= 0 else 128 - code


if __name__ == "__main__":
    sys.exit(main())
