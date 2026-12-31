#!/usr/bin/env python3
"""perf/budgets.json against the iPhone's, and what is read from a result file (scripts/lib/perf_rules.py): no phone, no build."""
import json
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/lib"))
import perf_rules as rules  # noqa: E402
from papers import SKIPPED, papers_of  # noqa: E402
from select_tests import done_steps  # noqa: E402

PAPERS = papers_of(ROOT)
BUDGETS = json.loads(rules.BUDGETS.read_text())
IOS = json.loads((ROOT / "contract/perf/budgets.json").read_text())
KOTLIN = ROOT / "benchmark/src/main/kotlin/com/plainbrowser/benchmark"
DISPLAY, WARM = "launchDisplayMs", "launchWarmMs"


def as_often(test, runs):
    """These values again and again, until there are as many as the test has iterations."""
    count = rules.iterations(test.replace("OtherTests", "PerfTests"))
    return (runs * count)[:max(count, len(runs))]


def result(tests, whole=True):
    """A result file: {Class#method: ({metric: runs}, {sampled metric: runs of samples})}. [whole]: with as many iterations as there must be."""
    if whole:
        tests = {t: tuple({k: as_often(t, v) for k, v in part.items()} for part in both) for t, both in tests.items()}
    return {"context": {}, "benchmarks": [
        {"name": t.split("#")[1], "className": f"{rules.PACKAGE}.{t.split('#')[0]}", "metrics": {k: {"runs": v} for k, v in plain.items()},
         "sampledMetrics": {k: {"runs": v} for k, v in many.items()}} for t, (plain, many) in tests.items()]}


class Budgets(unittest.TestCase):
    def test_every_metric_of_the_iphone_is_there_with_its_numbers(self):
        self.assertEqual(list(BUDGETS["metrics"]), [*IOS["metrics"], DISPLAY, WARM])
        for name, ios in IOS["metrics"].items():
            for key in ("target", "fail", "slack", "column", "launch", "deviceOnly"):
                self.assertEqual(BUDGETS["metrics"][name].get(key), ios.get(key), f"{name} {key}")
        for key in ("tolerance", "window", "rsdLimit", "rerunFloorSlacks"):
            self.assertEqual(BUDGETS["ratchet"][key], IOS["ratchet"][key])
        for key in ("rounds", "maxRounds", "minEffect", "confidence", "maxLoadPerCore", "loadWaitSeconds", "quietWaitSeconds", "deadlineSeconds"):
            self.assertEqual(BUDGETS["simAb"][key], IOS["simAb"][key])
        self.assertIn("EMULATOR", BUDGETS["simAb"]["why"])

    def test_the_section_is_the_one_the_iphone_reads(self):
        for name, ios in IOS["metrics"].items():
            theirs = re.search(r"OSSignpost-(.+)\.duration", ios["filter"])
            # Our window does not hear when the keyboard rests: `focusMs` ends with Android's own section, and its why says so.
            self.assertEqual(BUDGETS["metrics"][name].get("section"), None if name == "focusMs" else theirs and theirs[1], name)
        names = json.loads((ROOT / "contract/generated/signposts.json").read_text())
        known = set(json.dumps(names).split('"'))
        for spec in BUDGETS["metrics"].values():
            self.assertTrue(spec.get("section") is None or spec["section"] in known)

    def test_no_measurement_waits_for_another_app(self):
        """perf/trace-config.txtpb says why. The other sources are what our metrics read."""
        config = (ROOT / "perf/trace-config.txtpb").read_text()
        config = "\n".join(line for line in config.splitlines() if not line.startswith("#"))
        self.assertNotIn("track_event", config)
        for needed in ('"linux.ftrace"', '"android.surfaceflinger.frametimeline"', '"linux.process_stats"', '"kmem/rss_stat"', '"binder_driver"', '"view"', '"input"', 'atrace_apps: "*"'):
            self.assertIn(needed, config)
        self.assertEqual(config.count("{"), config.count("}"))

    @unittest.skipUnless(PAPERS, SKIPPED)
    def test_a_metric_waits_for_a_step_that_is_not_done(self):
        roadmap = (PAPERS / "docs/plan/06-delivery-roadmap.md").read_text()
        done = done_steps(roadmap)
        for name, spec in [*BUDGETS["metrics"].items(), ("mainThread", BUDGETS["mainThread"])]:
            if "waits" in spec:
                self.assertNotIn(spec["waits"], done, f"{name} waits for a step that is done: write its test, or name the step that builds it")
                self.assertIn(spec["waits"], roadmap)

    def test_a_metric_waits_or_has_its_test(self):
        code = "".join(p.read_text() for p in KOTLIN.glob("*.kt"))
        for name, spec in [*BUDGETS["metrics"].items(), ("mainThread", BUDGETS["mainThread"])]:
            if "waits" not in spec:
                group, method = spec["test"].split("#")
                self.assertRegex(code, rf"class {group}\b[\s\S]*@Test fun {method}\(", name)
                self.assertIn("reads", spec)

    def test_the_paths_of_the_scope_are_there(self):
        for entry in BUDGETS["simAb"]["appCode"] + BUDGETS["simAb"]["launchOnly"]:
            self.assertTrue((ROOT / entry).exists(), entry)

    def test_every_family_of_metrics_has_its_way_on_the_real_window(self):
        """A step only brings what is done on screen: that the way itself works there is known before."""
        code = (KOTLIN / "WindowProofs.kt").read_text()
        for test, way in {"interaction": "journeys.interaction(", "motion": "journeys.motion(", "memory": "journeys.interaction("}.items():
            self.assertRegex(code, rf"@Test fun {test}\([^@]*{re.escape(way)}")
        # More is there without a page only with this, and what is typed behind it is a part of the way. All else is the window as it ships.
        self.assertIn('private val app = MeasuredApp("-PlainFieldSheet")\n', code)

    def test_the_log_has_the_columns(self):
        self.assertIn(rules.header(BUDGETS), rules.LOG.read_text().splitlines())


