"""Runs the engine spike on the device that ANDROID_SERIAL names, and judges every run.

  run.py [--build debug|measure] [--pages <folder>] [--out <folder>] [--rounds <n>] <part>...

  eye        how exact the eye is: patches put up at known times, and a page held back by a known time
  reference  a picture of every page with areas of its own, and what the eye finds in them: for whoever writes or checks the areas
  pages      the ten pages of reference-pages.tsv, in regular and in private tabs
  extras     the named additions of that file, in regular tabs
  own        the spike's own page, for a device without the exported pages
  ground     what a tab shows until the page's content comes, regular and private: every frame
  download   the files of that file: requests counted, bytes compared
  private    a private session with every store in use, its end, the disk after it and after the next start
  cover      cold starts with the cover that hides its first frames, and without; what the cover costs
  waits      pages that differ only in the server's wait, 0 to 800 ms, each after each
  twos       a page of 400 ms after one page of 800, and after two
  trial      one page in each of the ways below, one cold and one warm start: whether they work here at all, no result
  ways       the ten reference pages after a quick page and after a slow one, in the same tab and in a new one, from the same site and from another
  controls   each check once with a fault made on purpose; it must be seen

What is measured is `content`: the first frame on the screen that holds the page's own content (the areas in
reference-pages.tsv) and the mark of the server's answer to this very request, seen from outside the app. The engine's own calls are
printed under their own names. The times of `cover` are ABBA within one page, calibrated before and after, and a run with a missing frame at its content is done again, never counted as later.
Build first: ./gradlew -p spikes/engine :eye:assembleDebug :app:assembleDebug :server:installDist (or :app:assembleMeasure).
"""
import argparse
import base64
import json
import os
import queue
import re
import signal
import subprocess
import sys
import threading
import time
import urllib.request
import uuid
from pathlib import Path
from statistics import median

import judge
import tied

HERE = Path(__file__).resolve().parent.parent
OWN = HERE / "pages"
ADB = os.path.join(os.environ.get("ANDROID_HOME", ""), "platform-tools", "adb")
GREEN = (0x1F, 0x6F, 0x43)          # the spike's own pages
EYE = "/data/local/tmp/plain-eye.apk"
MIRROR = 360                        # pixels across: enough for the ink of a line of text
TRIES = 5                           # for one place of a series
PATCHES = ["RGBC", "MYRG", "BCMY", "GRYB", "CMBR", "YBGM", "RCYG", "MGCB", "BYRM", "GCRY"]


def pages_in(folder):
    """The index, and request -> title for every page."""
    index = json.loads((folder / "index.json").read_text())
    titles = {}
    for route in index["routes"]:
        file = route["answers"][0].get("body", {}).get("file", "")
        if file.endswith(".html"):
            titles[route["request"]] = judge.title_of((folder / file).read_text())
    return index, titles


class Device:
    def __init__(self, serial, build):
        self.serial, self.build = serial, build

    def words(self):
        return [ADB, "-s", self.serial]

    def adb(self, *words, **options):
        return subprocess.run([*self.words(), *words], check=True, stdout=subprocess.PIPE, timeout=180, **options).stdout

    def app(self, engine):
        return "com.plainbrowser.spike.engine." + engine

    def install(self, engine):
        folder = HERE / "app/build/outputs/apk" / engine / self.build
        apk = next(iter(sorted(folder.glob("*.apk"))), None) or sys.exit("no app in %s: build it first" % folder)
        self.adb("install", "-r", str(apk))

    def uninstall(self, engine):
        if self.app(engine) in self.adb("shell", "pm", "list", "packages", self.app(engine)).decode().replace("package:", "").split():
            folder = os.path.dirname(self.adb("shell", "pm", "path", self.app(engine)).decode().split()[0].replace("package:", ""))
            self.adb("uninstall", self.app(engine))
            if self.adb("shell", "ls -d %s 2>/dev/null; true" % folder).strip():
                raise RuntimeError("the app's folder is still there after its uninstall: " + folder)

    def versions(self):
        """What the engine must say of itself, from another source: the system's own word."""
        system = self.adb("shell", "dumpsys", "webviewupdate").decode()
        there = re.search(r"Current WebView package \(name, version\): \(([^,]+), ([^)]+)\)", system)
        return {"webview": "%s %s" % there.groups() if there else None}


