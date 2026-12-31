"""python3 spikes/engine/driver/test_judge.py: a good record passes, and each fault alone is named."""
import copy
import json
import unittest
from unittest import mock
from pathlib import Path

import judge

BASE = "http://localhost:1"
VERSION = {"webview": "com.google.android.webview 159.0", "other": "org.other.engine 162.0"}
ROWS = judge.fixtures("""# a comment
/a\tpage\t/a.png\t0,0,9,9 ink 3-60; 9,0,20,9 1F6F43~6 90-100\ta page with a picture
/b\tpage\t\t0,0,9,9 ink 3-60\tanother
/v\tpage\tmedia:/v.mp4\t0,0,9,9 ink 3-60\ta video
/n\town\tnote:kept maybe:/w.js\t0,0,9,9 ink 3-60\ta page that reports
/spike/quick\town\t\t0,0,9,9 ink 3-60\tthe page that calibrates
/spike/held\town\t\t0,0,9,9 ink 3-60\tthe same, held back
/spike/longer\town\t\t0,0,9,9 ink 3-60\tthe same, held back
""")
TITLES = {"/a": "A & B", "/b": "B", "/v": "V", "/n": "N", "/spike/quick": "Q", "/spike/held": "H", "/spike/longer": "L"}
AREAS = ["0,0,9,9 ink 3-60", "9,0,20,9 1F6F43~6 90-100"]
FULL, EMPTY = [20.0, 99.0], [0.0, 0.0]
MARKS = ["RGBC", "MYRG", "BCMY", "GRYB", "CMBR", "YBGM", "RCYG", "MGCB", "BYRM"]
STEP = 1000 / 60
PAPER, BLACK, GREEN, WHITE = (255, 246, 230), (0, 0, 0), (0x1F, 0x6F, 0x43), (255, 255, 255)
START = 5000


def entry(number, request, **other):
    return dict(dict(number=number, method="GET", request=request, status="200 OK", mark=None, size=5, sent=5, complete=True, sha256="x", headers=[]), **other)


def frame(at, color, *marks):
    return dict(at=at, read=at + 3, marks=list(marks), points=[list(color)] * 15, shares=list(FULL if marks else EMPTY))


def good(requests=("/a",), engine="webview", kind="", private=False, late=0, patches=(), number=1, run="r", **job):
    """The record of a run in which nothing is wrong. Each page takes 100 ms, and its content comes 60 ms after it was asked for;
    `late` is added to that, and 400 ms to a held page. The screen changes with every frame of the display."""
    ground = BLACK if private else PAPER
    warmer = good(requests, engine, run="warmer") if kind == "warm" else None
    events = [dict(kind="created", engine=engine, start=2 if warmer else 1, after="warmer" if warmer else "", ran_before=kind != "new", pid=7, **{"from": START}),
              dict(kind="ready", version=VERSION[engine], floor={name: True for name in judge.FLOOR}, optional={})]
    if private:
        events.append(dict(kind="private begun"))
    served, spans, at = [], [], 10
    for i, request in enumerate(requests):
        by = late + (400 if request == "/spike/longer" else 0)
        events += [dict(ms=at, kind="page", request=request, hertz=60.0), dict(ms=at + 5, kind="began", address=BASE + request),
                   dict(ms=at + by + 30, kind="committed", address=BASE + request), dict(ms=at + by + 31, kind="titled", title="localhost"),
                   dict(ms=at + by + 32, kind="titled", title=TITLES[request]), dict(ms=at + by + 50, kind="painted", ground=False, by="call of " + engine),
                   dict(ms=at + by + 70, kind="finished", ok=True), dict(ms=at + by + 71, kind="over", request=request, how="done"),
                   dict(ms=at + by + 95, kind="closed", request=request)]
        served.append(entry(len(served) + 1, request, mark=MARKS[i]))
        served += [entry(len(served) + 1, target) for target in ROWS[request].whole]
        spans.append((at + by + 60, at + by + 95, MARKS[i]))
        at += 100 + by
    for code in patches:
        events.append(dict(ms=at + 20, kind="patch", code=code))
        spans.append((at + 30, at + 30 + 2 * STEP, code))
        at += 200
    # A frame at each content's exact time, and one every 1/60 s before it.
    frames, now = [], 0
    for since, until, mark in spans:
        steps = int((since - now) / STEP)
        frames += [frame(START + since - STEP * n, ground) for n in range(steps, 0, -1)]
        shown = 0
        while since + shown * STEP < until:
            frames.append(frame(START + since + shown * STEP, GREEN, mark))
            shown += 1
        now = since + shown * STEP
    if private:
        events.append(dict(ms=at, kind="private ended", how="done", means="sessions closed", tries=1, took=3))
    # On a device it comes before `ready`. Here it stands before the end, since the tests name the events by their places.
    events.append(dict(ms=1, kind="first frame", screen=[1080, 2424], density=2.625, page=[0, 142, 1080, 2219]))
    events.append(dict(ms=at + 1, kind="end"))
    for i, e in enumerate(events):
        e["n"] = i
        e.setdefault("ms", i)
    whole = dict(run=run, kind=kind, probe="calibrate" if patches else "pages", base=BASE, requests=list(requests), private=private, control="",
                 hold_ms=500, word="", patches=list(patches))
    return dict(number=number, job=dict(whole, **job), engine=engine, warmer=warmer, events=events, areas=list(AREAS),
                server=dict(run=1, whole=True, requests=served, files=[], notes=[]), frames=frames)


