"""scripts/lib/profile_drives.py: every finished step of drives.tsv has its drive in the Baseline Profile."""
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
from profile_drives import judge  # noqa: E402

TABLE = "# kind\tdrive\tstep\nstart\tlaunch\tF5.4\nstart\tlastTab\tP3-14\nuse\tgallery\tP3-22\n"
STEPS = "words\n**Steps done:** F5.3, F5.4, 7.0a, P3-2.\nmore F5.9\n"
LAUNCH = "    @Test fun launch() = recorded { }\n"


class ProfileDrives(unittest.TestCase):
    def test_a_finished_step_runs_and_a_later_one_waits(self):
        self.assertEqual(judge(TABLE, LAUNCH, STEPS), ([("start", "launch")], []))

    def test_a_finished_step_without_its_drive_is_named(self):
        _, wrong = judge(TABLE, LAUNCH, STEPS.replace("P3-2.", "P3-22."))
        self.assertEqual(wrong, ["P3-22 is done, and Drives.kt has no `gallery`"])

    def test_the_last_step_of_the_line_counts(self):
        self.assertEqual(judge(TABLE, "", "**Steps done:** F5.3, F5.4.")[1], ["F5.4 is done, and Drives.kt has no `launch`"])

    def test_a_drive_may_come_before_its_step_is_called_done(self):
        self.assertEqual(judge(TABLE, LAUNCH + "    @Test fun gallery() = 1\n", STEPS), ([("start", "launch"), ("use", "gallery")], []))

    def test_a_drive_that_no_line_names_is_wrong(self):
        self.assertEqual(judge(TABLE, LAUNCH + "    @Test fun other() = 1\n", STEPS)[1], ["Drives.kt has `other`, and drives.tsv does not"])

    def test_without_the_plan_what_is_there_runs(self):
        self.assertEqual(judge(TABLE, LAUNCH, None), ([("start", "launch")], []))
        self.assertEqual(judge(TABLE, LAUNCH + "    @Test fun other() = 1\n", None)[1], ["Drives.kt has `other`, and drives.tsv does not"])


if __name__ == "__main__":
    unittest.main()
