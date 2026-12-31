"""scripts/lib/matrix.py: the rows of the screen matrix, and how its sheets are laid out."""
import re
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import matrix  # noqa: E402
from papers import SKIPPED, papers_of  # noqa: E402

PAPERS = papers_of(ROOT)

TABLE = (ROOT / "scripts/lib/matrix-rows.tsv").read_text(encoding="utf-8")
GOOD = "phone\tquick\tphone:37.2\t1080x2424\t420\t-\t-\tsize=measured density=measured\t-"


class Rows(unittest.TestCase):
    def test_the_table_is_whole(self):
        rows = {row.name: row for row in matrix.read(TABLE)}
        self.assertEqual((360, 792), rows["oneplus"].window)
        self.assertEqual("LineageOS", rows["oneplus"].trust["density"])
        self.assertEqual((320, 704), rows["oneplus-large"].window)
        self.assertEqual("inferred", rows["oneplus-large"].trust["density"])
        self.assertEqual((411, 923), rows["phone"].window)
        self.assertEqual((923, 411), rows["phone-land"].window)
        self.assertEqual((852, 883), rows["fold-inner"].window)
        self.assertIn("oneplus", [row.name for row in matrix.pick(list(rows.values()), "quick")])
        self.assertFalse([row.name for row in rows.values() if row.run == "quick" and row.waits])

    @unittest.skipUnless(PAPERS, SKIPPED)
    def test_the_plan_names_every_row(self):
        plan = (PAPERS / "docs/plan/01-platform-architecture.md").read_text(encoding="utf-8").partition("### 2.12 ")[2].partition("### 2.13 ")[0]
        named = {name for line in plan.splitlines() if line.startswith("| `") for name in re.findall(r"`([a-z0-9-]+)`", line.split("|")[1])}
        self.assertEqual(named, {row.name for row in matrix.read(TABLE)})

    def test_a_wrong_row_is_named(self):
        self.assertEqual(1, len(matrix.read(GOOD)))
        for wrong in (
            GOOD + "\n" + GOOD,
            GOOD.replace("quick", "often"),
            GOOD.replace("quick", "waits: "),
            GOOD.replace("1080x2424", "1080"),
            GOOD.replace("\t420\t", "\t0\t"),
            GOOD.replace("420\t-\t-", "420\t-\tbright"),
            GOOD.replace("420\t-\t-", "420\t-\tfont=1.3,font=2.0"),
            GOOD.replace("420\t-\t-", "420\t112\t-"),
            GOOD.replace("density=measured", "density=heard"),
            GOOD.replace(" density=measured", ""),
            GOOD + "\tmore",
        ):
            with self.assertRaisesRegex(ValueError, r"matrix-rows\.tsv, line \d", msg=wrong):
                matrix.read(wrong)

    def test_an_unknown_name_stops_the_run(self):
        rows = matrix.read(GOOD)
        self.assertEqual(rows, matrix.pick(rows, "phone"))
        with self.assertRaisesRegex(ValueError, "no such row: phoen"):
            matrix.pick(rows, "phone,phoen")

    def test_a_language_is_added_once(self):
        row = matrix.read(GOOD)[0]
        self.assertEqual(("lang=es",), matrix.spoken(row, "es").settings)
        self.assertEqual(("lang=ar",), matrix.spoken(row._replace(settings=("lang=ar",)), "es").settings)


class Sheets(unittest.TestCase):
    def test_what_is_not_certain_stands_over_the_picture(self):
        rows = {row.name: row for row in matrix.read(TABLE)}
        self.assertEqual("1440 x 3168 px, density: LineageOS, corner: LineageOS", matrix.label(rows["oneplus"], (1440, 3168))[2])
        self.assertIn("Plain has no Arabic", matrix.label(rows["phone-ar"], (1080, 2424))[1])

    def test_the_fold_turns_with_the_book(self):
        rows = {row.name: row for row in matrix.read(TABLE)}
        self.assertEqual((426, 0, 426, 883), matrix.fold(rows["fold-inner-book"]))
        self.assertEqual((0, 426, 883, 426), matrix.fold(rows["fold-inner-tabletop"]))

    def test_the_lines_of_a_sheet(self):
        self.assertEqual([[0, 1], [2]], matrix.lines_of([400, 500, 200], limit=1000, gap=20))
        self.assertEqual([[0], [1], [2]], matrix.lines_of([100, 3000, 100], limit=1000, gap=20))
        self.assertEqual([[0, 1]], matrix.lines_of([490, 490], limit=1000, gap=20))


if __name__ == "__main__":
    unittest.main()
