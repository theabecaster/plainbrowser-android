#!/usr/bin/env python3
"""scripts/lib/select_tests.py: which tests a change selects, on a small repo of its own."""
import json
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import select_tests as picks  # noqa: E402

GRAPH = {
    ":core:browser-core": {"dir": "core/browser-core", "kind": "jvm", "uses": []},
    ":core:http": {"dir": "core/http", "kind": "jvm", "uses": [":core:browser-core"]},
    ":platform:android": {"dir": "platform/android", "kind": "android", "uses": [":core:browser-core"]},
    ":ui:shell": {"dir": "ui/shell", "kind": "android", "uses": [":platform:android"]},
    ":app": {"dir": "app", "kind": "app", "uses": [":ui:shell", ":core:http"]},
    ":uitests": {"dir": "uitests", "kind": "test", "uses": [":app"]},
}
FILES = {
    "gradle/module-graph.json": json.dumps(GRAPH),
    "core/browser-core/build.gradle.kts": 'tasks.test { inputs.files(fileTree(rootDir.resolve("contract/vectors/browser"))) }',
    "core/browser-core/src/test/kotlin/A.kt": "", "core/http/src/test/kotlin/A.kt": "", "app/src/testDebug/kotlin/A.kt": "",
    "platform/android/src/androidTest/kotlin/A.kt": "",
    "ui/shell/src/main/kotlin/Tabs.kt": "", "ui/shell/src/main/kotlin/Other.kt": "",
    "uitests/src/main/kotlin/TabsTests.kt": "import org.junit.Test\nclass TabsTests {\n    @Test fun testA() {}\n    @Test fun testB() {}\n}\n",
    "uitests/src/main/kotlin/PaneTests.kt": "import org.junit.Test\nclass PaneTests {\n    @Test fun testWide() {}\n}\n",
    "uitests/src/main/kotlin/IsolatedApp.kt": "class IsolatedApp",
    "uitests/features.json": json.dumps({"features": {"tabs": {"about": "", "paths": ["ui/shell/src/main/**/Tabs.kt"], "classes": ["TabsTests", "PaneTests"]}}}),
    "uitests/plans/Check.txt": "# the plan\nTabsTests/testA\n", "uitests/plans/Wide.txt": "PaneTests\n", "uitests/plans/Smoke.txt": "TabsTests\n",
    "uitests/plans/Perf.txt": "", "uitests/plans/Proofs.txt": "", "uitests/android-15.txt": "TabsTests/testB\n",
    "uitests/plans/suites.tsv": "Lifecycle\tTabsTests/testB\tF4.2\ton\nLifecycle\tDownloadTests/testC\tC9.1\twaits\n",
    "uitests/quarantine.txt": "",
    "papers/docs/plan/06-delivery-roadmap.md": "| F4.2 | Tests | x |\n| C9.1 | Downloads | x |\n",
}


class RepoCase(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        for path, text in FILES.items():
            self.write(path, text)

    def write(self, path, text):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text)

    def repo(self):
        repo = picks.Repo(self.root)
        repo.papers = self.root / "papers"
        repo.git = lambda *_: "\n".join(file.relative_to(self.root).as_posix() for file in self.root.rglob("*") if file.is_file())
        return repo

    def pick(self, *files, tier=1, wide=False, head=False):
        return picks.select(self.repo(), tier, list(files), wide, head)