def calibration(engine="webview", number=1):
    q, h = judge.HELD
    return good([q, q, h, h, q, q, h, h, q], engine, patches=["RGBM", "MYRC", "BCMR", "GRYM", "CMBG"], number=number)


class Case(unittest.TestCase):
    def of(self, kind):
        return next(e for e in self.record["events"] if e["kind"] == kind)

    def add(self, place, **event):
        self.record["events"].insert(place, dict(ms=0, n=0, **event))
        for i, e in enumerate(self.record["events"]):
            e["n"] = i

    def expect(self, text, faults=None):
        faults = self.faults() if faults is None else faults
        self.assertEqual(len(faults), 1, faults)
        self.assertIn(text, faults[0])


class Pages(Case):
    def setUp(self):
        self.record = good()
        self.asked = self.record["server"]["requests"]

    def faults(self, engine="webview"):
        return judge.judge_pages(self.record, engine, VERSION[engine], ROWS, TITLES)

    def test_good(self):
        self.assertEqual(self.faults(), [])
        for more in (dict(private=True), dict(requests=("/a", "/b", "/a"))):
            self.record = good(**more)
            self.assertEqual(self.faults(self.record["engine"]), [])

    # Which engine ran.

    def test_the_other_engine(self):
        self.of("created")["engine"] = "other"
        self.expect("the engine is ['other'], not webview")

    def test_a_whole_run_of_the_other_engine(self):
        self.record = good(engine="other")
        text = "\n".join(self.faults())
        self.assertIn("the engine is", text)
        self.assertIn("the version is", text)

    def test_no_or_two_starts(self):
        self.add(1, **{"kind": "created", "engine": "webview", "from": START})
        self.expect("the engine is")
        self.record = good()
        self.add(2, kind="ready", version=VERSION["webview"], floor={})
        self.expect("the version is")

    def test_another_version_or_none(self):
        self.of("ready")["version"] = "com.google.android.webview 149.0"
        self.expect("the version is")
        self.record = good()
        self.assertTrue(judge.judge_pages(self.record, "webview", None, ROWS, TITLES))

    def test_a_feature_of_the_floor_is_missing(self):
        self.of("ready")["floor"]["MULTI_PROFILE"] = False
        self.expect("floor are missing: MULTI_PROFILE")
        del self.of("ready")["floor"]["MULTI_PROFILE"]
        self.expect("floor are missing: MULTI_PROFILE")

    def test_an_optional_feature_may_be_missing(self):
        self.of("ready")["optional"] = {"SAVE_STATE": False}
        self.assertEqual(self.faults(), [])

    # The content on the screen.

    def test_hidden_with_every_call_kept(self):
        for f in self.record["frames"]:
            f.update(marks=[], points=[list(PAPER)] * 15, shares=list(EMPTY))
        self.expect("never seen on the screen")

    def test_the_mark_without_the_pages_own_content(self):
        for f in self.record["frames"]:
            f["shares"] = list(EMPTY)
        self.expect("the mark was on the screen, but never the page's own content")

    def test_one_of_two_areas_is_not_enough(self):
        for f in self.record["frames"]:
            f["shares"][1] = 40.0
        self.expect("never the page's own content")

    def test_a_black_area_is_no_text(self):
        for f in self.record["frames"]:
            f["shares"][0] = 100.0
        self.expect("never the page's own content")

    def test_the_content_counts_from_the_frame_that_has_it(self):
        first = next(f for f in self.record["frames"] if f["marks"])
        first["shares"] = list(EMPTY)
        self.assertEqual(self.faults(), [])
        self.assertAlmostEqual(judge.milestones(self.record, ROWS)[0]["content"], 60 + STEP, delta=0.2)

    def test_a_frame_before_the_commit(self):
        self.record["frames"].insert(0, frame(START + 11, PAPER, MARKS[0]))
        self.expect("on the screen before its commit")
        self.record["frames"][0]["shares"] = list(EMPTY)
        self.expect("on the screen before its commit")

    def test_a_row_without_areas_proves_nothing(self):
        rows = dict(ROWS)
        rows["/a"] = judge.Fixture("/a\tpage\t/a.png\t\tx")
        self.assertIn("never the page's own content", judge.judge_pages(self.record, "webview", VERSION["webview"], rows, TITLES)[0])

    def test_the_mark_of_another_answer(self):
        self.asked[0]["mark"] = "YBGM"
        self.expect("never seen on the screen")

    def test_a_mark_outside_the_pages_time(self):
        for f in self.record["frames"]:
            f["at"] += 500 if f["marks"] else 0
        self.expect("never seen on the screen")

    def test_no_eye(self):
        self.record["frames"] = []
        self.assertIn("the eye saw nothing at all", self.faults())

    def test_no_mark(self):
        self.asked[0]["mark"] = None
        self.expect("no mark")

    # What the server saw.

    def test_a_head_for_the_page(self):
        self.asked[0]["method"] = "HEAD"
        self.expect("/a: not a whole answer to a GET: HEAD")

    def test_nothing_sent(self):
        self.asked[0].update(sent=0, complete=False)
        self.expect("/a: not a whole answer")

    def test_a_part_of_the_page(self):
        self.asked[0]["headers"] = ["Range: bytes=0-4"]
        self.expect("in parts")

    def test_a_part_of_a_picture(self):
        self.asked[1]["headers"] = ["range: bytes=0-4"]
        self.expect("/a.png: not a whole answer")

    def test_a_needed_picture_never_asked_for(self):
        del self.asked[1]
        self.expect("/a.png: the server counted 0")

    def test_missing_picture(self):
        self.asked[1]["status"] = "404 Not Found"
        self.expect("404")

    def test_cut(self):
        self.asked[1].update(complete=False, sent=3)
        self.expect("3 of 5 bytes")

    def test_a_request_no_row_names(self):
        self.asked.append(entry(3, "/tracker"))
        self.expect("/tracker: no row")

    def test_counted_twice(self):
        self.asked.append(entry(3, "/a"))
        self.expect("counted 2")

    def test_never_asked(self):
        del self.asked[0]
        self.assertTrue(any("/a: the server counted 0" in f for f in self.faults()))

    def test_the_engines_own_icon(self):
        self.asked.append(entry(3, "/favicon.ico", status="404 Not Found"))
        self.assertEqual(self.faults(), [])

    def test_a_video_comes_in_parts_but_comes(self):
        self.record = good(["/v"])
        self.expect("/v.mp4: nothing of it")
        part = entry(2, "/v.mp4", status="206 Partial Content", headers=["Range: bytes=0-"], sent=2, complete=False)
        self.record["server"]["requests"].append(part)
        self.assertEqual(self.faults(), [])
        part["status"] = "404 Not Found"
        self.expect("404")
        part.update(status="206 Partial Content", method="HEAD")
        self.assertTrue(self.faults())

    def test_a_report_is_wanted(self):
        self.record = good(["/n"])
        self.expect("did not report 'kept'")
        note = dict(number=2, page=BASE + "/n", text='{"kind": "kept"}')
        self.record["server"]["notes"].append(note)
        self.record["server"]["requests"] += [entry(2, "/place-note?x"), entry(3, "/w.js")]
        self.assertEqual(self.faults(), [])
        note["page"] = BASE + "/b"
        self.assertTrue(any("did not report" in f for f in self.faults()))

    def test_a_log_taken_too_early(self):
        self.record["server"]["whole"] = False
        self.expect("before all its answers")

    # What the app saw.

    def test_missing_line(self):
        del self.record["events"][3]
        self.expect("gap")

    def test_no_end(self):
        self.record["events"].pop()
        self.expect("did not end")

    def test_timeout(self):
        self.of("over")["how"] = "timeout"
        self.expect("did not load: timeout")

    def test_failed(self):
        self.of("began").update(kind="failed", reason="-6")
        self.expect("failed: -6")

    def test_other_address(self):
        self.of("committed")["address"] += "?x"
        self.expect("committed")

    def test_other_title(self):
        judge.of(self.record["events"], "titled")[-1]["title"] = "Error"
        self.expect("title 'Error'")

    def test_ground_stays(self):
        self.of("painted")["ground"] = True
        self.expect("ground")

    def test_painted_before_the_commit(self):
        began, painted = self.of("began"), self.of("painted")
        began.update(kind="painted", ground=False)
        painted["kind"] = "began"
        self.expect("ground")

    def test_ended_with_an_error(self):
        self.of("finished")["ok"] = False
        self.expect("with an error")

    def test_the_end_of_another_load_does_not_count(self):
        self.add(3, kind="finished", ok=True)
        self.expect("finished 2 times")

    def test_ended_before_the_commit(self):
        committed, finished = self.of("committed"), self.of("finished")
        committed["kind"], finished["kind"] = "finished", "committed"
        committed["ok"], finished["address"] = True, BASE + "/a"
        self.assertTrue(any("ended before" in f for f in self.faults()), self.faults())

    def test_a_page_that_never_came(self):
        self.record["job"]["requests"] = ["/a", "/b"]
        self.assertTrue(any(f.startswith("loaded ['/a']") for f in self.faults()))

    # The end of a private session.

    def test_a_session_that_is_not_ended_or_fails(self):
        self.record = good(private=True)
        self.of("private ended")["how"] = "failed"
        self.expect("the end of the private session failed")
        self.of("private ended")["kind"] = "note"
        self.expect("was not ended")

    def test_a_session_that_ends_before_its_tab(self):
        self.record = good(private=True)
        ended, closed = self.of("private ended"), self.of("closed")
        ended["n"], closed["n"] = closed["n"], ended["n"]
        self.record["events"].sort(key=lambda e: e["n"])
        self.assertTrue(any("before its last tab" in f for f in self.faults()), self.faults())

    def test_no_private_tab_stays_open(self):
        self.record = good(private=True)
        begun = self.of("private begun")
        begun["kind"] = "note"
        self.expect("no private tab stayed open")
        begun["kind"] = "private begun"
        self.record["events"].remove(begun)
        self.add(6, **{k: v for k, v in begun.items() if k not in ("n", "ms")})
        self.expect("no private tab stayed open")


