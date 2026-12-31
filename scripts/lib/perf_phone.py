"""The device a measurement runs on, and what a measurement leaves on it (docs/testing.md, "Speed").

Macrobenchmark 1.5.0 does more than install two apps. Read in its source, 2026-12-28:
  - each measurement asks Android to stop a running background compile job (`pm bg-dexopt-job --cancel`). That stops one run; the job stays planned
    and Android takes the run up again by itself. Only its SideEffectRunListener takes the job off the plan (`--disable`), and nothing puts it back when
    such a run is killed. That listener also switches 40 apps off. We never pass it, and look at the job all the same.
  - each cold start sets perf.drop_caches to 3; Android's init drops the caches and sets it back to 0.
  - it leaves its tools in /data/local/tmp, and a killed run leaves its recording and its trace reader running.
So [Phone] looks before, and [Phone.leave] puts back what differs, takes away what is ours, and says what it did. It runs however the run ends. Ours is
what has the tool's own names or is the very build that was installed; "it was not there before" is not enough, for others use the phone too. A recording
or a reader of the tool's that is there before a run stops it: it would be measured alongside, and nobody could tell it from the run's own. A note
on the Mac, written before the first install, lets the next run tidy up after one that could not (a cable that was pulled)."""
import contextlib
import fcntl
import hashlib
import json
import os
import re
import signal
import subprocess
import time
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
# android.server.art.BackgroundDexoptJob.JOB_ID. `cmd package` changes the job's plan and cannot show it; the job scheduler can.
JOB = "27873780"
TMP = "/data/local/tmp"
# What Macrobenchmark writes there, by its source and as seen on a phone. Anything else that is new is named and left alone.
OF_THE_TOOL = re.compile(r"(shellWrapper(_root)?\.sh|trace_processor_shell|temporaryScript_\d+\.sh(_stdin|_stderr)?)\Z")
TRACE = "/data/misc/perfetto-traces/trace_output.pb"
HELPERS = ("perfetto", "tracebox", "trace_processor_shell")
KILL_SECONDS = 10
# In a second, for the start of a process in /proc.
TICKS = 100
AWAKE_SECONDS = 20
APP, TESTS = "com.plainbrowser.app.dev", "com.plainbrowser.benchmark"


class Refused(Exception):
    """Nothing was touched, or nothing more will be: the device cannot be used."""


class Failed(Exception):
    """A test did not pass, or its result cannot be read."""


def package_of(apk, home):
    return subprocess.run([home / "build-tools/36.0.0/aapt2", "dump", "packagename", apk], capture_output=True, text=True, check=True).stdout.strip()


class Arm:
    """A folder with the app and the tests that measure it."""

    def __init__(self, folder, home):
        self.folder = Path(folder)
        self.files = [self.folder / "app.apk", self.folder / "benchmark.apk"]
        for file in self.files:
            if not file.is_file():
                raise Refused(f"no {file}")
        self.ids = [package_of(file, home) for file in self.files]
        if self.ids != [APP, TESTS]:
            raise Refused(f"{self.folder} holds {' and '.join(self.ids)}, not {APP} and {TESTS}")


def write(file, text):
    """In one step: whoever is stopped leaves the old file or the new one."""
    new = file.with_suffix(".new")
    new.write_text(text)
    new.replace(file)


def name_of(words):
    return words.split()[0].rpartition("/")[2]


def adb_file():
    """The one place that says which adb. PLAIN_ADB is the tests' stand-in. Nothing of the speed runs starts or ends adb's server: others use it too."""
    return os.environ.get("PLAIN_ADB") or f"{os.environ['ANDROID_HOME']}/platform-tools/adb"


def ours_of(logcat, ids):
    """The lines of a logcat that are about a run: those of our apps' processes, of the measuring tools, and what the system says of our apps."""
    pids = set(re.findall(rf"Start proc (\d+):(?:{'|'.join(map(re.escape, ids))})[/:]", logcat))
    def is_ours(line):
        cells = line.split(None, 6)
        return len(cells) == 7 and (cells[2] in pids or re.match(r"(?i)(perfetto|traced|benchmark|macrobenchmark|testrunner)", cells[5]) or any(i in line for i in ids))
    return "".join(line + "\n" for line in logcat.replace("\r", "").splitlines() if is_ours(line))


