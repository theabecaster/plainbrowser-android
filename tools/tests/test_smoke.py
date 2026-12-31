#!/usr/bin/env python3
"""scripts/smoke.sh on a phone that is a file: what it refuses, what it calls a failure, and that it leaves nothing behind."""
import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = "com.plainbrowser.app.dev"

ADB = """#!%s
import json, re, sys
from pathlib import Path
file = Path(%r)
phone = json.loads(file.read_text())
words = sys.argv[1:]
said = " ".join(words[1:]) if words[0] == "shell" else " ".join(words)
phone["asked"].append(said)
running = phone["alive"]
if said == "pm list packages": print("\\n".join("package:" + name for name in phone["packages"]))
elif said == "dumpsys power": print("mWakefulness=Awake")
elif said.startswith("dumpsys"): print("KeyguardShowing=false")
elif said == "date +%%s": print("1000")
elif said.startswith("install"): phone["packages"].append("com.plainbrowser.app.dev")
elif said.startswith("uninstall"): phone["packages"].remove(said.split()[1])
elif said.startswith("am start"): phone["alive"] = not phone.get("dies"); phone["pid"] += 1
elif said.startswith("am force-stop"):
    phone["alive"] = False
    if phone.get("forgets"): phone["row"] = ""
elif said.endswith("/plainTestIsolation"): print("Row: 0 value=testStore store:ready" if running else "No result found.")
elif said.startswith("content insert"): phone["row"] = "" if phone.get("mute") else said.rsplit(":", 1)[1]
elif said.endswith("/storedRow"): print("Row: 0 value=" + phone["row"] if phone["row"] else "No result found.")
elif said.startswith("pidof"):
    if phone.get("restarts"): phone["pid"] += 1
    print(phone["pid"] if running else "")
elif said.startswith("logcat -b crash"): print("--------- beginning of crash\\n" + phone["crash"])
else: sys.exit("adb: no answer for " + said)
file.write_text(json.dumps(phone))
"""


class Smoke(unittest.TestCase):
    def run_on(self, **phone):
        with tempfile.TemporaryDirectory() as folder:
            folder = Path(folder)
            state = folder / "phone.json"
            state.write_text(json.dumps({"packages": ["android"], "alive": False, "pid": 40, "row": "", "crash": "", "asked": [], **phone}))
            tools = folder / "platform-tools"
            tools.mkdir()
            names = folder / "build-tools" / "37.0.0"
            names.mkdir(parents=True)
            # Nothing here waits: the script's own pauses are nobody's subject.
            for path, text in ((tools / "adb", ADB % (sys.executable, str(state))), (names / "aapt2", f"#!/bin/sh\necho {APP}\n"),
                               (folder / "sleep", "#!/bin/sh\n")):
                path.write_text(text)
                path.chmod(path.stat().st_mode | stat.S_IXUSR)
            (folder / "app.apk").write_text("")
            run = subprocess.run([ROOT / "scripts/smoke.sh", folder / "app.apk"], capture_output=True, text=True, timeout=60,
                                 env={**os.environ, "ANDROID_HOME": str(folder), "ANDROID_SERIAL": "none", "SMOKE_SECONDS": "1", "PATH": f"{folder}:/usr/bin:/bin"})
            return run, json.loads(state.read_text())

    def test_a_good_build(self):
        run, phone = self.run_on()
        self.assertEqual((run.returncode, run.stderr), (0, ""), run.stdout)
        self.assertEqual(phone["packages"], ["android"])

    def test_what_is_a_failure(self):
        cases = {
            "the store was not open in time (first start)": {"dies": True, "crash": f"Process: {APP}, PID: 41"},
            "the row was not written": {"mute": True},
            "the row was gone after the app had ended": {"forgets": True},
            "the app did not stay alive for 5 s": {"restarts": True},
            "Plain crashed": {"crash": f"Process: {APP}, PID: 41"},
        }
        for words, phone in cases.items():
            with self.subTest(words):
                run, phone = self.run_on(**phone)
                self.assertEqual(run.returncode, 1, run.stdout + run.stderr)
                self.assertIn(words, run.stdout)
                self.assertEqual(phone["packages"], ["android"])

    def test_another_apps_crash_is_not_plains(self):
        self.assertEqual(self.run_on(crash="Process: com.somebody.else, PID: 7")[0].returncode, 0)

    def test_a_device_with_plain_dev_is_refused_and_left_alone(self):
        run, phone = self.run_on(packages=["android", APP])
        self.assertEqual(run.returncode, 2)
        self.assertEqual(phone["asked"], ["pm list packages"])

    def test_a_device_that_does_not_answer_is_refused(self):
        self.assertEqual(self.run_on(packages=[])[0].returncode, 2)


if __name__ == "__main__":
    unittest.main()