class Kinds(Case):
    def faults(self):
        return judge.judge_run(self.record, "webview", VERSION["webview"])

    def test_good(self):
        for kind in ("new", "cold", "warm", ""):
            self.record = good(kind=kind)
            self.assertEqual(self.faults(), [], kind)

    def test_each_kind_is_not_the_others(self):
        for kind, other, text in (("new", "cold", "not a new install"), ("new", "warm", "not a new install"), ("cold", "new", "not a cold start"),
                                  ("cold", "warm", "not a cold start"), ("warm", "cold", "not a warm start"), ("warm", "new", "not a warm start")):
            self.record = good(kind=other)
            self.record["job"]["kind"] = kind
            self.expect(text)

    def test_a_warm_start_in_another_process_or_after_another_run(self):
        self.record = good(kind="warm")
        self.of("created")["pid"] = 8
        self.expect("not a warm start")
        self.of("created").update(pid=7, after="other")
        self.expect("not a warm start")
        self.of("created").update(after="warmer", start=3)
        self.expect("not a warm start")


class Series(Case):
    known = 400

    def setUp(self):
        self.make("cold")

    def make(self, kind, late=0, order=("", "bare", "bare", "")):
        """With its cover, without, without, with. `late`: so much later with it."""
        runs = [good(kind=kind, number=3 + i, late=0 if c else late, control=c) for i, c in enumerate(order)]
        for i, record in enumerate(runs):
            record["job"]["base"] = "%s%d" % (BASE, i)
            for e in judge.of(record["events"], "committed"):
                e["address"] = e["address"].replace(BASE, record["job"]["base"])
        self.runs = runs
        self.around = {"webview": [calibration(number=1), calibration(number=8)]}

    def series(self):
        return dict(runs=self.runs, calibrations=self.around)

    def faults(self):
        return judge.judge_series(self.series(), VERSION, ROWS, TITLES, self.known)

    def test_good(self):
        for kind in ("new", "cold", "warm"):
            self.make(kind)
            self.assertEqual(self.faults(), [], kind)

    def test_one_engine_with_its_cover_and_without(self):
        self.make("cold", 50)
        self.assertEqual(self.faults(), [])
        found, verdict = judge.compare(self.series(), ROWS, self.known)
        self.assertEqual(set(found), {"bare", "covered"})
        self.assertAlmostEqual(found["covered"]["median"] - found["bare"]["median"], 50, delta=1)
        self.make("cold", order=("", "bare", "", "bare"))
        self.expect("not ABBA")
        self.make("cold", order=("", "", "", ""))
        self.assertIn("not one engine", self.faults()[0])
        self.make("cold")
        self.runs[1]["engine"] = "other"
        self.assertIn("not one engine", " ".join(self.faults()))

    def test_how_long_the_cover_stays(self):
        record, start = self.runs[0], judge.of(self.runs[0]["events"], "created")[0]["from"]
        page, lifted = judge.pages_of(record, ROWS)[0], judge.of(record["events"], "painted")[0]["ms"]
        stays, later = judge.cover(record, ROWS)
        self.assertEqual(stays, lifted - page["events"][0]["ms"])
        self.assertAlmostEqual(start + lifted + later, page["frame"]["at"], delta=0.1)

    def test_kinds_are_not_mixed(self):
        self.runs[1]["job"]["kind"] = ""
        self.expect("kinds of runs are mixed")

    def test_the_order_is_balanced(self):
        self.runs[1], self.runs[3] = self.runs[3], self.runs[1]
        self.expect("not ABBA")
        self.runs.pop()
        self.expect("not ABBA")

    def test_the_same_work(self):
        self.runs[2]["job"]["hold_ms"] = 900
        self.expect("different work")

    def test_a_new_origin_each_time(self):
        self.runs[2]["job"]["base"] = self.runs[0]["job"]["base"]
        self.of_run(2, "committed")["address"] = self.runs[0]["job"]["base"] + "/a"
        self.expect("same origin")

    def of_run(self, place, kind):
        return judge.of(self.runs[place]["events"], kind)[0]

    def test_a_run_that_showed_nothing(self):
        self.runs[2]["frames"] = []
        self.assertTrue(any("no content" in f for f in self.faults()))

    def test_a_fault_of_any_run_counts(self):
        self.runs[2]["server"]["whole"] = False
        self.expect("webview, run 3: the server's log")

    # What warmed a run.

    def test_a_failed_warming_run(self):
        self.make("warm")
        warmer = self.runs[1]["warmer"]
        warmer["frames"], warmer["server"]["whole"] = [], False
        faults = self.faults()
        self.assertTrue(faults and all("webview, run 2: what warmed it" in f for f in faults), faults)

    def test_no_warming_run(self):
        self.make("warm")
        self.runs[0]["warmer"] = None
        self.expect("nothing warmed it")

    # The eye's own proof.

    def test_no_calibration_before_or_after(self):
        for around in ([], self.around["webview"][:1], self.around["webview"][1:], [None, self.around["webview"][1]]):
            self.make("cold")
            self.around["webview"] = around
            self.expect("webview was not calibrated before and after")

    def test_both_calibrations_before(self):
        self.around["webview"][1]["number"] = 2
        self.expect("webview was not calibrated before and after")

    def test_a_calibration_of_the_other_engine(self):
        self.around["webview"][1] = calibration("other", 8)
        self.assertTrue(any("calibration after: the engine is" in f for f in self.faults()))

    def test_a_calibration_that_failed(self):
        frames = self.around["webview"][0]["frames"]
        frames.remove(next(f for f in frames if "GRYM" in f["marks"]))
        frames.remove(next(f for f in frames if "GRYM" in f["marks"]))
        self.expect("webview, calibration before: the eye missed 1 of 5 patches")

    def test_a_missing_frame_at_the_content(self):
        frames = self.runs[1]["frames"]
        place = next(i for i, f in enumerate(frames) if f["marks"])
        del frames[place]
        self.expect("webview, run 2: /a: the eye missed a frame")
        self.make("cold")
        frames = self.runs[1]["frames"]
        del frames[next(i for i, f in enumerate(frames) if f["marks"]) - 1]
        self.expect("webview, run 2: /a: the eye missed a frame")

    # What is told.

    def test_a_difference_smaller_than_its_error_is_none(self):
        found, verdict = judge.compare(self.series(), ROWS, self.known)
        self.assertEqual(list(found), ["covered", "bare"])
        self.assertIn("no difference", verdict)
        self.assertGreaterEqual(found["covered"]["error"], STEP)
        self.make("cold", late=20)
        self.assertEqual(self.faults(), [])
        self.assertIn("no difference", judge.compare(self.series(), ROWS, self.known)[1])

    def test_a_difference_larger_than_its_error(self):
        self.make("cold", late=120)
        self.assertEqual(self.faults(), [])
        self.assertIn("bare is 120 ms earlier", judge.compare(self.series(), ROWS, self.known)[1])

    def test_the_spread_of_the_runs_is_part_of_the_error(self):
        alone = judge.compare(self.series(), ROWS, self.known)[0]["bare"]["error"]
        slow = good(kind="cold", late=100)
        self.runs[2].update(events=slow["events"], frames=slow["frames"])
        self.assertAlmostEqual(judge.compare(self.series(), ROWS, self.known)[0]["bare"]["error"], alone + 50, delta=0.2)