class Verdict(unittest.TestCase):
    """The iPhone's perf_ab.py on Android's file: a changed shape shows here, before a real A/B meets it."""

    ROUNDS = {
        "launchMs": [([200, 201, 202], [230, 231, 232]), ([200, 202, 204], [231, 232, 233]), ([199, 201, 203], [230, 232, 234])],
        "galleryMs": [([330, 331, 332], [300, 301, 302]), ([331, 332, 333], [301, 302, 303]), ([330, 331, 332], [300, 301, 302])],
        DISPLAY: [([400, 401, 402], [401, 402, 403]), ([400, 401, 402], [400, 401, 402]), ([401, 402, 403], [400, 401, 402])],
        "memoryMB": [([60, 60, 60], [60, 60, 60]), ([60, 60, 60], [90, 90, 90]), ([60, 60, 60], [40, 40, 40])],
        "hitchMsPerS": [([0], [9]), ([0], [9]), ([0], [9])],
    }

    def test_the_known_samples_give_the_known_table(self):
        with tempfile.TemporaryDirectory() as folder:
            samples, summary = Path(folder, "samples.jsonl"), Path(folder, "summary.json")
            samples.write_text("".join(
                json.dumps({"arm": arm, "round": n, "metric": metric, "values": found}) + "\n"
                for metric, rounds in self.ROUNDS.items() for n, pair in enumerate(rounds, 1) for arm, found in zip(("base", "cand"), pair)))
            done = subprocess.run([sys.executable, "-I", "-B", ROOT / "contract/tools/perf_ab.py", samples, rules.BUDGETS, summary, "3"], capture_output=True, text=True)
            self.assertEqual(done.stderr, "")
            verdicts = {name: entry["verdict"] for name, entry in json.loads(summary.read_text()).items()}
        self.assertEqual({k: v for k, v in verdicts.items() if v != "no data"},
                         {"launchMs": "worse", "galleryMs": "better", DISPLAY: "same", "memoryMB": "inconclusive"})
        self.assertNotIn("hitchMsPerS", verdicts)
        table = done.stdout.splitlines()
        self.assertIn("| Start to first display (ms) | 401.0 | 401.0 | +0.0 (+0.0%) | [-2.5, +2.5] | ±20.1 | 3 | same |", table)
        self.assertEqual(len(table), 2 + sum(not spec.get("deviceOnly") for spec in BUDGETS["metrics"].values()))


