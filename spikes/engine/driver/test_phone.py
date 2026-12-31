"""phone.py against a phone made of a file: python3 -B test_phone.py. No device is used."""
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

import phone

SERIAL = "SECRETSERIAL42"
FAKE = r'''#!%s
import fcntl, json, sys
path = %r
with open(path + ".lock", "w") as lock:
    fcntl.flock(lock, fcntl.LOCK_EX)
    s = json.load(open(path)); a = sys.argv[1:]
    if a == ["-d", "get-serialno"]: print(%r); sys.exit()
    assert a[:2] == ["-s", %r], a
    a = a[2:]; w = " ".join(a[1:]) if a[0] == "shell" else ""; out = ""
    s["said"].append(" ".join(a))
    if a[0] == "uninstall": s["packages"].remove(a[1])
    elif a[:2] == ["reverse", "--list"]: out = "\n".join("host tcp:%%s tcp:%%s" %% (p, p) for p in s["ports"])
    elif a[:2] == ["reverse", "--remove"]: s["ports"].remove(a[2][4:])
    elif "ro.build" in w: out = str(s["api"])
    elif w == "df -k /data": out = "Filesystem 1K-blocks Used Available Capacity Mounted\n/dev/x 9 9 %%d 1 /data" %% s["free"]
    elif w == "dumpsys battery": out = "  USB powered: %%s\n  level: %%d\n  temperature: %%d" %% (str(s["plugged"]).lower(), s["level"], s["temperature"])
    elif w == "dumpsys thermalservice": out = "Thermal Status: %%d" %% s["thermal"]
    elif w == "dumpsys power": out = "mWakefulness=" + s["wake"]
    elif w == "dumpsys activity activities": out = "" if s["locked"] is None else "  mKeyguardShowing=" + str(s["locked"]).lower()
    elif w.startswith("settings get"): out = s["awake"]
    elif w.startswith("settings put"): s["awake"] = w.split()[-1]
    elif w.startswith("settings delete"): s["awake"] = "null"
    elif w.startswith("pm list"): out = "\n".join("package:" + p for p in s["packages"])
    elif w.startswith("ls -d /data/user"): out = "\n".join(["ls: /data/user/0/x: Permission denied"] + s["kept"])
    elif w.startswith("ls -d"): out = "\n".join(s["folders"])
    elif w == "ls -A /data/local/tmp": out = "\n".join(["owners.txt"] + [f.split("/")[-1] for f in s["files"] + s["folders"]])
    elif w.startswith("rm -f "): s["files"] = []
    elif w.startswith("rm -rf "): s["folders"].remove(w.split()[-1])
    elif w.startswith("pgrep"): out = "\n".join(s["pids"].get(w.split()[-1], []))
    elif w.startswith("kill "): s["pids"] = {k: [p for p in v if p != w.split()[-1]] for k, v in s["pids"].items()}
    else: sys.exit("not known: " + w)
    json.dump(s, open(path, "w"))
print(out)
'''
# A part that puts things on the phone, says the serial, and then does what the test wants.
PART = r'''#!%s
import fcntl, json, os, sys, time
path = %r
with open(path + ".lock", "w") as lock:
    fcntl.flock(lock, fcntl.LOCK_EX)
    s = json.load(open(path))
    for name, thing in (("packages", "com.plainbrowser.spike.engine.webview"), ("ports", "5000"), ("folders", "/data/local/tmp/plain-sp3.NEW")):
        s[name] += [thing] if thing not in s[name] else []        # a second part finds them there
    s["files"] = ["/data/local/tmp/plain-eye.apk"]; s["pids"] = {"com.plainbrowser.bench.sqlite.MainKt": ["77"]}
    s["awake_during"] = s["awake"]
    s.update(json.loads(os.environ.get("THEN", "{}")))
    json.dump(s, open(path, "w"))
print("the phone is " + os.environ["ANDROID_SERIAL"], flush=True)
time.sleep(float(os.environ.get("PART_S", "0")))
sys.exit(int(os.environ.get("PART_RC", "0")))
'''