class Milestones(Case):
    def test_the_common_one_is_the_eyes_and_the_engines_keep_their_names(self):
        self.record = good()
        [seen] = judge.milestones(self.record, ROWS)
        self.assertEqual((seen["content"], seen["from_start"], seen["gap"]), (60.0, 70.0, None))
        self.assertEqual(seen["own"], {"commit": 30, "call of webview": 50, "load end": 70})
        self.of("painted")["ms"] += 1000
        self.assertEqual(judge.milestones(self.record, ROWS)[0]["content"], 60.0)


class Calibration(Case):
    def setUp(self):
        self.record = calibration()

    def faults(self):
        return judge.judge_calibration(self.record, "webview", VERSION["webview"], ROWS, TITLES, 400)

    def test_good(self):
        self.assertEqual(self.faults(), [])
        self.assertEqual(judge.eye_lags(self.record), [10] * 5)
        self.assertEqual(judge.held_by(self.record, ROWS, *judge.HELD), 400)
        self.assertAlmostEqual(judge.uncertainty([self.record], ROWS, 400), STEP, delta=0.2)

    def test_a_page_that_was_not_held(self):
        self.assertIn("was measured as 400", "".join(judge.judge_calibration(self.record, "webview", VERSION["webview"], ROWS, TITLES, 0)))
        self.assertEqual(len(judge.judge_held(0, 400)), 1)
        self.assertEqual(len(judge.judge_held(None, 400)), 1)
        self.assertEqual(judge.judge_held(395, 400), [])

    def times(self, *pages):
        """judge.milestones for pages with these times: h is the page held 400 ms, l the one held 800."""
        names = dict(h=judge.HELD[0], l=judge.HELD[1])
        return mock.patch.object(judge, "milestones", lambda record, rows: [dict(request=names[p[0]], content=p[1], gap=p[2] if len(p) > 2 else None) for p in pages])

    def test_like_is_compared_with_like(self):
        """Seen on the Pixel: a page takes longer when another kind came before it. That is the engine's, and not the eye's."""
        with self.times(("h", 900), *[("h", 530), ("l", 932), ("l", 930), ("h", 660)] * 4):
            # The first h of each later four comes after an h of 660, so it is like after like.
            self.assertEqual(judge.held_by(None, ROWS, *judge.HELD), 400)
            self.assertEqual(judge.held_by(None, ROWS, *judge.HELD, alike=False), 336)
            self.assertEqual(len(judge.judge_held(336, 400)), 1)
            self.assertEqual(judge.order_costs(None, ROWS), {judge.HELD[0]: 130, judge.HELD[1]: 2})

    def test_the_wait_measured_wrong_is_seen_by_the_new_rule_too(self):
        with self.times(("h", 900), *[("h", 530), ("l", 800), ("l", 800), ("h", 530)] * 4):
            self.assertEqual(len(judge.judge_held(judge.held_by(None, ROWS, *judge.HELD), 400)), 1)

    def test_too_few_pages_after_their_own_kind(self):
        with self.times(("h", 900), ("h", 530), ("l", 930), ("l", 930), ("h", 530), ("h", 530, "a missing frame"), ("l", 930), ("l", 930)):
            self.assertIsNone(judge.held_by(None, ROWS, *judge.HELD))
            self.assertIsNotNone(judge.held_by(None, ROWS, *judge.HELD, alike=False))

    def test_the_rank_is_the_largest_that_covers_95_in_100(self):
        self.assertEqual([judge.rank(n) for n in range(1, 15)], [0] * 5 + [1] * 3 + [2] * 3 + [3] * 3)
        # Against the definition: every way that so many coins can fall, and how often k or more lie on each side.
        for count in range(1, 15):
            heads = [bin(way).count("1") for way in range(2 ** count)]
            covers = lambda k: sum(k <= h <= count - k for h in heads) / 2 ** count
            k = judge.rank(count)
            self.assertTrue(k == 0 or covers(k) >= 0.95, count)
            self.assertLess(covers(k + 1), 0.95, count)
            if count == 12:
                self.assertAlmostEqual(covers(k), 0.961, 3)

    def test_under_six_values_it_is_a_pointer(self):
        rows = {side: [good(control=side) for _ in range(count)] for side, count in (("", 4), ("bare", 6))}
        for count, word in ((4, True), (6, False)):
            runs = rows[""][:1] * count + rows["bare"]
            with mock.patch.object(judge, "uncertainty", lambda *_: 5):
                verdict = judge.compare(dict(runs=runs, calibrations=dict(webview=[])), ROWS, 400)[1]
            self.assertEqual("a pointer and no proof" in verdict, word, verdict)

    def test_the_error_of_a_median(self):
        self.assertEqual(judge.spread([100, 120, 110, 160]), 30)                                    # the rule of the first session
        self.assertEqual(judge.spread([0, 0, 95, 96, 97, 100, 100, 101, 102, 110, 900, 900]), 10)   # two odd ones at each end do not count

    def test_each_page_comes_once_after_each(self):
        order = judge.each_after_each(judge.WAITS)
        pairs = list(zip(order, order[1:]))
        self.assertEqual((len(pairs), len(set(pairs)), len(order)), (25, 25, 26))

    def test_where_the_time_of_a_page_goes(self):
        """The server's clock is 1000 ms ahead of the phone's. The second page's request leaves 30 ms late, the third's answer is taken 40 ms late."""
        record = good(["/a", "/b", "/spike/quick"])
        pages = judge.pages_of(record, ROWS)
        for page, leave, take in zip(pages, (0, 30, 0), (5, 5, 45)):
            page["document"].update(arrived=page["since"] + 1000 + 10 + leave, answered=page["commit"] + 1000 + 10 - take)
        second, third = judge.journeys(record, ROWS)
        self.assertEqual([round(v) for v in (second["leave"], second["take"], third["leave"], third["take"])], [30, 5, 0, 45])
        self.assertEqual((third["request"], third["before"]), ("/spike/quick", ["/a", "/b"]))

    def test_the_first_of_two_pages_from_another_site(self):
        record = good(["/a", "/b"])
        record["job"]["first_base"] = "http://127.0.0.1:1"
        said = judge.judge_pages(record, "webview", VERSION["webview"], ROWS, TITLES)
        self.assertEqual(said, ["/a: committed ['%s/a']" % BASE])
        next(e for e in record["events"] if e["kind"] == "committed")["address"] = "http://127.0.0.1:1/a"
        self.assertEqual(judge.judge_pages(record, "webview", VERSION["webview"], ROWS, TITLES), [])

    def test_each_page_comes_once_after_each(self):
        ten = ["/%d" % n for n in range(10)]
        turns = [judge.quick_and_slow(ten, turn) for turn in (0, 1)]
        self.assertEqual([order[3::2] for order in turns], [ten, ten])
        for page in ten:
            self.assertEqual({order[order.index(page) - 1] for order in turns}, {"/spike/quick", "/spike/longer"})
        self.assertEqual([order.count("/spike/longer") for order in turns], [5, 5])
        self.assertEqual(judge.quick_and_slow(ten, 2), turns[0])

    def test_the_page_after_a_slow_one(self):
        quick = {"/%d" % n: [100, 110] for n in range(10)}
        slower = lambda count: {page: [200, 210] if n < count else [90, 100] for n, page in enumerate(quick)}
        for count, word in ((10, "later after a slow page, by 100 ms"), (9, "later"), (8, "no difference: 8 of 10"), (2, "no difference"), (1, "sooner"), (0, "sooner")):
            self.assertIn(word, judge.after_slow(quick, slower(count))[1])
        self.assertIn("no difference: 0 of 10", judge.after_slow(quick, quick)[1])
        self.assertIn("only 8 pages", judge.after_slow({p: v for p, v in list(quick.items())[:8]}, slower(10))[1])

    def test_the_apps_own_first_frame_was_dropped(self):
        self.record = good()
        self.assertIsNone(judge.milestones(self.record, ROWS)[0]["gap"])
        self.add(1, kind="note", name="first frame lost", value="")
        self.assertIn("began late", judge.milestones(self.record, ROWS)[0]["gap"])

    def test_every_loss_counts_for_its_engine(self):
        def runs(engine, late, sound):
            made = [good(engine=engine) for _ in range(late + sound)]
            for record in made[:late]:
                record["events"].insert(1, dict(kind="note", name="first frame lost", value="", ms=0, n=1))
            return made
        for late, sound, fails in ((0, 8, False), (1, 7, False), (2, 6, True), (2, 38, False), (3, 37, True)):
            made = runs("other", late, sound) + runs("webview", 0, 8)
            self.assertEqual(judge.losses(made, ROWS), {"other": dict(runs=late + sound, late=late, missed=0), "webview": dict(runs=8, late=0, missed=0)})
            self.assertEqual(judge.judge_losses(made, ROWS), ["other: %d of %d runs began without a confirmed first frame" % (late, late + sound)] if fails else [])

    def test_a_run_that_never_began_and_one_that_the_eye_missed(self):
        never, missed = good(), good()
        never["events"] = never["events"][:1]
        missed["frames"].remove(missed["frames"][missed["frames"].index(judge.pages_of(missed, ROWS)[0]["frame"]) - 1])
        self.assertEqual(judge.losses([never, missed, good()], ROWS), {"webview": dict(runs=3, late=1, missed=1)})

    def test_a_lag_that_varies_makes_every_time_less_sure(self):
        for f in self.record["frames"]:
            if "MYRC" in f["marks"]:
                f["at"] += 25
        self.assertAlmostEqual(judge.uncertainty([self.record], ROWS, 400), STEP + 25, delta=0.2)

    def test_patches_missed_late_or_not_made(self):
        for f in self.record["frames"]:
            f["at"] += 150 if "MYRC" in f["marks"] else 0
        self.expect("missed 1 of 5")
        self.record = calibration()
        self.of("patch")["kind"] = "note"
        self.expect("patches [")

    def test_pages_with_missing_frames_do_not_calibrate(self):
        for page in judge.pages_of(self.record, ROWS):
            if page["request"] == judge.HELD[1]:
                self.record["frames"].remove(page["frame"])
        self.expect("could not be measured")

    def test_another_probe(self):
        self.record["job"]["probe"] = "pages"
        self.expect("no calibration")

    def test_a_line_of_the_eye(self):
        seen = judge.parse_frame("F 5000000000 5003000000 RGBC+MYRG fff6e6,000000 200,995\n")
        self.assertEqual(seen, dict(at=5000.0, read=5003.0, marks=["RGBC", "MYRG"], points=[[255, 246, 230], [0, 0, 0]], shares=[20.0, 99.5]))
        self.assertEqual((judge.parse_frame("F 1 2 - 000000 -")["marks"], judge.parse_frame("F 1 2 - 000000 -")["shares"]), ([], []))

    def test_an_area_in_the_eyes_pixels(self):
        where = dict(screen=[1080, 2400], density=2.0, page=[0, 90, 1080, 2200])
        self.assertEqual(judge.Area("15,0,150,30 EEF1F6~4 90-100").words(where, 360), "10,30,100,50,238,241,246,4")
        self.assertEqual(judge.Area("0,0,3,3 ink 3-60").words(where, 360), "0,30,2,32,34,34,34,110")