class Reader:
    """A process on the device, read line by line while it writes."""

    def __init__(self, words, take):
        self.process = subprocess.Popen(words, stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True)
        self.take = take
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        for line in self.process.stdout:
            self.take(line)

    def close(self):
        self.process.stdin.close()
        self.process.terminate()
        self.process.wait()


class RanOut(RuntimeError):
    """The app did not say the word that its run had to end with."""


def guarded(main):
    """A driver's main. A wait that ran out ends its part with a FAULT: what follows would be judged on half a run.
    However it is ended, it clears the device first: a shell that starts it in the background has SIGINT ignored, and SIGTERM would skip every `finally`."""
    for one in (signal.SIGINT, signal.SIGTERM):
        signal.signal(one, lambda number, _: sys.exit(128 + number))
    try:
        return main()
    except RanOut as fault:
        print("  FAULT %s: not judged, and the part ends here" % fault, flush=True)
        sys.exit(1)


class Log:
    """The device's log, read while it is written. It begins at now, and the device's own log is not cleared."""

    def __init__(self, device, run):
        self.run, self.lines, self.events = run, queue.Queue(), []
        now = device.adb("shell", "date", "+%s.000").decode().strip()
        self.reader = Reader([ADB, "-s", device.serial, "logcat", "-T", now, "-v", "raw", "-s", "PlainSpike:I", "AndroidRuntime:E"], self.lines.put)

    crashed = None      # Android's words of a crash of ours: "" when only the process is known yet

    def read(self):
        while not self.lines.empty():
            line = self.lines.get()
            if line.startswith("Process: com.plainbrowser.spike"):
                self.crashed = ""
            elif self.crashed == "":
                self.crashed = line.strip()
            self.events += judge.parse([line], self.run)

    def wait(self, kind, seconds):
        """Until the app says this word. Without it the run is no result, whatever else came: RanOut."""
        end = time.time() + seconds
        while time.time() < end:
            self.read()
            if any(e["kind"] == kind for e in self.events):
                return
            if self.crashed:
                raise RanOut("the app crashed: " + self.crashed)
            if judge.of(self.events, "end"):
                raise RanOut("the app came to its end without the word '%s'%s" % (kind, "".join("; no answer to " + json.dumps(e["step"]) for e in judge.of(self.events, "late"))))
            time.sleep(0.02)
        raise RanOut("the word '%s' did not come within %g s; the last word was '%s'" % (kind, seconds, self.events[-1]["kind"] if self.events else "none"))

    def watch(self, seconds):
        """What still comes, for so long: whether the system starts the app again by itself."""
        time.sleep(seconds)
        self.read()

    def close(self):
        self.reader.close()


class Eye:
    """Eye.kt on the device: every frame of the screen, from outside both apps."""

    def __init__(self, device):
        apk = next(iter((HERE / "eye/build/outputs/apk/debug").glob("*.apk")), None) or sys.exit("no eye: build :eye:assembleDebug first")
        device.adb("push", str(apk), EYE)
        self.device = device
        size = device.adb("shell", "wm", "size").decode().split()[-1].split("x")
        width = MIRROR
        height = int(size[1]) * width // int(size[0]) // 2 * 2
        self.lines, self.other, self.areas = [], [], []
        words = "CLASSPATH=%s app_process / com.plainbrowser.spike.eye.Eye %d %d 2>&1" % (EYE, width, height)
        self.reader = Reader([ADB, "-s", device.serial, "shell", words], self._take)
        end = time.time() + 20
        while not self.other and time.time() < end:
            time.sleep(0.1)
        if self.other[:1] != ["ready"]:
            text = "\n".join(self.other[:20])
            self.close()
            sys.exit("the eye does not see: " + text)

    def _take(self, line):
        (self.lines if line.startswith(("F ", "L ")) else self.other).append(line.strip())

    def look_at(self, areas, where):
        """areas: of judge.Area. where: the app's word on the place of its page; without it nothing is looked at."""
        self.areas = [a.text for a in areas] if where else []
        self.other.clear()
        self.reader.process.stdin.write(" ".join(a.words(where, MIRROR) for a in areas if where) + "\n")
        self.reader.process.stdin.flush()
        end = time.time() + 10
        while self.other[:1] != ["areas %d" % len(self.areas)]:
            if time.time() > end:
                raise RuntimeError("the eye did not take its areas: %s" % self.other[:5])
            time.sleep(0.01)

    def frames(self, since):
        time.sleep(0.2)     # what is on its way
        taken, self.lines[:] = list(self.lines), []
        return [f for f in map(judge.parse_frame, taken) if f["at"] >= since]

    def close(self):
        self.reader.close()
        self.device.adb("shell", "rm", EYE)