class SelectCase(RepoCase):
    def test_a_module_selects_itself_and_what_uses_it(self):
        plan = self.pick("core/http/src/main/kotlin/A.kt")
        self.assertEqual(plan["jvm"], [":app:testDevFullDebugUnitTest", ":core:http:test"])
        self.assertEqual((plan["phone"], plan["ui"]), ([], []))

    def test_the_lowest_module_selects_all_that_reach_it(self):
        plan = self.pick("core/browser-core/src/main/kotlin/A.kt")
        self.assertEqual(plan["jvm"], [":app:testDevFullDebugUnitTest", ":core:browser-core:test", ":core:http:test"])
        self.assertEqual(plan["phone"], [":platform:android:connectedDebugAndroidTest"])

    def test_a_module_test_selects_its_module_alone(self):
        self.assertEqual(self.pick("core/browser-core/src/test/kotlin/A.kt")["jvm"], [":core:browser-core:test"])

    def test_contract_files_select_who_reads_them(self):
        plan = self.pick("contract/vectors/browser/hosts.json")
        self.assertEqual((plan["jvm"], plan["ui"]), ([":core:browser-core:test"], []))

    def test_docs_and_scripts_select_nothing(self):
        plan = self.pick("docs/testing.md", "scripts/check.sh", "tools/tests/test_x.py")
        self.assertEqual((plan["jvm"], plan["phone"], plan["ui"]), ([], [], []))

    def test_a_feature_selects_its_classes_and_the_wide_ones_only_when_asked(self):
        plan = self.pick("ui/shell/src/main/kotlin/Tabs.kt")
        self.assertEqual([(run["profiles"], run["only"]) for run in plan["ui"]], [(["phone:37.2"], ["TabsTests"])])
        self.assertTrue(any(line.startswith("not run: 1 Wide") for line in plan["what"]))
        wide = self.pick("ui/shell/src/main/kotlin/Tabs.kt", wide=True)["ui"][1]
        self.assertEqual((wide["profiles"], wide["posture"], wide["only"]), (["fold:37.2"], "open", ["PaneTests"]))

    def test_ui_code_that_no_feature_claims_selects_the_check_plan(self):
        for file in ("ui/shell/src/main/kotlin/Other.kt", "app/src/main/AndroidManifest.xml", "uitests/src/main/kotlin/IsolatedApp.kt", "uitests/plans/Check.txt"):
            self.assertEqual(self.pick(file)["ui"][0]["only"], ["TabsTests/testA"], file)

    def test_a_ui_test_file_selects_its_own_classes(self):
        plan = self.pick("uitests/src/main/kotlin/TabsTests.kt")
        self.assertEqual((plan["jvm"], plan["ui"][0]["only"]), ([], ["TabsTests"]))

    def test_what_every_module_is_built_with_selects_every_module(self):
        plan = self.pick("gradle/libs.versions.toml")
        self.assertEqual(len(plan["jvm"]), 3)
        self.assertEqual(plan["ui"][0]["only"], ["TabsTests/testA"])

    def test_a_file_nobody_claims_selects_the_check_plan(self):
        self.assertEqual(self.pick("something/new.txt")["ui"][0]["only"], ["TabsTests/testA"])

    def test_tier_2(self):
        plan = self.pick(tier=2)
        self.assertEqual(len(plan["jvm"]), 3)
        self.assertEqual([(run["profiles"], run["only"], run.get("posture")) for run in plan["ui"]],
                         [(["phone:37.2", "phone:35"], ["TabsTests/testA", "TabsTests/testB"], None), (["fold:37.2"], ["TabsTests/testA"], "closed")])
        self.assertEqual(self.pick("ui/shell/src/main/kotlin/Tabs.kt", tier=2)["ui"][-1]["only"], ["PaneTests"])

    def test_a_class_stands_for_its_tests(self):
        self.write("uitests/plans/Check.txt", "TabsTests\n")
        self.assertEqual(self.pick(tier=2)["ui"][0]["only"], ["TabsTests"])

    def test_tier_3_runs_everything_quarantined_tests_too_and_names_what_waits(self):
        self.write("uitests/quarantine.txt", "TabsTests/testA   # 2026-12-27 slow; tests\n")
        self.assertEqual(self.pick(tier=2)["quarantined"], ["TabsTests/testA"])
        plan = self.pick(tier=3)
        self.assertEqual((plan["quarantined"], plan["waits"]), ([], ["DownloadTests/testC"]))
        self.assertEqual([(run["profiles"], run["only"]) for run in plan["ui"]], [
            (["phone:37.2", "phone:35"], ["TabsTests"]), (["fold:37.2"], ["TabsTests"]), (["fold:37.2"], ["PaneTests"]), (["tablet:37.2"], ["PaneTests"]),
            (["phone:37.2"], ["TabsTests/testA"])])
        self.assertTrue(plan["ui"][-1]["dropActivities"])

    def test_the_tests_of_the_measured_build_run_apart(self):
        self.write("uitests/src/main/kotlin/DoorTests.kt", "import org.junit.Test\n@Measured\nclass DoorTests {\n    @Test fun testDoor() {}\n}\n")
        for files, tier in (["uitests/src/main/kotlin/DoorTests.kt"], 1), ([], 2), ([], 3):
            runs = self.pick(*files, tier=tier)["ui"]
            self.assertEqual([run["only"] for run in runs if run.get("measured")], [["DoorTests"]], tier)
            self.assertFalse(any("DoorTests" in run["only"] for run in runs if not run.get("measured")), tier)

    def test_a_class_that_opens_a_page_stays_off_phone_35(self):
        self.write("uitests/src/main/kotlin/PoolTests.kt", "import org.junit.Test\n@OpensPages\nclass PoolTests {\n    @Test fun testPage() {}\n}\n")
        self.write("uitests/plans/suites.tsv", FILES["uitests/plans/suites.tsv"] + "Pool\tPoolTests/testPage\tF4.2\ton\n")
        for tier, page, others in (2, "PoolTests/testPage", ["TabsTests/testA", "TabsTests/testB"]), (3, "PoolTests", ["TabsTests"]):
            plan = self.pick(tier=tier)
            self.assertEqual([(run["profiles"], run["only"]) for run in plan["ui"][:2]], [(["phone:37.2"], sorted([page, *others])), (["phone:35"], others)])
            self.assertIn(f"not on phone 35, where no page opens: {page}", plan["what"])
        self.assertEqual([(run["profiles"], run["only"]) for run in self.pick("uitests/src/main/kotlin/PoolTests.kt")["ui"]], [(["phone:37.2"], ["PoolTests"])])

    def test_the_cases_of_the_pool_stay_off_phone_35(self):
        """The real classes: a mark that is lost would send them there."""
        self.assertIn("EnginePoolTests", picks.Repo(ROOT).opens_pages)

    def test_what_the_measured_build_is_made_of_selects_its_tests(self):
        """The real map: benchmark's own argument policy once went by with the debug tests alone."""
        main = "core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/"
        for file in ("app/src/benchmark/kotlin/com/plainbrowser/app/BuildHooks.kt", "app/src/measure/kotlin/com/plainbrowser/app/TestLaunch.kt", main + "LaunchOptions.kt", main + "TestIsolation.kt"):
            runs = picks.select(picks.Repo(ROOT), 1, [file])["ui"]
            self.assertEqual([run["only"] for run in runs if run.get("measured")], [["MeasuredLaunchTests"]], file)

    def test_a_file_of_the_contract_selects_its_readers_alone(self):
        main = "contract/generated/"            # English.kt of :core:browser-core names it; no build file does
        found = picks.select(picks.Repo(ROOT), 1, [main + "strings.json"])
        self.assertIn(":core:browser-core:test", found["jvm"])
        found = picks.select(picks.Repo(ROOT), 1, ["contract-android/opened-by-ios.json"])
        self.assertEqual((found["jvm"], found["ui"]), ([], []))

    def test_a_lint_that_passes(self):
        self.assertEqual(picks.lint(self.repo()), [])

    def test_a_case_that_a_module_checks(self):
        """A row may name a module's own test, by its words; tiers 1 and 2 leave it to the modules."""
        self.write("platform/android/src/test/kotlin/AcceptTests.kt", "class AcceptTests {\n    @Test fun `each answer (all)`() {}\n    @Test fun plain() {}\n}\n")
        row = "Contract\tAcceptTests/%s\tF4.2\t%s\n"
        for case, state, fault in (("each answer (all)", "on", False), ("plain", "on", False), ("each answer", "on", True), ("each answer", "waits", False)):
            with self.subTest(case=case, state=state):
                self.write("uitests/plans/suites.tsv", row % (case, state))
                self.assertEqual(any("no such test" in one for one in picks.lint(self.repo())), fault)
        self.write("uitests/plans/suites.tsv", row % ("plain", "on"))
        for run in self.pick("ui/shell/src/main/kotlin/Tabs.kt", tier=2)["ui"]:
            self.assertNotIn("AcceptTests/plain", run["only"])

    def test_a_case_of_a_worktree_does_not_count(self):
        """A worktree and the build output lie in the folder too. Their tests are not the ones of this tree."""
        self.write("uitests/plans/suites.tsv", "Contract\tAcceptTests/plain\tF4.2\ton\n")
        for place in (".claude/worktrees/lane/", "build/copy/"):
            self.write(place + "platform/android/src/test/kotlin/AcceptTests.kt", "class AcceptTests {\n    @Test fun plain() {}\n}\n")
        self.assertTrue(any("no such test" in one for one in picks.lint(self.repo())))

    def test_lint_faults(self):
        cases = [
            ("uitests/plans/Check.txt", "GoneTests\n", "no UI test class GoneTests"),
            ("uitests/plans/Check.txt", "TabsTests/testZ\n", "no test testZ in TabsTests"),
            ("uitests/features.json", json.dumps({"features": {"x": {"paths": ["gone/**"], "classes": []}}}), "gone/** matches no file"),
            ("uitests/android-15.txt", "TabsTests/testZ\n", "no test testZ in TabsTests"),
            ("uitests/quarantine.txt", "TabsTests/testA\n", "needs \"# <date>"),
            ("uitests/plans/suites.tsv", "Lifecycle\tTabsTests/testZ\tF4.2\ton\n", "is on, and there is no such test"),
            ("uitests/plans/suites.tsv", "Lifecycle\tGoneTests/testZ\tF4.2\ton\n", "is on, and there is no such test"),
            ("uitests/plans/suites.tsv", "Lifecycle\tTabsTests/testA\tZ9.9\twaits\n", "no step of the plan"),
            ("uitests/plans/suites.tsv", "Lifecycle\tTabsTests/testA\n", "expected in"),
            ("papers/docs/plan/06-delivery-roadmap.md", FILES["papers/docs/plan/06-delivery-roadmap.md"] + "**Steps done:** F4.2, C9.1.\n", "waits, though C9.1 is done"),
            ("uitests/plans/suites.tsv", "L\tTabsTests/testA\tF4.2\ton\n" * 2, "twice"),
        ]
        for path, text, fault in cases:
            with self.subTest(fault):
                self.write(path, text)
                self.assertTrue(any(fault in one for one in picks.lint(self.repo())), picks.lint(self.repo()))
                self.write(path, FILES[path])


