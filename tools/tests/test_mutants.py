"""scripts/lib/mutants.py: which failed tests count as having noticed a broken rule. scripts/lib/mutant_rows.py: whether each break has its line."""
import runpy
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import mutant_rows  # noqa: E402
import mutants  # noqa: E402

REPORT = """<testsuite><testcase name="good()" classname="com.a.RuleTests"/>
<testcase name="wrong()" classname="com.a.RuleTests"><failure message="expected" type="org.opentest4j.AssertionFailedError">x</failure></testcase>
<testcase name="plain()" classname="com.a.RuleTests"><failure type="java.lang.AssertionError">x</failure></testcase>
<testcase name="threw()" classname="com.a.RuleTests"><failure type="java.lang.IllegalStateException">x</failure></testcase>
<testcase name="slow()" classname="com.a.RuleTests"><failure message="it never happened ==> expected: true" type="org.opentest4j.AssertionFailedError">x</failure></testcase>
<testcase name="stuck()" classname="com.a.RuleTests"><failure message="stuck() timed out" type="java.util.concurrent.TimeoutException">x</failure></testcase>
<testcase name="far()" classname="com.a.OtherTests"><failure type="org.opentest4j.AssertionFailedError">x</failure></testcase></testsuite>"""


class Mutants(unittest.TestCase):
    def test_an_assertion_of_the_rules_own_tests_counts_and_a_wait_is_marked(self):
        count, failed = mutants.read([REPORT])
        self.assertEqual(count, 7)
        counts, others = mutants.split(failed, {"RuleTests"})
        self.assertEqual(counts, ["RuleTests.wrong", "RuleTests.plain", "RuleTests.slow (only a wait ended)", "RuleTests.stuck (only a wait ended)"])
        self.assertEqual(others, ["RuleTests.threw threw", "OtherTests.far"])

    def test_all_that_gradle_said_is_kept_where_no_test_ran(self):
        out = subprocess.CompletedProcess([], 1, "e: a line\n", "why\n" + "at x\n" * 200)
        with tempfile.TemporaryDirectory() as folder:
            path = mutants.keep(Path(folder, "test/mutants"), "state: the file's place/storage", out)
            self.assertEqual(path.name, "state-the-file-s-place-storage.txt")
            self.assertEqual(path.read_text(), "state: the file's place/storage\nexit 1\n\n" + out.stdout + "\n" + out.stderr)

    def test_a_file_without_tests_is_refused(self):
        breaks = [("a rule", "Rule.kt", "a", "b")]
        self.assertEqual(mutants.main("none", breaks, {}, "core/shared"), 1)
        self.assertEqual(mutants.main("none", breaks, {"Rule.kt": ["NoSuchTests"]}, "core/shared"), 1)

    def test_words_that_choose_no_break_are_refused_before_anything_runs(self):
        breaks = [("a rule", "Rule.kt", "a", "b"), ("another", "Rule.kt", "c", "d")]
        self.assertEqual(mutants.pick(breaks, []), breaks)
        self.assertEqual(mutants.pick(breaks, ["rule", "nothing"]), breaks[:1])
        for words in (["--help"], ["rule", "--help"], ["nothing"]):
            with self.assertRaises(SystemExit) as end:
                mutants.pick(breaks, words)
            self.assertIn(words[-1], end.exception.code)

    def test_no_script_starts_anything_for_an_argument_that_it_does_not_know(self):
        """Each script as it is, with a stand-in for what starts a program or copies the tree."""
        def refuse(*words, **_):
            raise AssertionError(f"starts {words[0]}")
        for script in sorted((ROOT / "scripts").glob("*-mutants.py")):
            for words in (["--help"], *([[part, "--help"] for part in {"perf": ["scripts", "trace"], "traffic": ["map", "session"], "messages-store": ["--walk"], "sheet-parts": ["compose"]}.get(script.name.removesuffix("-mutants.py"), [])])):
                with self.subTest(script.name, words=words), mock.patch("subprocess.run", refuse), mock.patch("shutil.copytree", refuse), mock.patch("shutil.rmtree", refuse), \
                        mock.patch.object(sys, "argv", [str(script), *words]), self.assertRaises(SystemExit) as end:
                    runpy.run_path(str(script), run_name="__main__")
                self.assertTrue(end.exception.code)


SCRIPT = '''import sys
import mutants
sys.exit(mutants.main("a", [("a rule", "Rule.kt", "old", "new")], {}, "core/shared"))
'''


class Rows(unittest.TestCase):
    def test_each_row_names_a_line_that_is_there_once(self):
        self.assertEqual(mutant_rows.faults(), [])

    def test_a_line_that_is_gone_or_there_twice_is_a_fault(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            script, file = root / "scripts/a-mutants.py", root / mutants.package("core/shared") / "Rule.kt"
            for path in (script, file):
                path.parent.mkdir(parents=True)
            script.write_text(SCRIPT)
            said = "a-mutants.py: a rule: "
            name = file.relative_to(root)
            self.assertEqual(mutant_rows.faults(root), [f"{said}{name} is not there"])
            for text, faults in (("old", []), ("new", [f"{said}its line is in {name} 0 times"]), ("old old", [f"{said}its line is in {name} 2 times"])):
                file.write_text(text)
                self.assertEqual(mutant_rows.faults(root), faults)

    def test_a_script_that_hands_nothing_over_is_a_fault(self):
        with tempfile.TemporaryDirectory() as folder:
            script = Path(folder, "scripts/a-mutants.py")
            script.parent.mkdir()
            script.write_text("")
            self.assertEqual(mutant_rows.faults(Path(folder)), ["a-mutants.py has no rows"])
            script.write_text("import subprocess\nsubprocess.run(['true'])\n")
            with self.assertRaises(RuntimeError):
                mutant_rows.faults(Path(folder))


if __name__ == "__main__":
    unittest.main()