class Scope(unittest.TestCase):
    def setUp(self):
        self.budgets = json.loads(json.dumps(BUDGETS))
        for name in ("launchMs", "galleryMs", "hitchMsPerS"):
            self.budgets["metrics"][name].pop("waits", None)

    def test_what_a_change_can_move(self):
        def of(*changed):
            return rules.scope(self.budgets, changed)
        self.assertEqual(of("docs/a.md", "scripts/b.sh", "benchmark/src/main/kotlin/A.kt", "gradle/isolation.tsv"), [])
        self.assertEqual(of("core/shared/src/test/kotlin/ATests.kt", "app/src/androidTest/kotlin/B.kt"), [])
        self.assertEqual(of("ui/widget/src/main/kotlin/A.kt"), ["launchMs", DISPLAY, WARM])
        self.assertEqual(of("ui/widget/src/main/kotlin/A.kt", "ui/shell/src/main/kotlin/B.kt"), ["launchMs", "galleryMs", "focusMs", "suggestionsMs", "linkPaintMs", DISPLAY, WARM])
        self.assertEqual(of("gradle/libs.versions.toml"), ["launchMs", "galleryMs", "focusMs", "suggestionsMs", "linkPaintMs", DISPLAY, WARM])
        self.assertEqual(of("ui/widgetry.kt"), ["launchMs", "galleryMs", "focusMs", "suggestionsMs", "linkPaintMs", DISPLAY, WARM])


class Reading(unittest.TestCase):
    def test_values_come_in_the_unit_of_the_budget(self):
        file = result({"PerfTests#memoryWithTenTabs": ({"memoryRssAnonLastKb": [2048.0, 1024.0]}, {}), "PerfTests#launchDisplay": ({"timeToInitialDisplayMs": [5.0]}, {})})
        self.assertEqual(rules.values(file, BUDGETS["metrics"]["memoryMB"]), [2.0, 1.0, 2.0, 1.0, 2.0])
        self.assertEqual(rules.values(file, BUDGETS["metrics"][DISPLAY]), [5.0] * 5)

    def test_a_result_without_the_number_is_an_error(self):
        spec = BUDGETS["metrics"][DISPLAY]
        for tests in ({}, {"PerfTests#launchDisplay": ({}, {})}, {"PerfTests#launchDisplay": ({"timeToInitialDisplayMs": []}, {})}, {"OtherTests#launchDisplay": ({"timeToInitialDisplayMs": [1.0]}, {})}):
            with self.assertRaises(rules.Unreadable):
                rules.values(result(tests), spec)
        with self.assertRaises(rules.Unreadable):
            rules.sampled(result({"PerfTests#b": ({}, {"frameOverrunMs": [[]]})}), "PerfTests#b", "frameOverrunMs")

    def test_a_result_that_is_not_whole_is_an_error(self):
        def read(runs, key="timeToInitialDisplayMs"):
            return rules.series(result({"PerfTests#a": ({key: runs}, {})}, whole=False), "PerfTests#a", key)
        self.assertEqual(read([5, 4.0, 3.0, 2.0, 1.0]), [5, 4.0, 3.0, 2.0, 1.0])
        good = [5.0] * 4
        for runs in (good, [*good, 5.0, 5.0], [*good, float("nan")], [*good, float("inf")], [*good, "5"], [*good, None], [*good, True], [*good, 0.0], [*good, -1.0]):
            with self.assertRaises(rules.Unreadable, msg=str(runs)):
                read(runs)
        for key in ("hitchMsPerS", "binderCalls", "binderMs", "mainSliceMs"):
            self.assertEqual(read([0.0] * 5, key), [0.0] * 5)
            with self.assertRaises(rules.Unreadable):
                read([*good, -1.0], key)
        self.assertEqual(read([-3.0] * 5, "latestFrameMs"), [-3.0] * 5)

    def test_every_iteration_has_its_samples(self):
        def read(*runs):
            return rules.sampled(result({"PerfTests#a": ({}, {"frameOverrunMs": list(runs)})}, whole=False), "PerfTests#a", "frameOverrunMs")
        self.assertEqual(read([-1.0, 0.0], [2.0], [3.0], [4.0], [5.0]), [-1.0, 0.0, 2.0, 3.0, 4.0, 5.0])
        for runs in ([[1.0]] * 4, [[1.0]] * 4 + [[]], [[1.0]] * 4 + [[float("nan")]]):
            with self.assertRaises(rules.Unreadable):
                read(*runs)

    def test_a_share_of_the_frames(self):
        frames = [float(n) for n in range(1, 101)]
        self.assertEqual(rules.percentile(frames[::-1], "P99"), 99.0)
        self.assertEqual(rules.percentile(frames + [101.0], "P99"), 100.0)
        self.assertEqual(rules.percentile([1.0, 2.0], "P50"), 1.0)
        self.assertEqual(rules.percentile([7.0], "P99"), 7.0)