class WithoutPapersCase(RepoCase):
    """The plan is not published (scripts/lib/papers.py): without it only what is asked of the plan is left out."""
    def lint(self, suites):
        self.write("uitests/plans/suites.tsv", suites)
        repo = self.repo()
        repo.papers = None
        return picks.lint(repo)

    def test_the_steps_of_the_plan_are_not_asked_for(self):
        self.assertEqual([], [one for one in self.lint("Lifecycle\tTabsTests/testA\tZ9.9\twaits\n") if "suites.tsv" in one])

    def test_all_else_is_as_ever(self):
        self.assertTrue(any("no such test" in one for one in self.lint("Lifecycle\tTabsTests/testZ\tF4.2\ton\n")))


class Android15Case(RepoCase):
    """A fault that only Android 15 has once reached dev: each lane whose change can bring one runs a small set there, once."""
    REACHES = ("app/src/main/kotlin/A.kt", "app/src/main/res/values/themes.xml", "ui/shell/src/main/kotlin/Tabs.kt", "ui/feature/sheets/src/main/kotlin/A.kt", "platform/android/src/main/kotlin/A.kt",
               "platform/android/other/src/main/kotlin/A.kt", "engine/web-webview/src/main/kotlin/A.kt", "gradle/libs.versions.toml", "app/src/debug/AndroidManifest.xml", "uitests/android-15.txt")
    OTHERS = ("core/http/src/main/kotlin/A.kt", "ui/shell/src/test/kotlin/A.kt", "uitests/src/main/kotlin/TabsTests.kt", "docs/testing.md")

    def on_15(self, *files, **how):
        plan = self.pick(*files, **how)
        return [run["only"] for run in plan["ui"] if run["profiles"] == ["phone:35"]], [run["scripts"] for run in plan["inside"] if run["profile"] == "phone:35"], [line for line in plan["what"] if "Android 15" in line]

    def setUp(self):
        super().setUp()
        self.write("uitests/plans/app-phone.tsv", "scripts/first-window-phone.sh\tapp\t37.2,35\t60\t-\n")

    def test_a_head_that_can_reach_it_runs_the_set_once(self):
        for file in self.REACHES:
            only, scripts, _ = self.on_15(file, head=True)
            self.assertEqual((only, scripts), ([["TabsTests/testB"]], [[{"script": "scripts/first-window-phone.sh", "words": ["app"]}]]), file)

    def test_a_fix_round_only_says_that_it_is_needed(self):
        for file in self.REACHES:
            only, scripts, said = self.on_15(file)
            self.assertEqual((only, scripts, len(said)), ([], [], 1), file)
            self.assertIn("add --head", said[0])

    def test_other_changes_need_none(self):
        for file in self.OTHERS:
            self.assertEqual(self.on_15(file, head=True), ([], [], []), file)

    def test_the_real_set_is_there_and_opens_no_page(self):
        repo = picks.Repo(ROOT)
        found = picks.select(repo, 1, ["app/src/main/kotlin/com/plainbrowser/app/FreshStart.kt"], is_head=True)
        self.assertIn(repo.android_15, [run["only"] for run in found["ui"] if run["profiles"] == ["phone:35"]])
        self.assertIn([{"script": picks.ANDROID_15_SCRIPT, "words": ["app"]}], [run["scripts"] for run in found["inside"] if run["profile"] == "phone:35"])

    def test_the_script_may_not_leave_phone_35(self):
        self.write("uitests/plans/app-phone.tsv", "scripts/first-window-phone.sh\tapp\t37.2\t60\tsome good reason\n")
        self.assertIn("app-phone.tsv: scripts/first-window-phone.sh is of the Android 15 set and has to run on 35", picks.lint(self.repo()))


