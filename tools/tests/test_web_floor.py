"""scripts/lib/web_floor.py: which device can open a page of Plain, asked before a run that opens one."""
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
from papers import SKIPPED, papers_of  # noqa: E402
from web_floor import FLOOR, reason  # noqa: E402

PAPERS = papers_of(ROOT)


def says(version, package="com.google.android.webview"):
    return f"Current WebView package (name, version): ({package}, {version})\r\n"


class WebFloor(unittest.TestCase):
    @unittest.skipUnless(PAPERS, SKIPPED)
    def test_the_floor_is_the_plans(self):
        self.assertEqual(str(FLOOR), re.search(r"\*\*The floor is WebView (\d+)\*\*", (PAPERS / "docs/plan/02-web-engine.md").read_text())[1])

    def test_what_is_below_it_opens_no_page(self):
        self.assertIsNone(reason(says("147.0.7000.1")))
        self.assertIsNone(reason(says("159.0.8154.107", "com.android.webview")))
        self.assertIn("WebView 124.0.6367.219, and Plain opens a page from 147 on", reason(says("124.0.6367.219")))
        self.assertIn("146", reason(says("146.9.9.9")))
        for text in ("", "Current WebView package is null", says("new")):
            self.assertIn("does not say which WebView it has", reason(text))

    def test_a_script_is_told_before_it_installs_anything(self):
        for version, code in (("159.0.0.1", 0), ("124.0.0.1", 2)):
            with tempfile.TemporaryDirectory() as folder:
                adb = Path(folder, "platform-tools/adb")
                adb.parent.mkdir()
                adb.write_text(f'#!/bin/sh\n[ "$*" = "shell dumpsys webviewupdate" ] && echo "{says(version).strip()}"\n')
                adb.chmod(0o755)
                done = subprocess.run([sys.executable, "-B", ROOT / "scripts/lib/web_floor.py"], env={**os.environ, "ANDROID_HOME": folder, "ANDROID_SERIAL": "none"}, capture_output=True, text=True)
                self.assertEqual((code, "refused" in done.stderr), (done.returncode, code == 2))


if __name__ == "__main__":
    unittest.main()