class SameBuild(unittest.TestCase):
    AB = BUDGETS["simAb"]

    def shares(self, rounds):
        return rules.swaps(dict(enumerate(rounds, 1)), 8.3, self.AB, 3)

    def test_an_even_pair_is_the_same_however_it_is_turned(self):
        self.assertEqual(self.shares([{"base": [400, 401], "cand": [401, 402]}] * 3), (0, 8))

    def test_a_difference_of_the_order_shows_when_sides_are_swapped(self):
        # Each round's sides are 40 ms apart, once this way and once that: the A/A itself cannot tell, two of the eight ways to turn it can.
        a, b = {"base": [400, 400, 400], "cand": [440, 440, 440]}, {"base": [440, 440, 440], "cand": [400, 400, 400]}
        self.assertEqual(self.shares([a, b, a]), (2, 8))

    def test_half_a_round_is_no_round(self):
        whole = {"base": [400, 401], "cand": [401, 402]}
        self.assertEqual(self.shares([whole, whole, whole, {"base": [900]}]), (0, 8))

    def test_only_same_for_every_metric_is_no_difference(self):
        same, unsure, worse = {"verdict": "same"}, {"verdict": "inconclusive"}, {"verdict": "worse"}
        self.assertEqual(rules.same_build({"a": same, "b": same}, {"a": (0, 8), "b": (0, 8)})[0], 0)
        self.assertEqual(rules.same_build({"a": same, "b": unsure}, {"a": (0, 8), "b": (0, 8)})[0], 4)
        self.assertEqual(rules.same_build({"a": unsure, "b": worse}, {"a": (0, 8), "b": (0, 8)})[0], 1)
        self.assertEqual(rules.same_build({"a": same}, {"a": (1, 16)})[0], 1)
        self.assertEqual(rules.same_build({"a": same}, {"a": (1, 20)})[0], 0)
        self.assertEqual(rules.same_build({}, {})[0], 4)

    def test_the_share_stands_in_the_table(self):
        table = "| Metric | Verdict |\n|---|---|\n| One | same |\n| Two | same |\n"
        self.assertEqual(rules.with_swaps(table, {"one": (0, 8), "two": (2, 8)}, {"one": "One", "two": "Two"}).splitlines(), [
            "| Metric | Verdict | Sides swapped: worse or better |", "|---|---|---|", "| One | same | 0 of 8 (0.0%) |", "| Two | same | 2 of 8 (25.0%) |"])