class Download(Case):
    def setUp(self):
        self.record = record = good()
        record["events"] = record["events"][:2] + [dict(ms=9, kind="download", address=BASE + "/f", asks_again=True), dict(ms=9, kind="over", how="done"), dict(ms=9, kind="end")]
        for i, e in enumerate(record["events"]):
            e["n"] = i
        record["server"]["requests"] = [entry(i + 1, "/f") for i in range(judge.FILE_REQUESTS)]
        record["server"]["files"] = [dict(number=judge.FILE_REQUESTS, same=True, received="x")]

    def faults(self):
        return judge.judge_download(self.record, "webview", VERSION["webview"], "/f")

    def test_the_file_is_asked_for_twice(self):
        self.assertEqual(self.faults(), [])
        self.record["server"]["requests"].pop()
        self.assertTrue(any("counted 1" in f for f in self.faults()))

    def test_the_first_answer_may_be_dropped_but_not_the_second(self):
        self.record["server"]["requests"][0].update(sent=1, complete=False)
        self.assertEqual(self.faults(), [])
        self.record["server"]["requests"][1].update(sent=1, complete=False)
        self.expect("did not go out whole")

    def test_no_event(self):
        self.of("download")["kind"] = "note"
        self.expect("the engine gave up []")

    def test_another_address_or_way(self):
        self.of("download")["address"] = BASE + "/g"
        self.expect("the engine gave up")
        self.of("download").update(address=BASE + "/f", asks_again=False)
        self.expect("the engine gave up")

    def test_a_failed_answer(self):
        self.record["server"]["requests"][0].update(status="404 Not Found")
        self.assertTrue(any("404" in f for f in self.faults()))

    def test_another_method(self):
        self.record["server"]["requests"][0]["method"] = "POST"
        self.assertTrue(any("POST" in f for f in self.faults()))

    def test_compared_with_another_answer(self):
        self.record["server"]["requests"].append(entry(3, "/other"))
        self.record["server"]["files"][0]["number"] = 3
        text = "\n".join(self.faults())
        self.assertIn("not the one it came from", text)
        self.assertIn("another request: /other", text)

    def test_a_file_from_the_first_answer(self):
        self.record["server"]["files"][0]["number"] = 1
        self.expect("not the one it came from")

    def test_other_bytes(self):
        self.record["server"]["files"][0]["same"] = False
        self.expect("not the one that was sent")
        self.record["server"]["files"][0].update(same=True, received="y")
        self.expect("not the one that was sent")

    def test_no_file(self):
        self.record["server"]["files"] = []
        self.of("over")["how"] = "timeout"
        self.assertEqual(len(self.faults()), 2)

    def test_the_other_engine(self):
        self.of("created")["engine"] = "other"
        self.expect("the engine is")


