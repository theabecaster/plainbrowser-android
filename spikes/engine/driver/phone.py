"""One session with a borrowed phone: checks it, runs the parts, and leaves it as it was, also after an error, Ctrl-C or TERM.

  phone.py <serial | usb> [--pages <folder>] [--out <folder>] [--rounds <n>] [--database <folder>] [<part>...]

  checks    gate G1: the eye's own exactness, the ten pages, the ground: whether the numbers after it mean anything
  trial     one page and one start of every sort; when anything in it fails, the session ends there
  database  gate G4: the history search, from the files that the database lane's `pixel.sh --build-only` made; needs --database <their folder>
  order     gate G1: what the page before costs the next one: the reference pages after a quick and a slow one, in the same
            tab and a new one, from the same site and another
  waits     gate G1, for that finding: one slow page before or two, and waits each after each
  cover     gate G1: what hiding the engine's first frames costs
  more      gate G1: private sessions, the other pages, downloads, and every control
  database-more   what G4 does not need: the cache size and the hooks

Without a part all but the last run, in this order, which is that of their value: a session cut short still gives something.
`usb` is the one phone on a cable: then the serial stands in no command line. The serial is never written: every line of the parts
goes through this program, which takes it out.

It puts nothing on the phone but our own test packages and files in /data/local/tmp, and changes one setting, "stay awake while charging",
which it puts back. It does not start on a phone that is locked, warm, nearly empty or full, and stops when the phone gets warm.
A kill -9 leaves things behind: then run it again with --clean.
"""
import argparse
import json
import os
import re
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

import tied

HERE = Path(__file__).resolve().parent.parent
ADB = os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb")
PACKAGES = ["com.plainbrowser.spike.engine.webview"]
OURS = ["com.plainbrowser.spike.eye.Eye", "com.plainbrowser.bench.sqlite.MainKt"]       # started by the shell, not as apps
TEMPORARY = "/data/local/tmp"
EYE = TEMPORARY + "/plain-eye.apk"
# Where Android keeps something for a package besides its app's folder, which run.py looks for itself after each uninstall.
KEPT = ["/data/user/0/%s", "/data/user_de/0/%s", "/data/misc/profiles/cur/0/%s", "/data/misc/profiles/ref/%s",
        "/sdcard/Android/data/%s", "/sdcard/Android/media/%s", "/sdcard/Android/obb/%s"]
FOLDER = re.compile(r"^/data/local/tmp/plain-sp3\.[A-Za-z0-9]+$")
AWAKE = "stay_on_while_plugged_in"
COOL, WARM = 35.0, 39.0         # degrees of the battery: to begin a part, and to stop
MODERATE = 2                    # Android's own word for "slows down to cool"
LEVEL, FREE_GB = 40, 4
LOOK = float(os.environ.get("PHONE_LOOK_S", "10"))                 # seconds between two looks at the phone; the test shortens both
COOLING = float(os.environ.get("PHONE_COOLING_S", "900"))
SPIKE = {"checks": ["eye", "pages", "ground"], "trial": ["trial"], "order": ["--rounds", "1", "ways"], "waits": ["twos", "waits"], "more": ["private", "extras", "download", "controls"]}
PARTS = ["checks", "trial", "order", "waits", "database", "cover", "more", "database-more"]


class Stop(Exception):
    pass


