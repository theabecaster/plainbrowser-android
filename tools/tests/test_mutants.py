"""scripts/lib/mutants.py: which failed tests count as having noticed a broken rule."""
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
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

    def test_a_file_without_tests_is_refused(self):
        breaks = [("a rule", "Rule.kt", "a", "b")]
        self.assertEqual(mutants.main("none", breaks, {}, "core/shared"), 1)
        self.assertEqual(mutants.main("none", breaks, {"Rule.kt": ["NoSuchTests"]}, "core/shared"), 1)


if __name__ == "__main__":
    unittest.main()
