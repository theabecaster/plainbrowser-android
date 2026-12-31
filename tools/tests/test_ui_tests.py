"""tools/parity/ui-tests.py: the iOS UI tests as a list, and our UI tests and plans against it."""
import json
import unittest

from parity_case import ROOT, ParityCase

PROJECT = '''targets:
  PlainUITests:
    type: bundle.ui-testing
    sources:
      - path: PlainUITests
        excludes:
          - "*.xctestplan"
          - Info.plist
      # A note.
      - path: Localization/Localizable.xcstrings
    dependencies:
      - target: Plain
schemes:
  Plain:
'''
SWIFT = '''import XCTest
final class TabsTests: XCTestCase {
    override func setUp() { }
    func testOpen() throws { let s = "func testNo() {}" }
    @MainActor func testClose() async throws {
        func testInner() {}
    }
    func testHelper(_ app: XCUIApplication) {}
    func testVoid() -> Void {}
    func testUnit() async throws -> () {}
    private func helper() {}
    #if DEBUG
    func testDebug() { if x { ready() } }
    func testPrepared() throws { try prepare() }
    #endif
    private func prepare() throws { try XCTSkipUnless(ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] == "1", "x") }
}
extension TabsTests { func testMore() {} }
protocol Steps: XCTestCase {}
extension Steps { func audit() throws { try XCTSkipUnless(ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] == "1", "x") } }
final class Child: XCTestCase, Steps { func testOwn() throws { try audit() } }
final class SheetTests: XCTestCase {
    func testCaptureSheet() throws {
        try XCTSkipUnless(ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] == "1", "capture runs on request only")
    }
    func testMore() throws {
        if ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] == "1" { pause(2) }
    }
}
final class WalkTests: XCTestCase {
    override func setUpWithError() throws {
        let environment = ProcessInfo.processInfo.environment
        if wide { throw XCTSkip("the phone only") }
        try XCTSkipUnless(environment["PLAIN_CAPTURE"] == "1", "capture runs on request only")
    }
    func testWalk() {}
}
'''


def plan(**target):
    return json.dumps({"testTargets": [{**target, "target": {"name": "PlainUITests"}}, {"target": {"name": "PlainTests"}}], "version": 1})