class PhoneTicketsCase(unittest.TestCase):
    def test_every_script_runs_on_each_of_its_phones_with_its_cases_named(self):
        repo = picks.Repo()
        tickets = picks.phone_tickets(repo)["tickets"]
        ran = sorted((entry["script"], ticket["profile"]) for ticket in tickets for entry in ticket["scripts"])
        self.assertEqual(ran, sorted((row[0], phone if ":" in phone else f"phone:{phone}") for row in repo.app_phone if "/engine-p" not in row[0] for phone in row[2]))
        named = {case for ticket in tickets for entry in ticket["scripts"] for case in entry["cases"]}
        self.assertEqual(named, {f"{name}/{test}" for name, (_, tests) in repo.app_classes.items() for test in tests})
        self.assertTrue(all(entry["cases"] for ticket in tickets for entry in ticket["scripts"]))


class WebScriptsCase(RepoCase):
    def test_the_page_scripts_select_the_module_that_ships_them(self):
        for build, phone in (("webScripts()\n", [":platform:android:connectedDebugAndroidTest"]), ("// webScripts()\n", [])):
            self.write("platform/android/build.gradle.kts", build)
            for file in ("tools/web-scripts/ground.js", "contract/web-scripts/autofill.js"):
                self.assertEqual(self.pick(file)["phone"], phone, file)
            self.assertEqual(self.pick("tools/parity/ui-tests.py")["phone"], [])