class Ground(Case):
    def setUp(self):
        self.record = good()

    def faults(self):
        return judge.judge_ground(self.record, ROWS, GREEN)

    def put(self, ms, color):
        self.record["frames"].append(frame(START + ms, color))
        self.record["frames"].sort(key=lambda f: f["at"])

    def test_good(self):
        self.assertEqual(self.faults(), [])
        self.record = good(["/a", "/b"], private=True)
        self.assertEqual(self.faults(), [])

    def test_white_before_the_request_is_the_systems(self):
        self.put(5, WHITE)
        self.assertEqual(self.faults(), [])

    def test_white_first_after_the_request(self):
        self.put(10, WHITE)
        self.expect("(255, 255, 255), not its ground (0 ms after the request)")

    def test_one_white_frame_or_point(self):
        self.put(40, WHITE)
        self.expect("(255, 255, 255), not its ground")
        self.record = good()
        self.put(40, PAPER)
        next(f for f in self.record["frames"] if f["at"] == START + 40)["points"][7] = list(WHITE)
        self.expect("(255, 255, 255), not its ground")

    def test_paper_in_a_private_tab(self):
        self.record["job"]["private"] = True
        self.expect("not its ground")

    def test_the_page_goes_away_and_comes_back(self):
        self.put(80, PAPER)
        self.expect("after its content the page was gone")

    def test_never_seen(self):
        self.record["frames"] = []
        self.expect("never seen")