class UITests(ParityCase):
    tool, output = "ui-tests.py", "ui-tests.json"
    FILE = "PlainUITests/Features/TabsTests.swift"

    def setUp(self):
        super().setUp()
        self.put(self.ios, "project.yml", PROJECT)
        self.put(self.ios, self.FILE, SWIFT)
        self.put(self.ios, "PlainUITests/Check.xctestplan", plan(selectedTests=["TabsTests/testOpen()", "WalkTests"]))
        self.put(self.ios, "PlainUITests/Smoke.xctestplan", plan(skippedTests=["TabsTests"]))

    def test_the_list(self):
        made = self.write()
        tests = made["tests"]
        self.assertEqual(sorted(tests), ["Child/testOwn", "SheetTests/testCaptureSheet", "SheetTests/testMore", "TabsTests/testClose", "TabsTests/testDebug", "TabsTests/testMore", "TabsTests/testOpen",
                                         "TabsTests/testPrepared", "TabsTests/testUnit", "TabsTests/testVoid", "WalkTests/testWalk"])
        self.assertEqual(made["count"], 11)
        self.assertEqual(tests["TabsTests/testOpen"], {"file": "Features/TabsTests.swift", "kind": "behavior", "plans": ["Check"]})
        self.assertEqual(tests["Child/testOwn"]["plans"], ["Smoke"])
        self.assertEqual({name for name, test in tests.items() if test["kind"] == "capture"}, {"SheetTests/testCaptureSheet", "WalkTests/testWalk", "TabsTests/testPrepared", "Child/testOwn"})
        self.assertEqual({name for name, test in tests.items() if test.get("only in") == "DEBUG"}, {"TabsTests/testDebug", "TabsTests/testPrepared"})
        self.assertEqual(tests["WalkTests/testWalk"]["plans"], ["Check", "Smoke"])
        self.assertEqual(made["plans with the hosted tests"], ["Check", "Smoke"])

    def test_unknown_forms_stop_it(self):
        for text in ("struct Loose { func testA() {} }", "protocol Loud: XCTestCase {}\nextension Loud { func testA() {} }", "import Testing\n@Test func opens() {}",
                     "final class Generic<T>: XCTestCase { func testA() {} }", "extension TabsTests { func testOpen() {} }",
                     "final class Many: XCTestCase { private func testA() {} }", "final class Many: XCTestCase { static func testA() {} }",
                     "final class Many: XCTestCase { func testA<T>() {} }", "final class Many: XCTestCase { func testA() { \"open }\n }",
                     "final class TabsTests: XCTestCase { }", "final class Many: XCTestCase { func testValue() -> Int { 3 } }",
                     "class Parent: XCTestCase { }\nfinal class Many: Parent { func testA() {} }",
                     "final class Many: XCTestCase {\n#if A\n#else\nfunc testA() {}\n#endif\n}",
                     'final class Many: XCTestCase { func testA() { try XCTSkipUnless(a || environment["PLAIN_CAPTURE"] == "1", "x") } }'):
            with self.subTest(text):
                self.put(self.ios, "PlainUITests/More.swift", text + "\n")
                self.refuses("More.swift")

    GATE = 'try XCTSkipUnless(ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] == "1", "x")'

    def test_a_capture_that_is_not_certain_stops_it(self):
        helper = "\nprivate func ready() throws { %s }" % self.GATE
        self.put(self.ios, "PlainUITests/More.swift", "final class Many: XCTestCase { func testA() throws { helper() }\nfunc testValue() { try? go() }\nfunc go() {} }\n")
        self.write()
        for body in ("func testA() throws { if wide { return }\n%s }" % self.GATE, "func testA() throws { if wide { %s } }" % self.GATE,
                     "func testA() throws { guard wide else { return }\ntry ready() }" + helper, "func testA() throws { if wide { try ready() } }" + helper,
                     "func testA() { try? ready() }" + helper, "func testA() throws { let a = wide ? try ready() : 1 }" + helper,
                     "func testA() throws { %s }" % self.GATE.replace("try ", "try? "),
                     "func testA() throws { try ready(1) }\nprivate func ready(_ a: Int) {}" + helper,
                     'func testA() throws { guard ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] == "1" else { return } }',
                     'func testA() throws { let on = ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] == "1" }',
                     'func testA() throws { if ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] == "1" { throw XCTSkip() } }',
                     'func testA() throws { try XCTSkipIf(ProcessInfo.processInfo.environment["PLAIN_CAPTURE"] != "1") }'):
            with self.subTest(body):
                self.put(self.ios, "PlainUITests/More.swift", "final class Many: XCTestCase {\n%s\n}\n" % body)
                self.refuses("More.swift:")
        self.put(self.ios, "PlainUITests/More.swift", "func free() throws { %s }\n" % self.GATE)
        self.refuses("More.swift:")

    def test_a_helper_with_two_forms_of_which_one_skips_stops_it(self):
        go = "private func go() throws -> Int { %s\nreturn 1 }\n" % self.GATE
        other = "private func go(_ a: Int) -> Int { a }\n"
        many = lambda body, helpers: self.put(self.ios, "PlainUITests/More.swift", "final class Many: XCTestCase { func testA() throws { %s }\n%s}\n" % (body, helpers))
        many("let a = try self.go()", go)
        self.assertEqual(self.write()["tests"]["Many/testA"]["kind"], "capture")
        many("let a = go(1)", other)
        self.assertEqual(self.write()["tests"]["Many/testA"]["kind"], "behavior")
        for body in ("let a = go(1)", "let a = try go(1)", "let a = try self.go()"):
            with self.subTest(body):
                many(body, go + other)
                self.refuses("More.swift:1: ")

    def test_a_skip_under_a_condition_of_the_compiler_stops_it(self):
        helper = "\nprivate func ready() throws { %s }" % self.GATE
        for inside in (self.GATE, "try ready()", "let a = try ready()"):
            for body in ("#if DEBUG\n%s\n#endif", "#if DEBUG\n#else\n%s\n#endif", "#if A\n#if B\n#endif\n%s\n#endif", "#if A\n#elseif B\n%s\n#endif"):
                for place in ("func testA() throws {\n%s\n}", "override func setUpWithError() throws {\n%s\n}\nfunc testA() {}"):
                    with self.subTest(place % body % inside):
                        self.put(self.ios, "PlainUITests/More.swift", "final class Many: XCTestCase {\n%s\n%s\n}\n" % (place % body % inside, helper))
                        self.refuses("More.swift:")
        self.put(self.ios, "PlainUITests/More.swift", "final class Many: XCTestCase {\nfunc testA() throws {\n#if A\nx()\n#endif\ntry ready()\n}%s\n}\n" % helper)
        self.assertEqual(self.write()["tests"]["Many/testA"]["kind"], "capture")

    def test_a_plan_that_names_no_test_or_has_a_new_key_stops_it(self):
        for text in (plan(selectedTests=["TabsTests/testGone()"]), plan(selectedTests=["Gone"]), plan(selectedTests=["TabsTests/testOpen"]),
                     plan(selectedTags=["x"]), "{", json.dumps({"testTargets": [{"target": {"name": "Other"}}]})):
            with self.subTest(text):
                self.put(self.ios, "PlainUITests/Check.xctestplan", text)
                self.refuses("Check.xctestplan")

    def test_a_new_folder_of_tests_stops_it(self):
        self.put(self.ios, "project.yml", PROJECT.replace("    dependencies:", "      - path: MoreUITests\n    dependencies:"))
        self.refuses("project.yml")

    PLACE = "uitests/src/main/kotlin/TabsTests.kt"
    KOTLIN = 'class TabsTests {\n    @Test\n    fun testOpen() {}\n    @Test fun testClose() = run { }\n    fun helper() {}\n}\n'

    def android(self, kotlin=None, check="TabsTests/testOpen\n", only=None):
        self.put(self.root, self.PLACE, kotlin or self.KOTLIN)
        self.put(self.root, "uitests/plans/Check.txt", "# The Check plan\n\n" + check)
        self.put(self.root, "parity/ui-tests-overrides.json", json.dumps({"Android only": only or {}, "plans": {}}))

    def test_ours_keep_the_ios_names(self):
        self.write()
        self.passes("F4.2")
        self.android()
        self.passes("2 of 11")
        for old, new in (("@Test\n", "@org.junit.Test\n"), ("@Test\n", "@Test(timeout = 5)\n")):
            self.android(self.KOTLIN.replace(old, new, 1))
            self.passes("2 of 11")
        for old, new in (("@Test\n", "@Ignore @Test\n"), ("@Test\n", '@Ignore ("x") @Test\n'), ("@Test\n", '@Ignore /* why */ ("x")\n@Test\n'),
                         ("@Test\n", '@Ignore\n("x")\n@Test\n'), ("@Test\n", '@Test (timeout = 5) @Ignore ("x")\n'), ("@Test\n", '@Test\n    @org.junit.Ignore("x")\n')):
            self.android(self.KOTLIN.replace(old, new, 1))
            self.passes("1 of 11")
        self.android('@file:Suppress("x")\npackage dev.x\n\nimport org.junit.Test\n\nprivate val app = make { 3 }\n\n/** Tabs. */\n@RunWith(Runner::class)\n'
                     + self.KOTLIN + "private fun make() = 3\n")
        self.passes("2 of 11")
        for mark in ("@Ignore\n", '@Ignore ("x")\n'):
            self.android(mark + self.KOTLIN)
            self.passes("0 of 11")
        for text in ("import org.junit.Test as Check\n" + self.KOTLIN, self.KOTLIN.replace("@Test\n", "@[Test Slow]\n"), "class Outer { inner %s }" % self.KOTLIN,
                     self.KOTLIN.replace("class", "abstract class"), self.KOTLIN.replace("@Test\n", "@Test private\n"),
                     self.KOTLIN.replace("@Test\n", "@get:Test\n"),
                     self.KOTLIN.replace("@Test\n", "@Ignore @Slow<Int> @Test\n")):
            self.android(text)
            self.fails("TabsTests.kt:")
        self.android(self.KOTLIN.replace("testOpen", "testOpens"))
        self.fails("TabsTests/testOpens")
        self.android(self.KOTLIN.replace("fun helper", "@Test fun testFold"))
        self.fails("TabsTests/testFold")
        self.android(self.KOTLIN.replace("fun helper", "@Test fun testFold"), only={"TabsTests/testFold": "Only Android folds this way."})
        self.passes()

    def test_our_plans_hold_what_the_ios_plans_hold(self):
        self.write()
        self.android(check="TabsTests/testOpen\nTabsTests/testClose\n")
        self.fails("Check", "TabsTests/testClose")
        self.android(check="# nothing\n")
        self.fails("Check", "TabsTests/testOpen")
        self.android(check="TabsTests/testGone\n")
        self.fails("TabsTests/testGone")

    def test_a_plan_with_a_test_of_ours_must_be_there(self):
        self.write()
        self.android()
        (self.root / "uitests/plans/Check.txt").unlink()
        self.fails("Check.txt")
        self.android(self.KOTLIN.replace("testOpen", "testMore").replace("testClose", "testDebug"), check="# none of ours yet\n")
        (self.root / "uitests/plans/Check.txt").unlink()
        self.passes("2 of 11")

    def test_the_pin_has_1528(self):
        made = json.loads((ROOT / "contract/generated/ui-tests.json").read_text())
        self.assertEqual((made["count"], len(made["tests"])), (1528, 1528))
        plans = {plan: sum(plan in test["plans"] for test in made["tests"].values()) for plan in ("Perf", "Proofs")}
        self.assertEqual(plans, {"Perf": 24, "Proofs": 11})


if __name__ == "__main__":
    unittest.main()