class InsideCase(RepoCase):
    """The tests that run inside the app: scripts run them, and none may be left out."""
    APP = "app/src/androidTest/kotlin/"
    ROWS = "scripts/a.sh\t-\t37.2,35\t100\t-\nscripts/b.sh\tapp\t37.2\t100\tthe other phone opens no page\n"

    def setUp(self):
        super().setUp()
        self.write("uitests/plans/app-phone.tsv", self.ROWS)
        features = json.loads(FILES["uitests/features.json"])
        features["features"]["tabs"]["inside"] = ["scripts/a.sh", "scripts/b.sh"]
        self.write("uitests/features.json", json.dumps(features))
        self.write("scripts/a.sh", "# BTests is another script's\nrun x.ATests\n")
        self.write("scripts/b.sh", "for one in first second; do run x.BTests#$one; done\n")
        self.write(self.APP + "ATests.kt", "class ATests {\n    @Test fun a() {}\n}")
        self.write(self.APP + "BTests.kt", "class BTests {\n    @Test fun first() {}\n    @Test\n    fun second() {}\n}")
        self.write(self.APP + "Helpers.kt", "fun help() {}")

    def faults(self):
        return picks.lint(self.repo())

    A, B = {"script": "scripts/a.sh", "words": []}, {"script": "scripts/b.sh", "words": ["app"]}

    def test_a_lane_runs_what_its_files_touch_and_says_what_it_leaves_out(self):
        self.assertEqual(self.pick(self.APP + "BTests.kt")["inside"], [{"profile": "phone:37.2", "scripts": [self.B]}])
        self.assertEqual(self.pick("ui/shell/src/main/kotlin/Tabs.kt")["inside"], [{"profile": "phone:37.2", "scripts": [self.A, self.B]}])
        self.assertEqual(self.pick("scripts/a.sh")["inside"], [{"profile": "phone:37.2", "scripts": [self.A]}])
        for tier in (1, 2):
            plan = self.pick("core/http/src/main/kotlin/A.kt", tier=tier)
            self.assertEqual(plan["inside"], [])
            self.assertIn("not run: 2 scripts of tests inside the app that no file here touches (they run in --all)", plan["what"])

    def test_tier_2_takes_both_phones_and_tier_3_every_script(self):
        both = [{"profile": "phone:37.2", "scripts": [self.A, self.B]}, {"profile": "phone:35", "scripts": [self.A]}]
        self.assertEqual(self.pick("ui/shell/src/main/kotlin/Tabs.kt", tier=2)["inside"], both)
        self.assertEqual(self.pick(tier=3)["inside"], both)
        self.assertNotIn(":app:connectedDevFullDebugAndroidTest", self.pick(tier=3)["phone"])

    def test_a_script_may_want_the_emulator_that_folds(self):
        self.write("uitests/plans/app-phone.tsv", self.ROWS.replace("\t37.2\t", "\tfold:37.2\t"))
        self.assertEqual(self.faults(), [])
        self.assertEqual(self.pick(self.APP + "BTests.kt")["inside"], [{"profile": "fold:37.2", "scripts": [self.B]}])

    def test_what_does_not_fit_gets_another_emulator(self):
        self.write("uitests/plans/app-phone.tsv", self.ROWS.replace("100\t-", "171\t-"))
        self.assertEqual(self.pick(tier=3)["inside"], [{"profile": "phone:37.2", "scripts": [self.A]}, {"profile": "phone:37.2", "scripts": [self.B]}, {"profile": "phone:35", "scripts": [self.A]}])
        self.write("uitests/plans/app-phone.tsv", self.ROWS.replace("100\t-", "271\t-"))
        self.assertEqual(self.faults(), ["app-phone.tsv: scripts/a.sh takes 271 s, too long for one emulator: split it"])

    def test_a_script_needs_a_feature_and_a_feature_a_script(self):
        self.write("uitests/features.json", FILES["uitests/features.json"].replace('"classes"', '"inside": ["scripts/a.sh", "scripts/c.sh"], "classes"'))
        self.assertEqual(self.faults(), ["features.json, tabs: scripts/c.sh is no script of app-phone.tsv", "features.json: no feature has scripts/b.sh, so no lane would run it"])

    def test_a_test_that_no_script_names_fails_the_lint(self):
        self.assertEqual(self.faults(), [])
        self.write(self.APP + "BTests.kt", "class BTests {\n    @Test fun first() {}\n    @Test fun third() {}\n}")
        self.write(self.APP + "CTests.kt", "class CTests {\n    @Test fun c() {}\n}")
        self.assertEqual([fault.split(":")[1] for fault in self.faults()], [" no tier runs third", " no tier runs c"])

    def test_a_name_in_a_comment_does_not_count(self):
        self.write("scripts/b.sh", "true\n")
        self.assertEqual(len(self.faults()), 2)

    def test_what_a_script_runs_with_a_word_alone_needs_a_row_with_it(self):
        self.write("scripts/a.sh", "tests=x.ATests\nif [[ ${2:-} == b ]]; then tests=x.BTests; elif [[ ${2:-} == c ]]; then tests=x.CTests; fi\nif [[ $one && ${2:-} == (|c) ]]; then run x.DTests; fi\n")
        for name in "CD":
            self.write(self.APP + f"{name}Tests.kt", f"class {name}Tests {{\n    @Test fun {name.lower()}() {{}}\n}}")
        self.assertEqual([fault.split(":")[1] for fault in self.faults()], [" no tier runs c"])
        cases = lambda: {(ticket["profile"], *entry["words"]): entry["cases"] for ticket in picks.phone_tickets(self.repo())["tickets"] for entry in ticket["scripts"] if entry["script"] == "scripts/a.sh"}
        self.assertEqual(cases()["phone:37.2",], ["ATests/a", "DTests/d"])
        self.write("uitests/plans/app-phone.tsv", self.ROWS + "scripts/a.sh\tb\tfold:37.2\t100\tthe one emulator that folds\n")
        self.assertIn("BTests/first", cases()["fold:37.2", "b"])

    def test_two_words_of_a_script_do_not_expect_the_same_cases(self):
        self.write("scripts/b.sh", "case $2 in\n  app) run x.BTests#first ;;\n  page) run x.BTests#second ;;\nesac\n")
        self.write("uitests/plans/app-phone.tsv", self.ROWS + self.ROWS.splitlines(True)[1].replace("app", "page"))
        self.assertEqual(self.faults(), ["app-phone.tsv: scripts/b.sh has BTests/first in the rows of two words, and a round expects it of both: a script for each"])
        # The same words on another phone are the same cases.
        self.write("uitests/plans/app-phone.tsv", self.ROWS + self.ROWS.splitlines(True)[1].replace("37.2", "fold:37.2"))
        self.assertEqual(self.faults(), [])

    def test_a_second_class_with_tests_needs_its_own_file(self):
        self.write(self.APP + "ATests.kt", "class ATests {\n    @Test fun a() {}\n}\n\nabstract class Base\n\n@RunWith(X::class)\nclass OtherTests : Base() {\n    @Test fun a() {}\n}\n")
        self.assertEqual(self.faults(), [f"{self.APP}ATests.kt: OtherTests has tests and needs a file of its own name"])

    def test_one_phone_needs_its_reason_and_a_script_has_to_be_there(self):
        self.write("uitests/plans/app-phone.tsv", self.ROWS.replace("the other phone opens no page", "-").replace("a.sh", "gone.sh"))
        for fault in ("app-phone.tsv: scripts/gone.sh is not there", "app-phone.tsv: scripts/b.sh runs on one phone, so it says why"):
            self.assertIn(fault, self.faults())

    def test_a_case_of_a_suite_has_to_be_run_by_a_tier(self):
        rows = FILES["uitests/plans/suites.tsv"]
        self.write("ui/shell/src/androidTest/kotlin/DTests.kt", "class DTests {\n    @Test fun d() {}\n}")
        self.write("uitests/plans/suites.tsv", rows + "Lifecycle\tATests/a\tF4.2\ton\nLifecycle\tDTests/d\tF4.2\ton\n")
        self.assertEqual(self.faults(), [])
        self.write("uitests/plans/app-phone.tsv", self.ROWS.splitlines(True)[1])
        self.assertIn("suites.tsv: ATests/a is on, and no tier runs it", self.faults())
        self.write("uitests/src/main/kotlin/ETests.kt", "import org.junit.Test\nclass ETests {\n    @Test fun e() {}\n}\n")
        self.write("benchmark/src/androidTest/kotlin/FTests.kt", "class FTests {\n    @Test fun f() {}\n}")
        self.write("uitests/plans/suites.tsv", rows + "Lifecycle\tETests/e\tF4.2\ton\nLifecycle\tFTests/f\tF4.2\ton\nLifecycle\tFTests/g\tF4.2\ton\n")
        self.assertEqual([fault for fault in self.faults() if "suites" in fault],
                         ["suites.tsv: FTests/f is on, and no tier runs it", "suites.tsv: FTests/g is on, and there is no such test"])


if __name__ == "__main__":
    unittest.main()