class Phone:
    def __init__(self, serial):
        self.serial = serial

    def adb(self, *words, check=True):
        done = subprocess.run([ADB, "-s", self.serial, *words], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=120, stdin=subprocess.DEVNULL)
        if check and done.returncode:
            # Not the command: the serial is in it.
            raise Stop("adb %s: %s" % (" ".join(words[:3]), self.clean(done.stderr.strip() or "failed")))
        return done.stdout.replace("\r", "")

    def shell(self, words, check=True):
        return self.adb("shell", words, check=check)

    def clean(self, text):
        return text.replace(self.serial, "<phone>")

    def state(self):
        battery = self.shell("dumpsys battery")
        number = lambda name: int(re.search(r"^\s*%s: (-?\d+)" % name, battery, re.M).group(1))
        thermal = re.search(r"Thermal Status: (\d+)", self.shell("dumpsys thermalservice"))
        locked = re.findall(r"KeyguardShowing=(true|false)", self.shell("dumpsys activity activities"))
        return dict(
            level=number("level"), degrees=number("temperature") / 10, plugged=re.search(r"powered: true", battery) is not None,
            thermal=int(thermal.group(1)) if thermal else None, locked=("true" in locked) if locked else None,
            awake="mWakefulness=Awake" in self.shell("dumpsys power"),
        )

    def folders(self):
        return {name for name in self.shell("ls -d /data/local/tmp/plain-sp3.* 2>/dev/null", check=False).split() if FOLDER.match(name)}

    def installed(self):
        there = self.shell("pm list packages com.plainbrowser.spike").replace("package:", "").split()
        return [name for name in PACKAGES if name in there]

    def others(self):
        """The packages that are not ours. Their names are the owner's: they stay in this process, and only numbers are said."""
        return set(self.shell("pm list packages").replace("package:", "").split()) - set(PACKAGES)

    def temporary(self):
        return set(self.shell("ls -A " + TEMPORARY).split("\n")) - {""}

    def kept(self):
        """The folders of our packages: those that are there, and how many Android does not let the shell see."""
        said = self.shell("ls -d %s 2>&1" % " ".join(place % name for name in PACKAGES for place in KEPT), check=False).splitlines()
        return [line for line in said if line.startswith("/")], sum("ermission denied" in line for line in said)

    def free_mb(self):
        return int(self.shell("df -k /data").splitlines()[-1].split()[3]) // 1024

    def ports(self):
        return set(re.findall(r"tcp:(\d+) tcp:\d+", self.adb("reverse", "--list")))


def not_ready(state, api, free_gb):
    """Why this phone cannot be used now. A thing that cannot be read is a reason too."""
    found = []
    if api < 35:
        found.append("it has API %d, and the apps need 35" % api)
    if not state["awake"]:
        found.append("its screen is off")
    if state["locked"] is not False:
        found.append("it is locked" if state["locked"] else "it does not say whether it is locked")
    if not state["plugged"]:
        found.append("it is not charging")
    if state["level"] < LEVEL:
        found.append("its battery is at %d %%, and %d are needed" % (state["level"], LEVEL))
    if state["degrees"] > COOL:
        found.append("its battery has %.1f degrees, and at most %.0f are allowed" % (state["degrees"], COOL))
    if state["thermal"] != 0:
        found.append("its thermal status is %s, not 0" % state["thermal"])
    if free_gb < FREE_GB:
        found.append("it has %.1f GB free, and %d are needed" % (free_gb, FREE_GB))
    return found


def must_stop(state):
    if state["degrees"] >= WARM or (state["thermal"] or 0) >= MODERATE:
        return "the phone is warm: %.1f degrees, thermal status %s" % (state["degrees"], state["thermal"])
    if state["level"] < LEVEL // 2:
        return "the battery is down to %d %%" % state["level"]
    if state["locked"] or not state["awake"]:
        return "the phone was locked or its screen went off"
    return None


