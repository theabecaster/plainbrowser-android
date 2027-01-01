"""scripts/lib/matrix-shoot.zsh on a phone made of files: what one run of a row leaves there does not count in the next."""
import os
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]

# The first run fails and leaves the picture of its fault; each later one passes with one picture.
ADB = r"""#!/bin/sh
files="$FAKE/phone"
case "$*" in
  "shell am instrument"*)
    echo run >>"$FAKE/runs"; mkdir -p "$files/phone"
    if [ "$(wc -l <"$FAKE/runs")" -eq 1 ]; then
      echo x >"$files/phone/fault.png"; echo "INSTRUMENTATION_STATUS: stack=a fault"; echo "FAILURES!!!"
    else
      echo x >"$files/phone/page.png"; echo "INSTRUMENTATION_STATUS: plainNote=picture page"; echo "OK (1 test)"
    fi ;;
  "shell rm -rf /sdcard/Android/data/an.app/files/matrix"*) rm -rf "$files${4#/sdcard/Android/data/an.app/files/matrix}" ;;
  "pull /sdcard/Android/data/an.app/files/matrix/phone/. "*) cp "$files/phone/"* "$3" ;;
  "shell dumpsys power") echo "mWakefulness=Awake" ;;
  "shell dumpsys window") echo "KeyguardShowing=false" ;;
esac
exit 0
"""


class MatrixShootTests(unittest.TestCase):
    def setUp(self):
        place = tempfile.TemporaryDirectory()
        self.addCleanup(place.cleanup)
        self.place = Path(place.name)
        for path, text in (("sdk/platform-tools/adb", ADB), ("sdk/build-tools/1/aapt2", '#!/bin/sh\ncase "$3" in *uitests.apk) echo an.app ;; *) echo com.plainbrowser.app.dev ;; esac\n')):
            file = self.place / path
            file.parent.mkdir(parents=True)
            file.write_text(text)
            file.chmod(0o755)
        for name in ("app.apk", "uitests.apk"):
            (self.place / name).write_text("an app")

    def shoot(self, out):
        done = subprocess.run(
            ["zsh", "-f", ROOT / "scripts/lib/matrix-shoot.zsh", self.place, self.place / out, "phone"], capture_output=True, text=True, timeout=120,
            env={**os.environ, "ANDROID_HOME": str(self.place / "sdk"), "ANDROID_SERIAL": "emulator-5600", "FAKE": str(self.place)},
        )
        return done.returncode, done.stdout + done.stderr

    def test_a_failed_run_leaves_nothing_to_the_next(self):
        code, said = self.shoot("first")
        self.assertEqual(1, code, said)
        self.assertIn("FAILED, 0 pictures said and 1 there", said)
        other = self.place / "phone/fold/page.png"
        other.parent.mkdir()
        other.write_text("x")
        code, said = self.shoot("second")
        self.assertEqual(0, code, said)
        self.assertIn("phone: passed, 1 pictures", said)
        self.assertTrue(other.exists(), "another row keeps its pictures")
        self.assertEqual(["page.png"], [file.name for file in (self.place / "second/phone").glob("*.png")])


if __name__ == "__main__":
    unittest.main()
