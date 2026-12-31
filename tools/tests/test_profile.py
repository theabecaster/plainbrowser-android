"""scripts/profile.sh: an emulator alone, and what it writes. adb and aapt2 are stand-ins made here."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ADB = r"""#!/bin/sh
echo "$@" >>"$CALLS"
case "$*" in
  "shell pm list packages") echo "$PACKAGES" ;;
  "shell dumpsys webviewupdate") echo "  Current WebView package (name, version): (com.google.android.webview, 150.0.1.2)" ;;
  "shell am instrument"*) echo "OK (1 test)" ;;
  "shell cat /data/misc/profman/com.plainbrowser.app.dev-primary.prof.txt") cat "$PROFILE" ;;
esac
"""
AAPT = '#!/bin/sh\ncase "$3" in *app.apk) echo com.plainbrowser.app.dev ;; *) echo com.plainbrowser.baselineprofile ;; esac\n'
START = "Lcom/plainbrowser/app/PlainApplication;-><init>()V"


class Profile(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.home = Path(folder.name)
        for name, text in {"platform-tools/adb": ADB, "build-tools/37.0.0/aapt2": AAPT}.items():
            tool = self.home / name
            tool.parent.mkdir(parents=True)
            tool.write_text(text)
            tool.chmod(0o755)
        for name in "app.apk", "drives.apk", "calls":
            (self.home / name).write_text("")

    def run_it(self, serial="emulator-5554", packages="package:android", profile=f"HSPL{START[1:]}\n"):
        (self.home / "profile").write_text(profile)
        done = subprocess.run(["/bin/zsh", "-f", ROOT / "scripts/profile.sh", self.home], capture_output=True, text=True, timeout=60, env={
            "PATH": os.environ["PATH"], "HOME": str(self.home), "ANDROID_HOME": str(self.home), "ANDROID_SERIAL": serial, "PACKAGES": packages,
            "CALLS": str(self.home / "calls"), "PROFILE": str(self.home / "profile")})
        return done.returncode, done.stdout + done.stderr, (self.home / "calls").read_text()

    def test_a_phone_is_refused_before_anything_is_asked_of_it(self):
        code, said, calls = self.run_it(serial="0A1B2C3D")
        self.assertEqual((code, calls), (2, ""), said)

    def test_a_device_with_plain_is_refused_and_keeps_it(self):
        code, said, calls = self.run_it(packages="package:android\npackage:com.plainbrowser.app.dev")
        self.assertEqual(code, 2, said)
        self.assertNotIn("install", calls)

    def test_every_method_is_marked_hot_and_a_class_is_not(self):
        code, said, calls = self.run_it(profile=f"SPL{START[1:]}\nPLa/B;->c()V\nHSPLa/B;->d()V\nSLa/B;->e()V\nLa/B;->f()V\nLa/B;\n")
        self.assertEqual(code, 0, said)
        wanted = sorted([f"HSPL{START[1:]}", "HPLa/B;->c()V", "HSPLa/B;->d()V", "HSLa/B;->e()V", "HLa/B;->f()V", "La/B;"])
        for name in "startup-prof.txt", "baseline-prof.txt":
            self.assertEqual((self.home / name).read_text().splitlines(), wanted)
        self.assertEqual(calls.count("uninstall "), 2)

    def test_a_recording_without_the_start_of_plain_fails(self):
        self.assertEqual(self.run_it(profile="HSPLa/B;->d()V\n")[0], 1)


if __name__ == "__main__":
    unittest.main()