@contextlib.contextmanager
def unstopped():
    """A stop that comes while the phone is put back waits until that is done."""
    came = []
    was = {number: signal.signal(number, lambda n, _: came.append(n)) for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP)}
    try:
        yield
    finally:
        for number, handler in was.items():
            signal.signal(number, handler)
        if came:
            os.kill(os.getpid(), came[0])


def is_the_tools(words):
    """Whether a recording or a trace reader is Macrobenchmark's: the reader that it unpacks, or a recording by its very command."""
    return words.split()[0] == f"{TMP}/trace_processor_shell" or re.fullmatch(rf"\S*perfetto --background(-wait)? -c - -o {re.escape(TRACE)}( --txt)?", words) is not None


def named(helpers):
    return ", ".join(f"{name_of(words)} (pid {pid})" for pid, (words, _) in sorted(helpers.items()))


class Phone:
    def __init__(self, arms, say=print, kept=None, traces=False):
        """[kept]: the folder for what each run said and left (`instrument`, `logcat`, `files`), also when it is cut off. [traces]: its traces too, 2 MB for each measured start."""
        self.home = Path(os.environ["ANDROID_HOME"])
        self.serial = os.environ["ANDROID_SERIAL"]
        self.is_emulator = self.serial.startswith("emulator-")
        self.say = say
        self.arms = [Arm(folder, self.home) for folder in arms]
        self.ids = [APP, TESTS]
        self.apks = {name: [hashlib.sha256(arm.files[i].read_bytes()).hexdigest() for arm in self.arms] for i, name in enumerate(self.ids)}
        self.before = None
        self.note = Path(os.environ.get("PLAIN_PERF_NOTES") or HERE.parents[1] / "build/perf-run") / f"{self.device()}.json"
        self.traces, self.stopped = traces, False
        self.kept, self.running = Path(kept) if kept else None, None

    # ------------------------------------------------------------------ talking to it

    def adb(self, *words, limit=60, into=None):
        """[into]: an open file that gets the words as they come, so that they are there when the time is over."""
        return subprocess.run([adb_file(), "-s", self.serial, *words], stdin=subprocess.DEVNULL, stdout=into or subprocess.PIPE, stderr=subprocess.PIPE,
                              text=True, errors="replace", timeout=limit)

    def shell(self, command, limit=60, may_fail=False):
        """What the device says. A command that failed has said nothing, which is not the same as "there is none"."""
        done = self.adb("shell", command, limit=limit)
        if done.returncode and not may_fail:
            raise Refused(f"the device did not answer `{command[:70]}`")
        return done.stdout.replace("\r", "").strip()

    def prop(self, name):
        return self.shell(f"getprop {name}")

    def known(self, name):
        """A property that every Android has: without it nobody knows what was measured."""
        found = self.prop(name)
        if not found:
            raise Refused(f"the device does not say its {name}")
        return found

    def device(self):
        """Which device this is. Its name is not written down."""
        return hashlib.sha256(self.serial.encode()).hexdigest()[:12]

    def about(self):
        """Which device this is and what it runs, for what is kept of a run."""
        return {"device": self.device(), "system": self.known("ro.build.fingerprint")}

    def packages(self):
        """The list must have come, and Android itself is always in it: no answer does not mean "not there"."""
        found = {line.removeprefix("package:") for line in self.shell("pm list packages").splitlines()}
        if "android" not in found:
            raise Refused("the device does not say what is installed")
        return found

    # ------------------------------------------------------------------ before and after

    def job(self):
        """planned, absent, or what the device said instead."""
        said = self.shell(f"cmd jobscheduler get-job-state android {JOB}", may_fail=True)
        if said.startswith("unknown("):
            return "absent"
        return "planned" if re.match(r"(waiting|pending|active|ready|user-stopped|backing-up)", said) else f"not readable: {said.splitlines()[0] if said else 'no answer'}"

    def helpers(self):
        """The shell's own recordings and trace readers: {pid: [command, tick of its start]}. The command begins with the file that runs: `ps` shows
        the reader by its bare name, and its file is deleted while it still runs."""
        rows = [line.split(None, 2) for line in self.shell("ps -A -w -o PID,USER,ARGS").splitlines()]
        if not rows or rows[0][:1] != ["PID"]:
            raise Refused("the device does not say what runs")
        found = {r[0]: r[2].split(None, 1)[1:] for r in rows if len(r) == 3 and r[1] == "shell" and name_of(r[2]) in HELPERS}
        if not found:
            return {}
        # Field 22 of stat; the name before it, in brackets, may hold spaces.
        rest = self.shell(f"for p in {' '.join(found)}; do echo \"$p $(sed 's/.*) //' /proc/$p/stat | cut -d' ' -f20) $(readlink /proc/$p/exe)\"; done")
        # Without these two it has ended since.
        cells = [line.split()[:3] for line in rest.splitlines()]
        return {c[0]: [" ".join([c[2], *found[c[0]]]), int(c[1])] for c in cells if len(c) == 3}

    def of_this_run(self, helpers):
        """What the tool started since this run began."""
        return {pid: [words, start] for pid, (words, start) in helpers.items() if is_the_tools(words) and start >= self.before["tick"]}

    def look(self):
        return {"job": self.job(), "tick": int(float(self.shell("cat /proc/uptime").split()[0]) * TICKS), "drop": self.prop("perf.drop_caches"), "helpers": self.helpers(), "tmp": sorted(self.shell(f"ls -A {TMP}").splitlines()),
                "trace": self.shell(f"[ -e {TRACE} ] && echo there || echo absent") != "absent"}

    @staticmethod
    def awake():
        """-f: a person's own zsh files could name another Android SDK."""
        words = 'adb=$2; on() { "$adb" -s $ANDROID_SERIAL shell "$@" </dev/null }; source $1; phone_awake'
        try:
            return subprocess.run(["zsh", "-fc", words, "zsh", HERE / "phone-state.zsh", adb_file()], capture_output=True, text=True, timeout=AWAKE_SECONDS)
        except subprocess.TimeoutExpired:
            raise Refused(f"it does not say in {AWAKE_SECONDS} s whether it is awake") from None

    def alone(self):
        """One run at a time on a device: a second one would tidy up after the first while that still measures. The lock ends with its process."""
        self.note.parent.mkdir(parents=True, exist_ok=True)
        self.lock = self.note.with_suffix(".lock").open("w")
        try:
            fcntl.flock(self.lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise Refused("another run measures on this device") from None

    def enter(self):
        self.alone()
        self.tidy_up()
        there = self.packages() & set(self.ids)
        if there:
            raise Refused(f"this device has {', '.join(sorted(there))}: its data is somebody's")
        awake = self.awake()
        if awake.returncode:
            raise Refused(awake.stderr.strip() or "it is not awake and unlocked")
        before = self.look()
        if before["job"] not in ("planned", "absent"):
            raise Refused(f"the background compile job is {before['job']}")
        running = {pid: entry for pid, entry in before["helpers"].items() if is_the_tools(entry[0])}
        if running:
            raise Refused(f"a Macrobenchmark runs or was cut off here, and this run would be measured beside it: {named(running)}")
        write(self.note, json.dumps({"before": before, "apks": self.apks}))
        self.before = before
        self.say(f"before: compile job {before['job']}, perf.drop_caches \"{before['drop']}\"")

    def tidy_up(self):
        """Puts the device back after a run that could not, by the note it left."""
        if not self.note.is_file():
            return
        self.say("a run was cut off here: tidying up after it")
        old, mine = json.loads(self.note.read_text()), self.apks
        self.before, self.apks = old["before"], old["apks"]
        if not self.leave():
            raise Refused("what that run left could not all be taken away")
        self.apks = mine

    def leave(self):
        """Puts the device back and says so. False when something could not be: then the note stays for the next run."""
        if self.before is None:
            return True
        with unstopped():
            try:
                self.keep()
                wrong = self.end_ours() + self.put_back()
            except (Refused, subprocess.SubprocessError) as fault:
                wrong = [f"the rest, for {fault}. Connected again, the next run of this script tidies up first"]
            for what in wrong:
                self.say(f"NOT PUT BACK: {what}")
            if not wrong:
                self.note.unlink(missing_ok=True)
        self.before = None
        return not wrong

    def end_ours(self):
        """Ends our tests, the app and the recordings, and takes the apps away. What is still there, in words."""
        there = self.packages() & set(self.ids)
        others = {name for name in there if self.build_of(name) not in self.apks[name]}
        wrong = [f"{name} is another build than the one of the run, so it stays" for name in sorted(others)]
        # The tests run on when adb is gone: they end first, or they would go on changing things behind this.
        for name in (TESTS, APP):
            if name in there - others:
                self.shell(f"am force-stop {name}")
        for name in sorted(there - others):
            self.adb("uninstall", name)
        if self.packages() & there - others:
            wrong.append("our apps are still installed")
        ended = {}

        def all_ended():
            """The tool's shell script goes on for a moment without the tests, and may start one more."""
            left = self.of_this_run(self.helpers())
            new = {pid: entry for pid, entry in left.items() if pid not in ended}
            if new:
                self.shell(f"kill {' '.join(new)}", may_fail=True)
                ended.update(new)
            return not left
        # A recording that is told to stop first waits for its sources, 2.5 s each time, and writes its file.
        self._until(all_ended, KILL_SECONDS)
        if ended:
            self.say(f"after: ended {', '.join(sorted(name_of(words) for words, _ in ended.values()))}, which the run left behind")
            still = self.of_this_run(self.helpers())
            if still:
                wrong.append(f"still running: {named(still)}")
        return wrong

    def build_of(self, name):
        """The sum of the installed file: whose app this is, for somebody may have put one of the same name there."""
        path = self.shell(f"pm path {name}").splitlines()[0].removeprefix("package:")
        return self.shell(f"sha256sum {path}").split()[0]

    def put_back(self):
        """What the tool changed is as before, and its files are gone. What is not, in words."""
        before, wrong = self.before, []
        if before["drop"] in ("", "0"):
            # init sets it back by itself, a moment later.
            self._until(lambda: self.prop("perf.drop_caches") in ("", "0"))
        now = self.look()
        if now["drop"] != before["drop"] and not (before["drop"] == "" and now["drop"] == "0"):
            wanted = before["drop"] or "0"
            self.shell(f"setprop perf.drop_caches {wanted}")
            self.say(f"after: perf.drop_caches was \"{now['drop']}\", put back to \"{wanted}\"")
            if self.prop("perf.drop_caches") != wanted:
                wrong.append("perf.drop_caches")
        if before["job"] == "planned" and now["job"] != "planned":
            self.shell("cmd package bg-dexopt-job --enable", may_fail=True)
            self.say(f"after: the compile job was {now['job']}, planned again")
            if self.job() != "planned":
                wrong.append("the background compile job")
        elif before["job"] != now["job"]:
            wrong.append(f"the compile job was {before['job']} and is {now['job']}")
        ours = [f"{TMP}/{name}" for name in now["tmp"] if name not in before["tmp"] and OF_THE_TOOL.match(name)] + ([TRACE] if now["trace"] and not before["trace"] else [])
        if ours:
            self.shell("rm -f " + " ".join(ours), may_fail=True)
        after = self.look()
        wrong += [name for name in ours if name.removeprefix(f"{TMP}/") in after["tmp"] or name == TRACE and after["trace"]]
        late = self.of_this_run(after["helpers"])
        if late:
            wrong.append(f"still running: {named(late)}")
        strange = {pid: entry for pid, entry in after["helpers"].items() if before["helpers"].get(pid) != entry and pid not in late}
        if strange:
            self.say(f"not ours, left alone: {named(strange)}")
        strange = [name for name in after["tmp"] if name not in before["tmp"] and not OF_THE_TOOL.match(name)]
        if strange:
            self.say(f"not ours, left alone: {', '.join(strange)} in {TMP}")
        if ours:
            self.say(f"after: took away {len(ours)} files of the tool")
        self.say(f"after: compile job {after['job']}, perf.drop_caches \"{after['drop']}\"")
        return wrong

    def keep(self):
        """Brings back what the run that is going on, or has ended badly, said and made. Nothing here may stop the phone from being put back."""
        if self.running is None:
            return
        (name, arm, since), self.running = self.running, None
        try:
            tests = arm.ids[1]
            said = self.adb("logcat", "-d", "-v", "threadtime", "-T", f"{since}.000", limit=60).stdout
            (self.kept / f"{name}-logcat.txt").write_text(ours_of(said, self.ids))
            files = [f"{TMP}: " + " ".join(sorted(set(self.shell(f"ls -A {TMP}").splitlines()) - set(self.before["tmp"]))),
                     self.shell(f"ls -l {TRACE} 2>/dev/null", may_fail=True), self.shell(f"ls -lR /sdcard/Android/media/{tests} 2>/dev/null", may_fail=True)]
            (self.kept / f"{name}-files.txt").write_text("\n".join(files) + "\n")
            if self.traces:
                self.adb("pull", f"/sdcard/Android/media/{tests}", str(self.kept / f"{name}-traces"), limit=60)
            self.say(f"kept: {self.kept.name}/{name}-*")
        except (Refused, subprocess.SubprocessError, OSError) as fault:
            self.say(f"what the run said could not be kept: {fault}")

    def _until(self, done, seconds=1.5):
        end = time.monotonic() + seconds
        while not done() and time.monotonic() < end:
            time.sleep(0.2)

    # ------------------------------------------------------------------ measuring

    def measure(self, arm, tests, limit, told=()):
        """Installs one arm, runs the tests (Class#method) and gives their result file. [told]: arguments for the tests. However it ends, the tests are over
        and the apps gone before anything else is measured; when they are not, nothing more is."""
        try:
            return self._measure(arm, tests, limit, told)
        except SystemExit:
            self.stopped = True  # [leave] does it all
            raise
        finally:
            if not self.stopped:
                with unstopped():
                    self.keep()
                    try:
                        wrong = self.end_ours()
                    except subprocess.SubprocessError as fault:
                        wrong = [str(fault)]
                if wrong:
                    raise Refused(f"the test could not be ended: {'; '.join(wrong)}")

    def _measure(self, arm, tests, limit, told):
        from perf_rules import PACKAGE
        for file, name in zip(arm.files, arm.ids):
            # Android goes on with an install whose adb is gone, and the app would come after everything was put back.
            with unstopped():
                done = self.adb("install", "-t", str(file), limit=120)
            if done.returncode:
                raise Failed(f"{file.name} was not installed: {(done.stdout + done.stderr).strip()[-200:]}")
        chosen = ",".join(f"{PACKAGE}.{test}" for test in tests)
        # Ours is the only recording it may end. An emulator is no phone, and that is the one fault that may be passed over.
        words = ["-e", "androidx.benchmark.killExistingPerfettoRecordings", "false"]
        for name, value in dict(told).items():
            words += ["-e", name, str(value)]
        if self.is_emulator:
            words += ["-e", "androidx.benchmark.suppressErrors", "EMULATOR"]
        name = f"{datetime.now():%H%M%S}-{tests[0].split('#')[1]}"
        self.kept.mkdir(parents=True, exist_ok=True)
        self.running, words = (name, arm, self.shell("date +%s")), " ".join(words)
        log = self.kept / f"{name}-instrument.txt"
        try:
            with log.open("w") as file:
                self.adb("shell", f"am instrument -w -r {words} -e class '{chosen}' {arm.ids[1]}/androidx.test.runner.AndroidJUnitRunner", limit=limit, into=file)
        except subprocess.TimeoutExpired:
            raise Failed(f"the tests did not end in {limit} s") from None
        said = log.read_text(errors="replace").replace("\r", "")
        if not re.search(rf"^OK \({len(tests)} tests?\)", said, re.M):
            raise Failed("\n".join(line for line in said.splitlines() if not re.match(r"\s*at |\s*$", line))[-1500:] or "the tests said nothing")
        try:
            result = json.loads(self.shell(f"cat /sdcard/Android/media/{arm.ids[1]}/{arm.ids[1]}-benchmarkData.json", may_fail=True))
        except ValueError:
            raise Failed("there is no result file") from None
        return result

    def web_view(self):
        """The version of the web view in use: another one makes other numbers."""
        found = re.search(r"Current WebView package.*, ([^,)]+)\)", self.shell("dumpsys webviewupdate"))
        return found[1] if found else "unknown"