class PhoneTests(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.state = self.folder / "phone.json"
        self.start = dict(said=[], api=37, free=50_000_000, plugged=True, level=90, temperature=300, thermal=0, wake="Awake", locked=False, awake="0",
                          packages=["com.other"], ports=["80"], files=[], folders=["/data/local/tmp/plain-sp3.OLD"], pids={}, kept=[])
        self.put(self.folder / "platform-tools/adb", FAKE % (sys.executable, str(self.state), SERIAL, SERIAL))
        (self.folder / "bench.jar.zip").write_text("")
        self.put(self.folder / "part", PART % (sys.executable, str(self.state)))
        self.note = phone.HERE / "build/phone-before.json"
        self.assertFalse(self.note.exists(), "a real session was cut off")
        self.addCleanup(lambda: self.note.unlink(missing_ok=True))

    def put(self, path, text):
        path.parent.mkdir(exist_ok=True)
        path.write_text(text)
        path.chmod(0o755)

    def begin(self, *words, serial=SERIAL, then=None, seconds=0, code=0, **state):
        self.state.write_text(json.dumps(dict(self.start, **state)))
        environment = dict(os.environ, ANDROID_HOME=str(self.folder), PHONE_LOOK_S="0.2", PHONE_COOLING_S="1", PHONE_PART=str(self.folder / "part"), THEN=json.dumps(then or {}), PART_S=str(seconds), PART_RC=str(code))
        return subprocess.Popen([sys.executable, "-B", phone.__file__, serial, "--out", str(self.folder / "out"), "--database", str(self.folder), *(words or ["database"])],
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, env=environment)

    def wait_for_the_part(self):
        for _ in range(200):
            try:
                if len(json.loads(self.state.read_text())["packages"]) == 2:
                    return
            except ValueError:
                pass                # the phone is just writing it
            time.sleep(0.05)
        self.fail("the part never began")

    def end(self, process, code):
        text = process.communicate(timeout=60)[0]
        self.assertEqual(process.returncode, code, text)
        self.assertNotIn(SERIAL, text)
        for file in self.folder.glob("out/**/*.txt"):
            self.assertNotIn(SERIAL, file.read_text())
        return text, json.loads(self.state.read_text())

    def left_alone(self, state):
        for name in ("packages", "ports", "files", "folders", "awake"):
            self.assertEqual(state[name], self.start[name], name)
        self.assertFalse(any(state["pids"].values()))
        self.assertFalse(self.note.exists())

    def test_a_good_part(self):
        text, state = self.end(self.begin(), 0)
        self.assertIn("the phone is <phone>", text)
        self.assertEqual(state["awake_during"], "7")
        self.left_alone(state)

    def test_what_stays_is_said(self):
        """A file that is not ours to know, and a folder that Android kept: the first run finds them and says so, with a code of its own."""
        text, _ = self.end(self.begin(then=dict(kept=["/sdcard/Android/data/com.plainbrowser.spike.engine.webview"])), 3)
        self.assertIn("STILL ON THE PHONE: /sdcard/Android/data/com.plainbrowser.spike.engine.webview", text)
        self.note.unlink()
        text, _ = self.end(self.begin(), 0)
        self.assertRegex(text, r"space before: \d+ MB free \(\+0\); our packages: none; .*new in /data/local/tmp: none, others there: 2")
        self.assertRegex(text, r"space after database: .*our packages: com.plainbrowser.spike.engine.webview; .*new in /data/local/tmp: plain-eye.apk plain-sp3.NEW")
        self.assertRegex(text, r"space after the clean-up: .*our packages: none; their folders: none \(1 not to be seen\); new in /data/local/tmp: none")
        self.assertNotIn("owners.txt", text)

    def test_it_ends_with_whoever_started_it(self):
        environment = dict(os.environ, ANDROID_HOME=str(self.folder), PHONE_LOOK_S="0.2", PHONE_COOLING_S="1", PART_S="50", PHONE_PART=str(self.folder / "part"), THEN="{}")
        self.state.write_text(json.dumps(self.start))
        words = [sys.executable, "-B", phone.__file__, SERIAL, "--out", str(self.folder / "out"), "--database", str(self.folder), "database"]
        with open(self.folder / "said", "w") as said:
            shell = subprocess.Popen(["/bin/sh", "-c", '"$@"; exit', "sh", *words], env=environment, stdout=said, stderr=said)
        self.wait_for_the_part()
        shell.kill()
        shell.wait()
        end = time.time() + 30
        while self.note.exists() and time.time() < end:
            time.sleep(0.1)
        self.left_alone(json.loads(self.state.read_text()))

    def test_usb_needs_no_serial(self):
        self.left_alone(self.end(self.begin(serial="usb"), 0)[1])

    def test_a_part_that_fails(self):
        text, state = self.end(self.begin(code=1), 1)
        self.assertIn("1 of 1 parts ended with a fault", text)
        self.left_alone(state)

    def test_a_part_that_gives_up_ends_the_session(self):
        text, state = self.end(self.begin("database", "database-more", code=4), 2)
        self.assertIn("database said why", text)
        self.assertNotIn("database-more begins", text)
        self.left_alone(state)

    def test_a_trial_that_fails_ends_the_session(self):
        text, state = self.end(self.begin("trial", "order", code=1), 2)
        self.assertIn("the trial failed, so nothing is measured", text)
        self.assertNotIn("order begins", text)
        self.left_alone(state)
        text, state = self.end(self.begin("trial", "order"), 0)
        self.assertIn("order begins", text)

    def test_the_other_packages_are_counted_and_never_named(self):
        text, _ = self.end(self.begin(), 0)
        self.assertIn("other packages: 1 before, 1 now; 0 are new, 0 are gone", text)
        text, _ = self.end(self.begin(then=dict(packages=["com.stranger", "com.plainbrowser.spike.engine.webview"])), 0)
        self.assertIn("other packages: 1 before, 1 now; 1 are new, 1 are gone", text)
        self.assertNotIn("com.stranger", text)
        self.assertNotIn("com.other", text)

    def test_a_setting_that_was_never_set_is_deleted_again(self):
        self.start["awake"] = "null"
        self.left_alone(self.end(self.begin(), 0)[1])

    def test_signals(self):
        for number in (signal.SIGTERM, signal.SIGINT, signal.SIGHUP, signal.SIGALRM):
            process = self.begin(seconds=50)
            self.wait_for_the_part()
            process.send_signal(number)
            text, state = self.end(process, 2)
            self.assertIn("stopped by signal %d" % number, text)
            self.left_alone(state)

    def test_it_stops_while_a_part_runs(self):
        for then, word in ((dict(temperature=390), "warm: 39.0"), (dict(thermal=2), "thermal status 2"), (dict(level=15), "down to 15"),
                           (dict(locked=True), "locked"), (dict(wake="Asleep"), "screen went off")):
            text, state = self.end(self.begin(then=then, seconds=50), 2)
            self.assertIn(word, text)
            self.left_alone(state)

    def test_it_does_not_start(self):
        for state, word in ((dict(api=34), "API 34"), (dict(locked=True), "it is locked"), (dict(locked=None), "does not say"), (dict(wake="Dozing"), "screen is off"),
                            (dict(plugged=False), "not charging"), (dict(level=39), "39 %"), (dict(temperature=351), "35.1"), (dict(thermal=1), "thermal status is 1"),
                            (dict(free=1_000_000), "GB free")):
            text, after = self.end(self.begin(**state), 2)
            self.assertIn(word, text)
            self.assertFalse([said for said in after["said"] if "settings put" in said or said.startswith("install")])
            self.assertFalse(self.note.exists())

    def test_a_warm_phone_does_not_begin_the_next_part(self):
        text, state = self.end(self.begin("database", "database-more", then=dict(temperature=370)), 2)
        self.assertIn("did not cool down", text)
        self.assertNotIn("database-more begins", text)
        self.left_alone(state)

    def test_after_a_kill_it_cleans_and_only_then_starts_again(self):
        process = self.begin(seconds=3)
        self.wait_for_the_part()
        process.kill()
        process.communicate()
        self.start = dict(self.start, **{k: v for k, v in json.loads(self.state.read_text()).items() if k != "said"})
        self.assertIn("cut off", self.end(self.begin(), 2)[0])
        self.assertTrue(self.note.exists())
        state = self.end(self.begin("--clean", "database"), 0)[1]
        self.start = dict(self.start, packages=["com.other"], ports=["80"], files=[], folders=["/data/local/tmp/plain-sp3.OLD"], awake="0")
        self.left_alone(state)


if __name__ == "__main__":
    unittest.main()
