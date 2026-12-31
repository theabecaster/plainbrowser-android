#!/usr/bin/env python3
"""scripts/lib/test_sleeps.py."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
made = importlib.util.spec_from_file_location("sleeps", ROOT / "scripts/lib/test_sleeps.py")
sleeps = importlib.util.module_from_spec(made)
made.loader.exec_module(sleeps)


class SleepsCase(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    def put(self, path, text):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text)

    def test_only_tests_count_and_comments_do_not(self):
        self.put("core/http/src/test/kotlin/A.kt", "Thread.sleep(5)\n// Thread.sleep(5)\nTimeUnit.SECONDS.sleep(1)\nrunner.delay(1)\ndelay(3)\n")
        self.put("core/http/src/main/kotlin/A.kt", "Thread.sleep(5)")
        self.put("uitests/src/main/kotlin/B.kt", "SystemClock.sleep(5)")
        self.assertEqual(sleeps.counts(self.root), {"core/http/src/test/kotlin/A.kt": 3, "uitests/src/main/kotlin/B.kt": 1})

    def test_a_new_sleep_and_a_stale_count_are_faults(self):
        self.put("uitests/src/main/kotlin/B.kt", "SystemClock.sleep(5)")
        self.assertIn("wait for the event", sleeps.faults(self.root)[0])
        self.put(sleeps.BASELINE, "1 uitests/src/main/kotlin/B.kt\n")
        self.assertEqual(sleeps.faults(self.root), [])
        self.put(sleeps.BASELINE, "2 uitests/src/main/kotlin/B.kt\n")
        self.assertIn("--update", sleeps.faults(self.root)[0])

    def test_a_click_at_a_place_is_a_fault(self):
        self.put("uitests/src/main/kotlin/B.kt", "device.click(5, device.displayHeight / 2)\ncard.click()\n")
        self.assertEqual(len(sleeps.faults(self.root)), 1)


if __name__ == "__main__":
    unittest.main()