class Session:
    def __init__(self, phone, options):
        self.phone, self.options, self.out = phone, options, Path(options.out)
        self.note = HERE / "build/phone-before.json"        # what to put back; it holds no serial
        self.child, self.reason, self.before, self.others = None, None, None, None

    def say(self, text):
        print("phone: " + self.phone.clean(text), flush=True)

    def check(self):
        api = int(self.phone.shell("getprop ro.build.version.sdk"))
        free = self.phone.free_mb() / 1024
        state = self.phone.state()
        self.say("API %d, %d %%, %.1f degrees, thermal status %s, %.1f GB free" % (api, state["level"], state["degrees"], state["thermal"], free))
        reasons = not_ready(state, api, free)
        if reasons:
            raise Stop("not started: " + "; ".join(reasons))

    def prepare(self):
        if self.note.exists():
            raise Stop("a session was cut off before. Run this with --clean first")
        # A test package that was there before is ours and old, and would be there after.
        self.before = dict(awake=self.phone.shell("settings get global " + AWAKE).strip(), ports=sorted(self.phone.ports()), folders=sorted(self.phone.folders()),
                           temporary=sorted(self.phone.temporary()), free_mb=self.phone.free_mb())
        self.others = self.phone.others()
        self.space("before")
        self.note.parent.mkdir(parents=True, exist_ok=True)
        self.note.write_text(json.dumps(self.before))
        self.phone.shell("settings put global %s 7" % AWAKE)

    def space(self, when):
        """What of ours is on the phone. Of other files in the shared folder only the number is said: they are the owner's."""
        there, hidden = self.phone.kept()
        now = self.phone.temporary()
        new = sorted(now - set(self.before["temporary"]))
        self.say("space %s: %d MB free (%+d); our packages: %s; their folders: %s (%d not to be seen); new in %s: %s, others there: %d" % (
            when, self.phone.free_mb(), self.phone.free_mb() - self.before["free_mb"], " ".join(self.phone.installed()) or "none", " ".join(there) or "none", hidden,
            TEMPORARY, " ".join(new) or "none", len(now) - len(new)))
        return there + [TEMPORARY + "/" + name for name in new]

    def words(self, part):
        if "PHONE_PART" in os.environ:          # the test's stand-in for every part
            return [os.environ["PHONE_PART"], part]
        run = [sys.executable, "-B", str(HERE / "driver/run.py"), "--build", "measure", "--pages", self.options.pages, "--out", str(self.out / part)]
        if part in SPIKE:
            return run + SPIKE[part]
        if part == "cover":
            return run + ["--rounds", str(self.options.rounds), part]
        return [str(HERE / "driver/database.sh"), self.options.database] + (["search", "rows"] if part == "database" else ["cache", "hooks"])

    def watch(self, child):
        """Looks at the phone while a part runs, and ends the part when it must stop. One look that fails is a cable; three are the end."""
        failed = 0
        while child.poll() is None:
            try:
                reason, failed = must_stop(self.phone.state()), 0
            except Exception as error:
                failed += 1
                reason = "the phone does not answer: %s" % type(error).__name__ if failed == 3 else None
            if reason and child.poll() is None:
                self.reason = reason
                self.end(child)
                return
            try:
                child.wait(LOOK)
            except subprocess.TimeoutExpired:
                pass

    @staticmethod
    def end(child):
        """The part and all it started: they are one process group of their own. First asked, so that it can clean up itself."""
        for number, seconds in ((signal.SIGTERM, 45), (signal.SIGKILL, 5)):
            try:
                os.killpg(child.pid, number)
            except (ProcessLookupError, PermissionError):
                return
            try:
                child.wait(seconds)
            except subprocess.TimeoutExpired:
                continue

    def cool(self):
        end = time.time() + COOLING
        while True:
            state = self.phone.state()
            if must_stop(dict(state, degrees=0, thermal=0)):
                raise Stop(must_stop(dict(state, degrees=0, thermal=0)))
            if state["degrees"] <= COOL and state["thermal"] == 0:
                return
            if time.time() > end:
                raise Stop("the phone did not cool down: %.1f degrees" % state["degrees"])
            self.say("cooling down from %.1f degrees" % state["degrees"])
            time.sleep(min(LOOK * 3, 30))

    def part(self, name):
        self.cool()
        folder = self.out / name
        folder.mkdir(parents=True, exist_ok=True)
        begin = time.time()
        self.say("%s begins" % name)
        environment = dict(os.environ, ANDROID_SERIAL=self.phone.serial)
        child = self.child = subprocess.Popen(self.words(name), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL, text=True,
                                              errors="replace", env=environment, start_new_session=True)
        watcher = threading.Thread(target=self.watch, args=(child,), daemon=True)
        watcher.start()
        with open(folder / "output.txt", "w") as log:
            for line in child.stdout:
                line = self.phone.clean(line)
                log.write(line)
                log.flush()
                print(line, end="", flush=True)
        code = child.wait()
        watcher.join(60)
        self.child = None
        state = self.phone.state() if not self.reason else None
        if not self.reason:
            self.space("after " + name)
        self.say("%s took %.0f s, exit %d%s" % (name, time.time() - begin, code, ", %.1f degrees" % state["degrees"] if state else ""))
        if self.reason:
            raise Stop(self.reason)
        if code == tied.GIVE_UP:
            raise Stop("%s said why the parts after it would fail too" % name)
        if name == "trial" and code:
            raise Stop("the trial failed, so nothing is measured")
        return code

    def leave(self):
        """Puts the phone back. Every step is tried, whatever became of the others; then it is looked at. Gives what is still there."""
        for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP, signal.SIGALRM):
            signal.signal(number, signal.SIG_IGN)
        if self.child:
            self.end(self.child)
        before, phone = self.before, self.phone

        def gone():
            for name in OURS:
                for pid in phone.shell("pgrep -f " + name, check=False).split():
                    phone.shell("kill " + str(int(pid)), check=False)

        def packages():
            for name in phone.installed():
                phone.adb("uninstall", name)

        def files():
            phone.shell("rm -f " + EYE)
            for name in phone.folders() - set(before["folders"]):
                phone.shell("rm -rf " + name)

        def ports():
            for port in phone.ports() - set(before["ports"]):
                phone.adb("reverse", "--remove", "tcp:" + port)

        def awake():
            phone.shell("settings delete global " + AWAKE if before["awake"] in ("null", "") else "settings put global %s %s" % (AWAKE, before["awake"]))

        left = []
        for step in (awake, gone, packages, files, ports):
            for attempt in (1, 2):
                try:
                    step()
                    break
                except Exception as error:
                    if attempt == 2:
                        left.append("%s: %s" % (step.__name__, phone.clean(str(error)) if isinstance(error, Stop) else type(error).__name__))
                    else:
                        time.sleep(1)
        try:
            left += phone.installed() + sorted(phone.folders() - set(before["folders"])) + ["port " + p for p in phone.ports() - set(before["ports"])]
            now = phone.shell("settings get global " + AWAKE).strip()
            if now != before["awake"] and {now, before["awake"]} != {"null", ""}:
                left.append("%s is %s, not %s" % (AWAKE, now, before["awake"]))
            left += self.space("after the clean-up")
            if self.others is None:
                self.say("the other packages were not compared: the session that counted them was cut off")
            else:
                others = phone.others()
                self.say("other packages: %d before, %d now; %d are new, %d are gone" % (len(self.others), len(others), len(others - self.others), len(self.others - others)))
            time.sleep(min(LOOK * 3, 30))       # Android gives an app's space back when it finds the time
            self.space("%.0f s later" % min(LOOK * 3, 30))
        except Exception as error:
            left.append("the phone could not be looked at: %s" % type(error).__name__)
        if left:
            self.say("STILL ON THE PHONE: %s. Run this again with --clean" % "; ".join(left))
        else:
            self.note.unlink(missing_ok=True)
            self.say("left as it was: our packages, files and ports are gone, the setting is back")
        return left