class Spike:
    def __init__(self, options):
        self.device = Device(os.environ.get("ANDROID_SERIAL") or sys.exit("set ANDROID_SERIAL"), options.build)
        self.engines, self.out, self.exported = ["webview"], Path(options.out), Path(options.pages)
        self.out.mkdir(parents=True, exist_ok=True)
        self.rows = judge.fixtures((HERE / "reference-pages.tsv").read_text())
        folders = [OWN] + ([self.exported] if (self.exported / "index.json").exists() else [])
        self.titles, self.known = {}, set()
        for folder in folders:
            index, titles = pages_in(folder)
            self.titles.update(titles)
            self.known |= {route["request"] for route in index["routes"]}
            if folder == OWN:
                waits = {r["request"]: r["answers"][0].get("delay_ms", 0) for r in index["routes"]}
                self.held = waits[judge.HELD[1]] - waits[judge.HELD[0]]
        self.number, self.reversed, self.eye, self.where, self.made = 0, set(), None, None, []
        server = HERE / "server/build/install/server/bin/server"
        self.server = tied.detached([server, *folders])
        self.control = "http://localhost:" + self.server.stdout.readline().split()[1]
        try:
            self.versions = self.device.versions()
            self.eye = Eye(self.device)
            for engine in self.engines:
                self.device.install(engine)
        except BaseException:
            self.close()
            raise

    def of_kind(self, *kinds):
        return [r.request for r in self.rows.values() if r.kind in kinds]

    def settle(self):
        """A device that has just started or taken an app is busy, and the first run would pay for it. Meanwhile a server is up
        that no browser knows: whoever asks it is a program of this computer, and would be in every record."""
        alone = self.ask("/begin")
        look = lambda: self.device.adb("shell", "cat", "/proc/stat").decode()
        end, seen, before = time.time() + 240, [], look()
        while seen[-3:] != [True] * 3:
            if time.time() > end:
                sys.exit("run: the device did not come to rest: %.0f %% of its cores are in use. Nothing was measured" % (100 * now))
            time.sleep(2)
            after = look()
            now, before = judge.busy(before, after), after
            seen.append(now <= judge.QUIET)
        print("the device rests: %.0f %% of its cores are in use, after %d s" % (100 * now, 2 * len(seen)))
        strangers = judge.strangers(self.ask("/end?%d" % alone["run"])["requests"])
        if strangers:
            print("run: a program on this computer asks the server's pages, and no browser runs yet: %s. Nothing was measured" % "; ".join(strangers))
            sys.exit(tied.GIVE_UP)
        for engine in self.engines:
            print("%s: %s" % (engine, self.versions[engine]))

    def clear_view(self, seconds=60, pause=1):
        """Before each run: nothing may lie over the apps. Whoever holds the phone gets a minute to put it away. One look that finds
        something is not enough: between two apps no window has the focus."""
        look = lambda: judge.covered(self.device.adb("shell", "dumpsys", "window", "displays").decode(errors="replace"))
        end, said = time.time() + seconds, False
        while (over := look()) is not None:
            if time.time() > end:
                print("run: %s still lies over the apps. Nothing more was measured" % over, flush=True)
                sys.exit(tied.GIVE_UP)
            time.sleep(pause)
            if not said and (over := look()) is not None:
                print("  %s lies over the apps: please put it away on the phone. Waiting up to %d s" % (over, seconds), flush=True)
                said = True
        if said:
            print("  the view is clear again", flush=True)

    def close(self):
        if self.eye:
            self.eye.close()
        for engine in self.engines:
            self.device.uninstall(engine)
        for port in list(self.reversed):
            self.unreverse(port)
        if not tied.let_end(self.server):
            print("run: the server did not end")

    def unreverse(self, port):
        self.device.adb("reverse", "--remove", "tcp:%d" % port)
        self.reversed.discard(port)

    def ask(self, path, lines=()):
        with urllib.request.urlopen(self.control + path, data="\n".join(lines).encode(), timeout=60) as answer:
            return json.load(answer)

    def place(self):
        """Where the page is on this screen: the areas are named from its corner."""
        for engine in self.engines:
            events = self.run(engine, "pages", ["/spike/quick"])["events"]
            self.where = {k: judge.of(events, "first frame")[0][k] for k in ("screen", "density", "page")}
        print("the page is at %(page)s of %(screen)s, density %(density)s" % self.where)

    def run(self, engine, probe, requests, kind="", private=False, control="", hold=500, rest=0, word=None, warmer=None, stays=False, during=None,
            paired=False, elsewhere=False):
        """One probe: its record. Every run has a port, and so an origin, that no run had before. word: what to look for on the disk
        afterwards, or True for the word of this run's own pages. stays: the app is left running, for a warm run after it, which gets this
        record as its `warmer`. during: called while the last page is still there. paired: two pages share a tab. elsewhere: the first of each two
        comes from another site, 127.0.0.1."""
        run, app = uuid.uuid4().hex[:8], self.device.app(engine)
        self.clear_view()
        if kind == "new":
            self.device.uninstall(engine)
            self.device.install(engine)
        if kind != "warm":
            self.device.adb("shell", "am", "force-stop", app)
        if kind:
            time.sleep(3)
        served = self.ask("/begin", [r for r in requests if r in self.titles])
        port = served["port"]
        self.device.adb("reverse", "tcp:%d" % port, "tcp:%d" % port)
        self.reversed.add(port)
        job = dict(run=run, kind=kind, probe=probe, base="http://localhost:%d" % port, requests=requests, private=private, control=control,
                   paired=paired, first_base="http://127.0.0.1:%d" % port if elsewhere else "", hold_ms=hold, rest_ms=rest, patches=PATCHES if probe == "calibrate" else [], word=(served["token"] if word is True else word) or "")
        text = base64.b64encode(json.dumps(job).encode()).decode()
        areas = {a.text: a for request in requests for a in self.rows[request].areas}
        self.eye.look_at(list(areas.values()), self.where)
        self.eye.frames(0)
        log = Log(self.device, run)
        try:
            self.device.adb("shell", "am", "start", "-W", "-n", app + "/com.plainbrowser.spike.engine.SpikeActivity", "--es", "job", text)
            if during:
                log.wait("over", 90)
                during()
            log.wait("end", 90 + 5 * len(requests))
        finally:
            log.close()
        late = judge.began_late(dict(events=log.events))
        evidence = self.evidence(app, log.events) if late else None
        over = judge.covered(self.device.adb("shell", "dumpsys", "window", "displays").decode(errors="replace"))
        if over:
            print("  run %d, %s: %s lay over the app at its end" % (self.number + 1, engine, over), flush=True)
        if not stays:
            self.device.adb("shell", "am", "force-stop", app)
        # Only now: the app is gone or done, and the server waits for its last answers before it tells.
        seen = self.ask("/end?%d" % served["run"])
        self.unreverse(port)
        created = judge.of(log.events, "created")
        self.number += 1
        record = dict(number=self.number, job=job, engine=engine, warmer=warmer, events=log.events, server=seen, areas=self.eye.areas,
                      frames=self.eye.frames(created[0]["from"] if created else 0))
        now = judge.of(log.events, "first frame")
        if self.where and now and any(now[0][k] != self.where[k] for k in self.where):
            raise RuntimeError("the page has moved on the screen: %s, not %s" % (now[0], self.where))
        name = "-".join(filter(None, ["%03d" % self.number, engine, self.device.build, probe, kind, "private" if private else "", "paired" if paired else "", "elsewhere" if elsewhere else "", control]))
        (self.out / (name + ".json")).write_text(json.dumps(record))
        if late:
            (self.out / (name + "-first-frame.txt")).write_text(evidence)
            print("  run %d, %s: Android did not confirm the app's first frame; what it said is in %s-first-frame.txt" % (self.number, engine, name))
        self.made.append(record)
        return record

    def evidence(self, app, events):
        """Who dropped the frame: what the app counted, what the system says of its window and its frames, and the log. Of our own app
        alone, since on a borrowed phone the rest is nobody's business."""
        pid = next((str(e["pid"]) for e in judge.of(events, "created")), "")
        def said(*words):
            return self.device.adb("shell", *words).decode(errors="replace")
        ours = lambda text: "\n".join(line for line in text.splitlines() if app in line)
        return "\n\n".join([
            json.dumps(events), "frames of the app:\n" + said("dumpsys", "gfxinfo", app, "framestats"),
            "log of the app:\n" + (said("logcat", "-d", "-v", "threadtime", "-t", "2000", "--pid=" + pid) if pid else "it never said its pid"),
            "what the system's log says of it:\n" + ours(said("logcat", "-d", "-v", "threadtime", "-t", "8000")),
            "its surfaces:\n" + ours(said("dumpsys", "SurfaceFlinger", "--list")), "its windows:\n" + ours(said("dumpsys", "window", "windows"))])

    def told_losses(self, made):
        """Beside the times, always, also when there were none."""
        for engine, n in judge.losses(made, self.rows).items():
            print("  %s: %d runs; %d began without a confirmed first frame, in %d the eye missed a frame at the content" % (engine, n["runs"], n["late"], n["missed"]))
        return judge.judge_losses(made, self.rows)

    def judge_pages(self, record):
        return judge.judge_pages(record, record["engine"], self.versions[record["engine"]], self.rows, self.titles)

    # The parts. Each gives its faults.

    def pages(self, engine, requests, **options):
        record = self.run(engine, "pages", requests, **options)
        self.table(record)
        return self.judge_pages(record)

    def ground(self, engine, private, control=""):
        requests = ["/spike/slow", "/spike/late"]
        record = self.run(engine, "pages", requests, private=private, control=control, hold=1000, rest=2000)
        for page in judge.pages_of(record, self.rows):
            until = page["frame"]["at"] if page["frame"] else 0
            print("  %s: %d frames before its content" % (page["request"], sum(page["since"] <= f["at"] < until for f in record["frames"])))
        return self.judge_pages(record) + judge.judge_ground(record, self.rows, GREEN)

    def reference(self, engine, request):
        file = self.out / ("reference-%s-%s.png" % (engine, request.strip("/").replace("/", "-")))
        record = self.run(engine, "pages", [request], hold=2500, during=lambda: file.write_bytes(self.device.adb("exec-out", "screencap", "-p")))
        seen = judge.pages_of(record, self.rows)
        if seen and seen[0]["document"]:
            print("  %s: %s" % (request, judge.best(record, seen[0], self.rows[request])))
        return self.judge_pages(record)

    def download(self, engine, request, control=""):
        record = self.run(engine, "download", [request], control=control)
        return judge.judge_download(record, engine, self.versions[engine], request)

    def calibration(self, engine, held=judge.HELD[1]):
        plain = judge.HELD[0]
        return self.run(engine, "calibrate", [plain] + [plain, held, held, plain] * 4)

    def calibrated(self, engine):
        record = self.calibration(engine)
        lags = [lag for lag in judge.eye_lags(record) if lag is not None]
        cost = [round(f["read"] - f["at"], 1) for f in record["frames"]]
        seen = judge.milestones(record, self.rows)
        if lags:
            print("  %s: the eye has a change %.1f ms after its frame was handed over (median; %.1f to %.1f)" % (engine, median(lags), min(lags), max(lags)))
        print("  a frame is read %.1f ms after it was put together (median; most %.1f); %d of %d pages with a missing frame" % (
            median(cost), max(cost), sum(bool(m["gap"]) for m in seen), len(seen)))
        print("  held back %d ms, measured %s ms, like after like (%s ms over all pages)" % (
            self.held, judge.held_by(record, self.rows, *judge.HELD), judge.held_by(record, self.rows, *judge.HELD, alike=False)))
        for page, ms in sorted(judge.order_costs(record, self.rows).items()):
            print("  %s: %+.0f ms when the other page came before it" % (page, ms))
        faults = judge.judge_calibration(record, engine, self.versions[engine], self.rows, self.titles, self.held)
        if not faults:
            print("  so a time is known to %.0f ms" % judge.uncertainty([record], self.rows, self.held))
        return faults

    def not_held(self, engine):
        """The control: nothing is held back, and the calibration must not say that it was."""
        at = [m["content"] for m in judge.milestones(self.calibration(engine, held=judge.HELD[0]), self.rows)[1:]]
        return judge.judge_held(None if None in at else round(median(at[8:]) - median(at[:8]), 1), self.held)

    def private(self, engine):
        """Private: the word goes into every store, the session ends, the disk is searched; then once more after the next start."""
        faults = []
        first = self.run(engine, "pages", ["/spike/keeper"], private=True, word=True, hold=2000)
        word = first["job"]["word"]
        faults += self.judge_pages(first) + judge.judge_kept(first, "/spike/keeper") + judge.judge_disk(first, word)
        print("  stores: %s" % {k: v for n in judge.notes_of(first, "/spike/keeper") for k, v in n.items() if k != "kind"})
        for e in judge.of(first["events"], "private ended"):
            print("  the session's end: %s (%s), %s tries, %s ms" % (e["how"], e["means"], e["tries"], e["took"]))
        if faults:
            return faults           # a store that never had the word proves nothing by not having it now
        self.tell("after its end", judge.findings(first, False))
        second = self.run(engine, "pages", ["/spike/quick"], word=word)
        faults += self.judge_pages(second) + judge.judge_disk(second, word)
        for e in judge.of(second["events"], "old stores"):
            print("  removed at the next start: %s" % (e["removed"] or "nothing"))
        if not faults:
            self.tell("after the next start", judge.findings(second, True))
        return faults

    def tell(self, when, found):
        print("  the disk %s: %s" % (when, "nothing of the session" if not found else "FINDING"))
        for line in found:
            print("    " + line)

    def disk_sees(self, engine):
        """The control of the search: a regular tab leaves the word on the disk, and the search must find it."""
        record = self.run(engine, "pages", ["/spike/keeper"], word=True, hold=2000)
        faults = self.judge_pages(record) + judge.judge_kept(record, "/spike/keeper") + judge.judge_disk(record, record["job"]["word"])
        return faults or judge.findings(record, False)

    def one(self, engine, kind, request):
        """One place of a series. A warm run comes right after the run that warms its process, in that same process."""
        warmer = self.run(engine, "pages", [request], stays=True) if kind == "warm" else None
        return self.run(engine, "pages", [request], kind=kind, warmer=warmer)

    def sound(self, make):
        """A run whose time is known, or the last of TRIES. What was done again is counted (`told_losses`)."""
        for _ in range(TRIES):
            record = make()
            seen = judge.milestones(record, self.rows)
            if not judge.began_late(record) and not (seen and seen[0]["gap"]):
                break
        return record

    def cover(self, engine, rounds):
        """The same cold start with the tab's cover and without. The cover hides an engine's first white frames; it must not cost time."""
        made = len(self.made)
        before, runs = self.calibration(engine), []
        for turn in range(rounds):
            for control in (["", "bare", "bare", ""] if turn % 2 == 0 else ["bare", "", "", "bare"]):
                runs.append(self.sound(lambda: self.run(engine, "pages", ["/spike/quick"], kind="cold", control=control)))
        series = dict(runs=runs, calibrations={engine: [before, self.calibration(engine)]})
        faults = self.told_losses(self.made[made:]) + judge.judge_series(series, self.versions, self.rows, self.titles, self.held)
        if not faults:
            stay = [judge.cover(r, self.rows) for r in runs if not r["job"]["control"]]
            print("  the cover goes %.0f ms after the page is asked for, and its content is on the screen %.0f ms later (medians)" % (
                median(s[0] for s in stay), median(s[1] for s in stay)))
            found, verdict = judge.compare(series, self.rows, self.held)
            for name, m in found.items():
                print("  %-8s %-8s %6.0f ms, give or take %.0f, median of %s" % (engine, name, m["median"], m["error"], " ".join("%.0f" % v for v in m["values"])))
            print("  " + verdict)
        return faults

    def journey(self, engine, requests, **options):
        record = self.run(engine, "pages", requests, hold=300, **options)
        return self.judge_pages(record), judge.journeys(record, self.rows)

    def waits(self, engine):
        """Pages that differ in nothing but the server's wait, each after each: does the wait before, or the page's own, cost more than itself?"""
        order = judge.each_after_each(judge.WAITS)
        faults, seen = self.journey(engine, order + order[1:])
        short = lambda request: request.rsplit("/", 1)[1]
        for part in ("content", "leave", "take"):
            print("  %-8s %-8s %s" % (engine, part, "".join("%9s" % short(w) for w in judge.WAITS)) + "   <- the page before")
            for page in judge.WAITS:
                at = [[s[part] for s in seen if s["request"] == page and s["before"][-1] == before] for before in judge.WAITS]
                print("  %17s %s" % (short(page), "".join("%9s" % ("%.0f" % median(v) if v else "-") for v in at)))
        return faults

    def twos(self, engine):
        """400 ms after one page of 800, and after two of them."""
        held, longer = judge.HELD
        faults, seen = self.journey(engine, [held] + [held, longer, held, held, longer, longer, held] * 8)
        for name, before in (("after 400", None), ("after one 800", [held, longer]), ("after two 800", [longer, longer])):
            of = [s for s in seen if s["request"] == held and (s["before"][-1] == held if before is None else s["before"] == before)]
            if of:
                print("  %-8s 400 ms %-14s content %4.0f ms, chance %3.0f; leave %3.0f, take %3.0f; %d pages" % (
                    engine, name, median(s["content"] for s in of), judge.spread([s["content"] for s in of]), median(s["leave"] for s in of), median(s["take"] for s in of), len(of)))
        return faults

    def ways(self, engine, ten, rounds):
        """Does a slow page make the next one later? In the four ways to the next page: in the same tab or a new one, from the same site or another. The app asks for the
        page, as from the address bar: nobody taps a link. The runs of a pair swap which pages come after the slow one."""
        ways, faults = [(paired, elsewhere) for paired in (True, False) for elsewhere in (False, True)], []
        times = {(way, slow): {} for way in ways for slow in (False, True)}
        for turn in range(2 * rounds):
            for way in ways[::-1 if turn % 2 else 1]:
                wrong, seen = self.journey(engine, judge.quick_and_slow(ten, turn), paired=way[0], elsewhere=way[1])
                faults += wrong
                for s in seen:
                    if s["request"] in ten:
                        times[way, s["before"][-1] == judge.HELD[1]].setdefault(s["request"], []).append(s)
        for way in ways:
            content = [{page: [s["content"] for s in some] for page, some in times[way, slow].items()} for slow in (False, True)]
            print("  %s, %s tab, from %s site: %s" % (engine, "same" if way[0] else "new", "another" if way[1] else "the same", judge.after_slow(*content)[1]))
            for slow in (False, True):
                every = [s for some in times[way, slow].values() for s in some]
                if every:
                    print("      after %-5s content %4.0f, leave %3.0f, take %3.0f ms (medians of %d pages)" % (
                        ("slow" if slow else "quick",) + tuple(median(s[part] for s in every) for part in ("content", "leave", "take")) + (len(every),)))
        return faults

    def trial(self, engine, page):
        """Whether what the long parts do works on this device at all: one page in each of the four ways, one cold and one warm start. No result."""
        faults = []
        for paired in (True, False):
            for elsewhere in (False, True):
                for _ in range(TRIES):
                    wrong, seen = self.journey(engine, ["/spike/quick", "/spike/quick", judge.HELD[1], page], paired=paired, elsewhere=elsewhere)
                    timed = [s for s in seen if s["request"] == page]
                    if wrong or timed:
                        break               # else a picture was lost, which is no fault of the way
                way = "%s tab, from %s site" % ("same" if paired else "new", "another" if elsewhere else "the same")
                faults += ["%s: %s" % (way, w) for w in wrong] or ([] if timed else ["%s: %s was never timed" % (way, page)])
                if timed:
                    print("  %s, %s: %s after %.0f ms, leave %.0f, take %.0f" % (engine, way, page, timed[0]["content"], timed[0]["leave"], timed[0]["take"]))
        for kind in ("cold", "warm"):
            record = self.sound(lambda: self.one(engine, kind, "/spike/quick"))
            seen = judge.milestones(record, self.rows)
            wrong = self.judge_pages(record) + judge.judge_kind(record) + [s["gap"] for s in seen if s["gap"]]
            faults += ["%s start: %s" % (kind, w) for w in wrong]
            if not wrong:
                print("  %s, %s start: the content after %.0f ms" % (engine, kind, seen[0]["from_start"]))
        return faults

    def table(self, record):
        print("  %s%s" % (record["engine"], ", private" if record["job"]["private"] else ""))
        missing = [n for e in judge.of(record["events"], "ready") for n, there in e["optional"].items() if not there]
        if missing:
            print("  optional features that are not there: " + " ".join(missing))
        print("  content seen: %d of %d" % (sum(m["content"] is not None for m in judge.milestones(record, self.rows)), len(record["job"]["requests"])))
        asked = [e["request"] for e in record["server"]["requests"]]
        print("  requests: %d; the engine's own: %s" % (len(asked), {r: asked.count(r) for r in judge.ENGINE_REQUESTS if r in asked} or "none"))


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--build", choices=["debug", "measure"], default="debug")
    parser.add_argument("--pages", default=str(HERE / "../../contract/test-pages"))
    parser.add_argument("--out", default=str(HERE / "build/runs"))
    parser.add_argument("--rounds", type=int, default=2, help="of four runs each, for `cover`; for `ways` of eight")
    parser.add_argument("part", nargs="+", choices=["eye", "reference", "pages", "extras", "own", "ground", "download", "private", "cover", "controls", "waits", "twos", "ways", "trial"])
    options = parser.parse_args()
    for number in (signal.SIGTERM, signal.SIGALRM):
        signal.signal(number, lambda number, _: sys.exit(128 + number))     # so that what is on the device goes too
    tied.tie()
    spike = Spike(options)
    ten = spike.of_kind("page")
    if {"pages", "extras", "reference", "ways", "trial"} & set(options.part) and not set(spike.rows) <= spike.known:
        spike.close()
        sys.exit("run: pages are not in %s: %s; name their folder with --pages" % (spike.exported, " ".join(sorted(set(spike.rows) - spike.known))))
    bad = 0

    def result(name, faults):
        nonlocal bad
        bad += bool(faults)
        print("%s  %s" % ("FAIL" if faults else "ok  ", name), flush=True)
        for fault in faults[:12]:
            print("      " + fault)

    def control(name, wanted, faults):
        seen = [f for f in faults if wanted in f]
        result("control %s" % name, [] if seen else ["the fault was not seen; faults: %s" % faults])
        if seen:
            print("      seen as: " + seen[0])

    try:
        spike.settle()
        spike.place()
        for part in options.part:
            for engine in spike.engines:
                if part == "eye":
                    result("%s: the eye" % engine, spike.calibrated(engine))
                elif part == "reference":
                    for request in [q for q, row in spike.rows.items() if row.areas and q != "/spike/blank"]:
                        result("%s reference %s" % (engine, request), spike.reference(engine, request))
                elif part in ("pages", "own"):
                    for private in (False, True):
                        requests = ten if part == "pages" else ["/spike/quick"]
                        result("%s %s%s: %d loaded" % (engine, part, ", private" if private else "", len(requests)), spike.pages(engine, requests, private=private))
                elif part == "extras":
                    result("%s extras" % engine, spike.pages(engine, spike.of_kind("extra"), hold=1500))
                elif part == "ground":
                    for private in (False, True):
                        result("%s ground%s" % (engine, ", private" if private else ""), spike.ground(engine, private))
                elif part == "download":
                    for request in [r for r in spike.of_kind("download") if r in spike.known]:
                        result("%s download %s" % (engine, request), spike.download(engine, request))
                elif part == "trial":
                    result("%s trial" % engine, spike.trial(engine, ten[0]))
                elif part == "ways":
                    result("%s ways to the next page" % engine, spike.ways(engine, ten, options.rounds))
                elif part in ("waits", "twos"):
                    result("%s %s" % (engine, part), getattr(spike, part)(engine))
                elif part == "cover":
                    result("%s cover" % engine, spike.cover(engine, options.rounds))
                elif part == "private":
                    result("%s private session" % engine, spike.private(engine))
                else:
                    quick, page = ["/spike/quick"], spike.pages
                    control("%s: another address is loaded" % engine, "committed", page(engine, quick, control="address"))
                    control("%s: a page is asked for twice" % engine, "counted 2", page(engine, ["/spike/slow"], control="twice"))
                    control("%s: the page is hidden and every call comes" % engine, "never seen on the screen", page(engine, quick, control="hidden"))
                    control("%s: the mark comes and the page's own content does not" % engine, "never the page's own content", page(engine, ["/spike/blank"]))
                    control("%s: white comes at the commit" % engine, "not its ground", spike.ground(engine, True, control="ground"))
                    control("%s: one byte of the file is changed" % engine, "not the one that was sent", spike.download(engine, "/spike/file.bin", control="file"))
                    control("%s: the private session is not ended" % engine, "was not ended", page(engine, quick, private=True, control="wipe"))
                    control("%s: a page that is not held back" % engine, "held back by", spike.not_held(engine))
                    control("%s: the word of a regular tab is on the disk" % engine, "the word is in", spike.disk_sees(engine))
                    record = spike.run(engine, "pages", quick)
                    control("%s: taken for another engine" % engine, "the engine is", judge.judge_pages(record, "another", "none", spike.rows, spike.titles))
    finally:
        spike.close()
    print("engine spike: %s" % ("%d parts failed" % bad if bad else "all passed"))
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(guarded(main))