class Disk(Case):
    def setUp(self):
        self.record = good(["/n"], private=True, word="keeperx")
        self.disk = dict(kind="disk", files=9, bytes=99, found=[], unread=[], stores=[])
        self.add(-1, **self.disk)
        self.disk = self.of("disk")

    def faults(self):
        return judge.judge_disk(self.record, "keeperx")

    def test_good(self):
        self.assertEqual(self.faults(), [])
        self.assertEqual(judge.findings(self.record, True), [])

    def test_not_searched(self):
        self.disk["kind"] = "note"
        self.expect("not searched")

    def test_searched_for_another_word(self):
        self.record["job"]["word"] = ""
        self.expect("not searched")

    def test_nothing_read(self):
        self.disk["files"] = 0
        self.expect("read no file")

    def test_what_is_left_is_told(self):
        self.disk.update(found=["app/log"], stores=["private-1-1"])
        self.assertEqual(judge.findings(self.record, False), ["the word is in app/log"])
        self.assertEqual(len(judge.findings(self.record, True)), 2)

    def test_the_word_must_have_been_written(self):
        self.assertEqual(len(judge.judge_kept(self.record, "/n")), len(judge.KEPT))
        for name in judge.KEPT:
            for bad in ("SecurityError", False, None):
                self.keep(**{name: bad})
                self.expect("no verdict: the word was not kept in %s: %s" % (name, bad), judge.judge_kept(self.record, "/n"))
        self.keep()
        self.assertEqual(judge.judge_kept(self.record, "/n"), [])

    def keep(self, **other):
        kept = dict(dict.fromkeys(judge.KEPT, True), **dict(other, kind="kept"))
        self.record["server"]["notes"] = [dict(number=2, page=BASE + "/n", text=json.dumps(kept))]