class Gate(unittest.TestCase):
    RATCHET = BUDGETS["ratchet"]
    SPEC = {"fail": 300, "slack": 8.3}

    def test_a_budget_fails_when_it_is_reached(self):
        self.assertEqual(rules.faults("m", 299.9, None, self.SPEC, self.RATCHET), [])
        self.assertEqual(len(rules.faults("m", 300, None, self.SPEC, self.RATCHET)), 1)
        self.assertEqual(rules.faults("m", 9000, None, {"slack": 8.3}, self.RATCHET), [])

    def test_the_ratchet_takes_the_larger_of_a_tenth_and_the_slack(self):
        self.assertEqual(rules.faults("m", 220, 200, self.SPEC, self.RATCHET), [])
        self.assertEqual(len(rules.faults("m", 220.1, 200, self.SPEC, self.RATCHET)), 1)
        self.assertEqual(rules.faults("m", 18.3, 10, self.SPEC, self.RATCHET), [])
        self.assertEqual(len(rules.faults("m", 18.4, 10, self.SPEC, self.RATCHET)), 1)

    def test_a_wide_spread_runs_again_unless_it_is_inside_the_slack(self):
        self.assertFalse(rules.noisy([200, 201, 202], self.SPEC, self.RATCHET))
        self.assertTrue(rules.noisy([200, 260, 200], self.SPEC, self.RATCHET))
        self.assertFalse(rules.noisy([4, 6, 8], self.SPEC, self.RATCHET))
        self.assertFalse(rules.noisy([5], self.SPEC, self.RATCHET))

    def test_the_best_of_the_last_five_passing_rows_of_this_system(self):
        def row(value, target="device", system="A", result="pass"):
            return rules.row(BUDGETS, "2027-01-01 10:00", "abc", target, {DISPLAY: value}, system, result)
        def best(*rows):
            return rules.best(BUDGETS, "\n".join([rules.header(BUDGETS), *rows]), DISPLAY, "A")
        self.assertIsNone(best())
        self.assertEqual(best(row(400), row(390), row(410)), 390)
        self.assertEqual(best(row(300), *[row(400)] * 5), 400)
        self.assertEqual(best(row(400), row(300, result="FAIL"), row(300, system="B"), row(300, target="sim-ab")), 400)
        self.assertIsNone(rules.best(BUDGETS, row(400), "launchMs", "A"))
        self.assertIn(" not built |", row(400))

    def test_a_row_is_added_at_the_end(self):
        with tempfile.TemporaryDirectory() as folder:
            log = Path(folder, "log.md")
            log.write_text("a\n\n")
            rules.append(log, "b")
            self.assertEqual(log.read_text(), "a\nb\n")