def find(word):
    if word != "usb":
        return word
    done = subprocess.run([ADB, "-d", "get-serialno"], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=30)
    if done.returncode or not done.stdout.strip():
        sys.exit("phone: there is not exactly one phone on a cable that answers")
    return done.stdout.strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("serial")
    parser.add_argument("--pages", default=str(HERE / "../../build/test-pages"))
    parser.add_argument("--out", default=str(HERE / "build/phone" / time.strftime("%Y%m%d-%H%M%S")), help="a new folder for each session without it")
    parser.add_argument("--rounds", type=int, default=2)
    parser.add_argument("--database")
    parser.add_argument("--clean", action="store_true", help="only puts back what a session left that was killed")
    parser.add_argument("part", nargs="*")
    options = parser.parse_intermixed_args()
    parts = options.part or [p for p in PARTS[:-1] if p != "database" or options.database]
    if set(parts) - set(PARTS):
        parser.error("no such part: " + " ".join(sorted(set(parts) - set(PARTS))))
    if any(p.startswith("database") for p in parts) and not options.database:
        parser.error("database needs --database <folder>")
    if options.database and not (Path(options.database) / "bench.jar.zip").exists():
        parser.error("no bench.jar.zip in %s: build it first" % options.database)

    def told(number, _):
        raise Stop("stopped by signal %d" % number)

    tied.tie()
    session, bad, begun = Session(Phone(find(options.serial)), options), 0, False
    for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP, signal.SIGALRM):
        signal.signal(number, told)
    try:
        if options.clean:
            if not session.note.exists():
                raise Stop("no session was cut off")
            session.before, begun = json.loads(session.note.read_text()), True
            return 0
        session.check()
        session.prepare()
        begun = True
        for part in parts:
            bad += session.part(part) != 0
        session.say("%d of %d parts ended with a fault" % (bad, len(parts)) if bad else "all parts passed")
        return 1 if bad else 0
    except Stop as stop:
        session.say("STOPPED: %s" % stop)
        return 2
    except subprocess.TimeoutExpired:
        session.say("STOPPED: adb did not answer")
        return 2
    finally:
        if (begun or session.before) and session.leave():
            sys.exit(3)


if __name__ == "__main__":
    sys.exit(main())