class Parts(unittest.TestCase):
    def test_how_busy_a_device_is(self):
        first = "cpu  100 0 100 1000 0 0 0 0 0 0\ncpu0 1 1 1 1"
        self.assertAlmostEqual(judge.busy(first, "cpu  110 0 110 1160 20 0 0 0 0 0\n"), 0.1)
        self.assertAlmostEqual(judge.busy(first, "cpu  200 0 200 1000 0 0 0 0 0 0\n"), 1.0)

    def test_parse_and_title(self):
        self.assertEqual(judge.parse(['r1 {"n": 0}', 'r2 {"n": 0}', "", "--------- beginning of main"], "r1"), [{"n": 0}])
        self.assertEqual(judge.title_of("<title>Q&amp;A</title>"), "Q&A")

    def test_the_good_record_is_left_alone(self):
        record = good(["/a", "/b"])
        before = copy.deepcopy(record)
        judge.judge_pages(record, "webview", VERSION["webview"], ROWS, TITLES)
        judge.judge_ground(record, ROWS, GREEN)
        self.assertEqual(record, before)

    def test_the_rows_that_are_loaded(self):
        rows = judge.fixtures((Path(__file__).resolve().parent.parent / "reference-pages.tsv").read_text())
        self.assertEqual(sum(r.kind == "page" for r in rows.values()), 10)
        self.assertEqual(rows["/video"].media, ["/media-clip.mp4"])
        self.assertEqual(rows["/checkout-frame"].whole, ["/checkout-card"])
        self.assertTrue(all(1 <= len(r.areas) <= 2 for r in rows.values() if r.kind != "download"))
        self.assertEqual({r.kind for r in rows.values()}, {"page", "extra", "download", "own"})


if __name__ == "__main__":
    unittest.main()