class Readers(unittest.TestCase):
    """The judge of the readers' proofs."""

    def ok(self, lines):
        return [good for good, _ in lines]

    def test_each_section_has_the_known_length(self):
        lengths = {"launch.firstFrame": 20, "launch": 30, "gallery.show": 40, "tab.swipeSettle": 50, "search.suggestions": 60,
                   "gallery.openTab": 70, "tab.closeMotion": 80, "gallery.cardClose": 90, "tab.newReady": 100}
        def judged(off=0.0, only=None):
            """[only]: the one section that every reader reads."""
            return self.ok(rules.prove_sections(BUDGETS, result({"ReaderProofs#sections": (
                {spec["reads"]: [lengths[only or spec["section"]] + off] for spec in BUDGETS["metrics"].values() if "section" in spec}, {})})))
        self.assertEqual(judged(0.4), [True] * 10)
        self.assertEqual(judged(4.1), [False] * 10)
        self.assertEqual(judged(-4.1), [False] * 10)
        for section in lengths:
            self.assertEqual(sum(judged(only=section)), 2 if section == "launch.firstFrame" else 1, "a reader of another section passes")

    def test_the_made_up_sections_are_in_the_order_of_the_budgets(self):
        code = (ROOT / "app/src/measure/kotlin/com/plainbrowser/app/MadeUpWork.kt").read_text()
        names = dict(re.findall(r'val (\w+) get\(\) = Signpost\("([^"]+)"\)', (ROOT / "core/signposts/src/main/kotlin/com/plainbrowser/core/signposts/Signposts.kt").read_text()))
        listed = [names[n] for n in re.findall(r"Signposts\.(\w+)", re.search(r"val measured = listOf\((.*?)\n        \)", code, re.S)[1])]
        self.assertEqual(listed, list(rules.made_up_lengths(BUDGETS)))

    def test_the_field_is_judged_by_its_budgets_and_by_the_rise_of_the_keyboard(self):
        def typing(focus=340.0, rise=250.0, letter=6.0):
            return self.ok(rules.prove_typing(BUDGETS, result({
                "PerfTests#addressBarFocus": ({"focusMs": [focus, focus + 5], "keyboardStartMs": [40.0, 40.0], "keyboardRiseMs": [rise, rise]}, {}),
                "PerfTests#keystrokeToSuggestions": ({"suggestionsFirstMs": [letter]}, {})})))
        self.assertEqual(typing(), [True] * 3)
        # The motion of something else, shorter or longer than a keyboard's.
        self.assertEqual(typing(rise=140.0), [False, True, True])
        self.assertEqual(typing(rise=550.0), [False, True, True])
        self.assertEqual(typing(focus=640.0), [True, False, True])
        self.assertEqual(typing(letter=51.0), [True, True, False])

    def test_the_window_gives_every_family_a_number(self):
        def window(**changed):
            each = {"interaction": {"mainSliceMs": 12.0, "binderCalls": 30.0}, "motion": {"framePeriodMs": 8.3, "latestFrameMs": -2.0, "hitchMsPerS": 0.0},
                    "memory": {"memoryRssAnonLastKb": 51200.0}}
            for name, value in changed.items():
                next(e for e in each.values() if name in e)[name] = value
            return self.ok(rules.prove_window(result({f"WindowProofs#{t}": ({k: [v] for k, v in e.items()}, {"frameOverrunMs": [[1.0, -2.0, -3.0]]} if t == "motion" else {}) for t, e in each.items()})))
        self.assertEqual(window(), [True] * 4)
        self.assertEqual(window(binderCalls=0.0), [False, True, True, True])
        self.assertEqual(window(framePeriodMs=100.0), [True, False, True, True])
        self.assertEqual(window(memoryRssAnonLastKb=1024.0), [True, True, True, False])
        with self.assertRaises(rules.Unreadable):
            rules.prove_window(result({"WindowProofs#interaction": ({"mainSliceMs": [12.0], "binderCalls": [30.0]}, {})}))

    def test_a_motion_that_begins_with_a_tap_tells_its_first_two_frames_apart_and_no_mark_is_on_them(self):
        def said(first, then=-8.0):
            frames = [[first, first + 1, *[then] * 200]] * 3
            each = ({"hitchMsPerS": [0.0], "framePeriodMs": [8.3], "latestFrameMs": [first + 1]}, {"frameOverrunMs": frames})
            return rules.prove_search(BUDGETS, result({f"SearchProofs#{name}": each for name in (*rules.SEARCH, rules.AT_ONCE)}))
        words = [w for _, w in said(-3.0) if "first two" in w]
        self.assertEqual([w.split(":")[0] for w in words], ["open", "openWhileAPageLoads", "close", "openFirst"])
        self.assertIn("-3.0 -2.0, -3.0 -2.0, -3.0 -2.0", words[0])
        self.assertIn("without them P99 -8.0, the latest -8.0", words[0])
        # Two late ones of 200 are inside the 1% that the mark lets pass.
        self.assertEqual(self.ok(said(5.0)), [True] * 15)
        self.assertIn("openAtOnce, no mark: P99 of 606 frames -8.0 ms, the latest +6.0, 6 late", said(5.0)[-1][1])
        self.assertEqual(self.ok(said(-3.0, then=1.0)).count(False), 5)

    def test_the_late_drawing_shows_in_the_display_and_not_as_work_outside_a_frame(self):
        def judged(late, slice_ms=60.0, calls=40.0):
            return self.ok(rules.prove_display(
                result({"ReaderProofs#display": ({"timeToInitialDisplayMs": [400, 410, 420], "binderCalls": [calls]}, {})}),
                result({"ReaderProofs#displayLate": ({"timeToInitialDisplayMs": [late], "mainSliceMs": [slice_ms]}, {})})))
        self.assertEqual(judged(710), [True, True, True])
        self.assertEqual(judged(649), [False, True, True])
        self.assertEqual(judged(771), [False, True, True])
        self.assertEqual(judged(710, slice_ms=310), [True, False, True])
        self.assertEqual(judged(710, slice_ms=0, calls=0), [True, False, False])

    def test_the_hold_shows_in_the_frames(self):
        def judged(before, after, hitch=(1.0, 30.0), overrun=30.0):
            return self.ok(rules.prove_motion(
                result({"ReaderProofs#motion": ({"latestFrameMs": before, "hitchMsPerS": [hitch[0]]}, {})}),
                result({"ReaderProofs#motionHeld": ({"latestFrameMs": after, "hitchMsPerS": [hitch[1]], "framePeriodMs": [10.0]}, {"frameOverrunMs": [[-3.0], [overrun, -2.0]]})})))
        self.assertEqual(judged([-2.0, 1.0], [30.0, 28.0]), [True] * 4)
        self.assertEqual(judged([-2.0, 1.0], [30.0, 19.0]), [False, True, True, True])
        self.assertEqual(judged([-2.0, 31.0], [30.0, 28.0]), [True, False, True, True])
        self.assertEqual(judged([1.0], [30.0], hitch=(5.0, 5.0), overrun=19.0), [True, True, False, False])


if __name__ == "__main__":
    unittest.main()
