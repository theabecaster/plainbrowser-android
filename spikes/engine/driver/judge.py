"""Judges runs of the spike. A run's record holds the job, the app's events, the server's log and what the eye saw on the screen.

A rule gives a line for each fault, and no line means that the run can be used. What the engine is like (`findings`, `milestones`)
is told apart from that: a run that shows a bad engine is a good run.
"""
import html
import json
import re
from math import comb
from statistics import median

GROUND = {False: (0xFF, 0xF6, 0xE6), True: (0, 0, 0)}
FILE_REQUESTS = 2                               # WebView drops the response, so the app asks again
ENGINE_REQUESTS = ("/favicon.ico",)             # the engine's own, never named by a page
FLOOR = {                                       # docs/plan/02, 2.2: Plain does not run without these
    "JS_INJECTION_IN_FRAME_AND_WORLD", "WEB_MESSAGE_LISTENER", "DOCUMENT_START_SCRIPT", "MULTI_PROFILE", "NAVIGATION_LISTENER",
    "DELETE_BROWSING_DATA", "VISUAL_STATE_CALLBACK", "USER_AGENT_METADATA", "WEB_VIEW_RENDERER_CLIENT_BASIC_USAGE",
    "SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST",
}
KEPT = ("cookie", "local", "session", "indexed", "cache", "worker")     # every store of pages/keeper.html
COLORS = {"ink": ((0x22, 0x22, 0x22), 110), "light": ((0xFF, 0xFF, 0xFF), 110)}
EYE_LAG = 100                                   # ms: an eye slower than this is no use
GAP = 1.5                                       # frames of the display: more than this between two pictures, and one was missed
HELD = ("/spike/held", "/spike/longer")         # the same page with two waits that the server makes. Not one without a wait: the engine's own
                                                # preparation runs while it waits, so a page that waits comes less than its wait later
LOST = (0.05, 2)                                # a series fails when it lost more than this share of its first frames, and at least so many
QUIET = 0.15                                    # how much of all its cores a resting device may use
HELD_SLACK = 60                                 # ms: how far the measured wait may be from the known one


class Area:
    """A part of a page's own content: its place in CSS pixels, its colour, and how much of it has that colour, in per cent."""

    def __init__(self, text):
        self.text = text.strip()
        place, color, share = self.text.split()
        self.place = [int(n) for n in place.split(",")]
        code, _, by = color.partition("~")
        self.color, self.by = COLORS[code] if code in COLORS else (tuple(int(code[i:i + 2], 16) for i in (0, 2, 4)), int(by))
        self.least, self.most = (int(n) for n in share.split("-"))

    def words(self, where, width):
        """For the eye: in the pixels of a mirror `width` wide. where: the app's `first frame`."""
        scale, (left, top) = width / where["screen"][0], where["page"][:2]
        spots = [round((n * where["density"] + (top if i % 2 else left)) * scale) for i, n in enumerate(self.place)]
        return ",".join(map(str, [*spots, *self.color, self.by]))


class Fixture:
    """A row of reference-pages.tsv."""

    def __init__(self, line):
        self.request, self.kind, needs, areas, self.purpose = line.rstrip("\n").split("\t")
        self.areas = [Area(a) for a in areas.split(";") if a.strip()]
        self.whole, self.media, self.maybe, self.notes = [], [], [], []
        for need in needs.split():
            mark, _, name = need.rpartition(":")
            {"": self.whole, "media": self.media, "maybe": self.maybe, "note": self.notes}[mark].append(name)


def fixtures(text):
    return {f.request: f for f in (Fixture(line) for line in text.splitlines() if line and not line.startswith("#"))}


def parse(lines, run):
    """The events of a run from log lines; other runs and other apps are left out."""
    events = []
    for line in lines:
        head, _, rest = line.strip().partition(" ")
        if head == run:
            events.append(json.loads(rest))
    return events


def parse_frame(line):
    """A line of the eye: when the frame was put together (ms of the uptime clock), the marks on it, the colours of the page area."""
    _, made, read, marks, points, shares = line.split()
    return dict(at=int(made) / 1e6, read=int(read) / 1e6, marks=[] if marks == "-" else marks.split("+"),
                points=[[int(p[i:i + 2], 16) for i in (0, 2, 4)] for p in points.split(",")],
                shares=[] if shares == "-" else [int(n) / 10 for n in shares.split(",")])


def title_of(markup):
    found = re.search(r"<title>(.*?)</title>", markup, re.S)
    return html.unescape(found.group(1)) if found else ""


def of(events, kind):
    return [e for e in events if e["kind"] == kind]


def split_pages(events):
    """[(request, its events from `page` to `closed`)], in the order of loading. An address may come more than once."""
    pages, now = [], None
    for event in events:
        if event["kind"] == "page":
            now = []
            pages.append((event["request"], now))
        if now is not None:
            now.append(event)
        if event["kind"] == "closed":
            now = None
    return pages


# One run.

def judge_run(record, engine, version):
    """What every run must show, whatever it was for: whole records, and the engine and version that were asked for."""
    events, server, job, faults = record["events"], record["server"], record["job"], []
    if [e["n"] for e in events] != list(range(len(events))):
        faults.append("the record has a gap or a line twice: %s" % [e["n"] for e in events])
    if not events or events[-1]["kind"] != "end" or len(of(events, "end")) != 1:
        faults.append("the run did not end")
    if server.get("whole") is not True:
        faults.append("the server's log was taken before all its answers had ended")
    created, ready = of(events, "created"), of(events, "ready")
    if [e.get("engine") for e in created] != [engine]:
        faults.append("the engine is %s, not %s" % ([e.get("engine") for e in created], engine))
    if not version or len(ready) != 1 or ready[0].get("version") != version:
        faults.append("the version is %s, not %s" % ([e.get("version") for e in ready], version))
    for e in ready[:1]:
        there = {name for name, is_there in e.get("floor", {}).items() if is_there is True}
        if there != FLOOR:
            faults.append("features of the floor are missing: %s" % " ".join(sorted(FLOOR - there)) if FLOOR - there
                          else "features nobody asked for: %s" % " ".join(sorted(there - FLOOR)))
    if job.get("private"):
        ended = of(events, "private ended")
        if len(ended) != 1:
            faults.append("the private session was not ended")
        elif ended[0]["how"] != "done":
            faults.append("the end of the private session failed: %s after %s tries" % (ended[0]["means"], ended[0]["tries"]))
        elif any(e["n"] > ended[0]["n"] for e in of(events, "closed")):
            faults.append("the private session ended before its last tab")
        begun, pages = of(events, "private begun"), of(events, "page")
        if len(begun) != 1 or pages and begun[0]["n"] > pages[0]["n"]:
            faults.append("no private tab stayed open over the whole work")
    return faults + judge_kind(record)


def judge_kind(record):
    """The app says itself what kind of start it was: a run that is not of its kind must not count as one."""
    kind = record["job"].get("kind")
    created = (of(record["events"], "created") or [{}])[0]
    start, ran = created.get("start"), created.get("ran_before")
    if kind == "new" and (start != 1 or ran is not False):
        return ["not a new install: start %s of its process, ran before: %s" % (start, ran)]
    if kind == "cold" and (start != 1 or ran is not True):
        return ["not a cold start of a used app: start %s of its process, ran before: %s" % (start, ran)]
    if kind == "warm":
        warmer = record.get("warmer")
        if not warmer:
            return ["not a warm start: nothing warmed it"]
        before = (of(warmer["events"], "created") or [{}])[0]
        if start != 2 or before.get("start") != 1 or not created.get("pid") or before.get("pid") != created["pid"] or created.get("after") != warmer["job"]["run"]:
            return ["not a warm start: start %s of process %s after run %r; what warmed it was run %r in process %s" % (
                start, created.get("pid"), created.get("after"), warmer["job"]["run"], before.get("pid"))]
    return [] if kind in ("", "new", "cold", "warm") else ["a run of an unknown kind: %r" % kind]


def is_whole_get(entry, status="200"):
    return entry["method"] == "GET" and entry["status"].startswith(status) and entry["complete"] and entry["sent"] == entry["size"] \
        and not any(h.lower().startswith("range:") for h in entry["headers"])


def said(entry):
    return "%s %s, %d of %d bytes%s" % (entry["method"], entry["status"], entry["sent"], entry["size"],
                                        ", in parts" if any(h.lower().startswith("range:") for h in entry["headers"]) else "")


def seen_first(record, mark, since, until):
    """The frame that shows this mark first, between two times of the uptime clock."""
    return next((f for f in record["frames"] if since <= f["at"] <= until and mark in f["marks"]), None)


def shows(record, frame, row):
    """Every area of the page's own content is on this frame."""
    if not row.areas:
        return False
    shares = dict(zip(record["areas"], frame["shares"]))
    return all(a.least <= shares.get(a.text, -1) <= a.most for a in row.areas)


def pages_of(record, rows):
    """For each page that was loaded: its events, the document that the server answered it with, `marked`, the first frame with that
    answer's mark, and `frame`, the first one that also has the page's own content."""
    events, asked, found = record["events"], {}, []
    start = (of(events, "created") or [{}])[0].get("from", 0)
    for request, seen in split_pages(events):
        entries = [e for e in record["server"]["requests"] if e["request"] == request]
        place = asked[request] = asked.get(request, -1) + 1
        document = entries[place] if place < len(entries) else None
        since, closed, committed = start + seen[0]["ms"], of(seen, "closed"), of(seen, "committed")
        marked = frame = None
        if document and document.get("mark") and closed:
            until = start + closed[0]["ms"]
            marked = seen_first(record, document["mark"], since, until)
            frame = next((f for f in record["frames"] if since <= f["at"] <= until and document["mark"] in f["marks"] and shows(record, f, rows[request])), None)
        found.append(dict(request=request, events=seen, document=document, marked=marked, frame=frame, since=since, start=start,
                          commit=start + committed[0]["ms"] if committed else None))
    return found


def gap_at(record, page):
    """Why the time of this page's content is not known: a picture is missing right before it, or the one before that."""
    if began_late(record):
        return "%s: the app's own first frame was not confirmed, so the run began late" % page["request"]
    frames, interval = record["frames"], 1000 / page["events"][0]["hertz"]
    place = next(i for i, f in enumerate(frames) if f is page["frame"])
    steps = [round(b["at"] - a["at"], 1) for a, b in zip(frames[max(0, place - 2):place], frames[max(0, place - 2) + 1:place + 1])]
    if len(steps) < 2 or max(steps) > GAP * interval:
        return "%s: the eye missed a frame at the content: steps of %s ms, a frame each %.1f ms" % (page["request"], steps, interval)
    return None


def judge_pages(record, engine, version, rows, titles):
    """rows: the fixtures by request; titles: request -> the title in the saved page."""
    faults, requests, base = judge_run(record, engine, version), record["job"]["requests"], record["job"]["base"]
    loaded = pages_of(record, rows)
    if [p["request"] for p in loaded] != requests:
        faults.append("loaded %s, not %s" % ([p["request"] for p in loaded], requests))
    if not record["frames"]:
        faults.append("the eye saw nothing at all")
    for n, page in enumerate(loaded):
        request, seen, document = page["request"], page["events"], page["document"]

        def fault(text):
            faults.append("%s: %s" % (request, text))

        def first(kind):
            return next(iter(of(seen, kind)), None)

        over = first("over")
        if not over or over["how"] != "done":
            fault("did not load: %s" % (over["how"] if over else "no end"))
        for bad in ("failed", "gone"):
            if first(bad):
                fault("%s: %s" % (bad, first(bad)["reason"]))
        commits = [e["address"] for e in of(seen, "committed")]
        if commits != [(n % 2 == 0 and record["job"].get("first_base") or base) + request]:
            fault("committed %s" % commits)
        shown = [e["title"] for e in of(seen, "titled")]
        if not shown or shown[-1] != titles[request]:
            fault("title %r, not %r" % (shown[-1] if shown else None, titles[request]))
        painted, committed = first("painted"), first("committed")
        if not painted or painted["ground"] or not committed or painted["n"] < committed["n"]:
            fault("the ground did not give way to the page's first drawing")
        ends = of(seen, "finished")
        if len(ends) != 1:
            fault("finished %d times" % len(ends))
        elif not ends[0]["ok"]:
            fault("the load ended with an error")
        elif committed and ends[0]["n"] < committed["n"]:
            fault("the load ended before its commit")
        if document and not document.get("mark"):
            fault("the server put no mark into the answer")
        elif document and not page["marked"]:
            fault("its content was never seen on the screen (mark %s)" % document["mark"])
        elif document and not page["frame"]:
            fault("the mark was on the screen, but never the page's own content: %s" % best(record, page, rows[request]))
        elif document and (page["commit"] is None or page["marked"]["at"] < page["commit"]):
            fault("it was on the screen before its commit")
    return faults + judge_requests(record, requests, rows)


def best(record, page, row):
    """What the areas had at most while the mark was there, for the one who looks for the reason."""
    frames = [f for f in record["frames"] if page["document"]["mark"] in f["marks"]]
    most = {name: max((f["shares"][i] for f in frames if i < len(f["shares"])), default=None) for i, name in enumerate(record["areas"])}
    return "; ".join("%s: %s %%" % (a.text, most.get(a.text)) for a in row.areas) or "its row names none"


def judge_requests(record, requests, rows):
    """Exactly what the pages must ask for, and nothing that no row names."""
    entries, faults = record["server"]["requests"], []
    left = [e for e in entries if e["request"] not in ENGINE_REQUESTS]
    for request in dict.fromkeys(requests):
        row, times = rows[request], requests.count(request)
        for target in [request] + row.whole:
            asked = [e for e in left if e["request"] == target]
            left = [e for e in left if e["request"] != target]
            if len(asked) != times:
                faults.append("%s: the server counted %d requests, not %d" % (target, len(asked), times))
            faults += ["%s: not a whole answer to a GET: %s" % (target, said(e)) for e in asked if not is_whole_get(e)]
        for target in row.media:
            asked = [e for e in left if e["request"] == target]
            left = [e for e in left if e["request"] != target]
            # In parts, and an engine may leave one early. But some of it must have come, and all of it as a success.
            if not any(e["method"] == "GET" and e["sent"] > 0 for e in asked):
                faults.append("%s: nothing of it was asked for" % target)
            faults += ["%s: %s" % (target, said(e)) for e in asked if e["method"] != "GET" or not e["status"].startswith(("200", "206"))]
        for target in row.maybe:
            faults += ["%s: %s" % (target, said(e)) for e in left if e["request"] == target and not is_whole_get(e)]
            left = [e for e in left if e["request"] != target]
        if row.notes:
            kinds = [n["kind"] for n in notes_of(record, request)]
            faults += ["%s: the page did not report %r, only %s" % (request, kind, kinds) for kind in row.notes if kinds.count(kind) != times]
            told = {n["number"] for n in record["server"]["notes"] if page_of(n) == request}
            left = [e for e in left if e["number"] not in told]
    return faults + ["%s: no row of reference-pages.tsv names it (%s)" % (e["request"], said(e)) for e in left]


def page_of(note):
    return re.sub(r"^https?://[^/]+", "", note["page"] or "")


def notes_of(record, request):
    return [json.loads(n["text"]) for n in record["server"]["notes"] if page_of(n) == request]


def judge_download(record, engine, version, request):
    faults, base = judge_run(record, engine, version), record["job"]["base"]
    over = of(record["events"], "over")
    if [e["how"] for e in over] != ["done"]:
        faults.append("the file did not arrive: %s" % ([e["how"] for e in over] or "no end"))
    given = of(record["events"], "download")
    wanted = [(base + request, True)]
    if [(e["address"], e["asks_again"]) for e in given] != wanted:
        faults.append("the engine gave up %s, not %s" % ([(e["address"], e["asks_again"]) for e in given], wanted))
    entries = [e for e in record["server"]["requests"] if e["request"] not in ENGINE_REQUESTS]
    asked = [e for e in entries if e["request"] == request]
    if len(asked) != FILE_REQUESTS:
        faults.append("the server counted %d requests for the file, not %d" % (len(asked), FILE_REQUESTS))
    faults += ["another request: %s, %s" % (e["request"], said(e)) for e in entries if e["request"] != request]
    faults += ["the file was asked for with %s" % said(e) for e in asked if e["method"] != "GET" or not e["status"].startswith("200")]
    files = record["server"]["files"]
    if len(files) != 1:
        return faults + ["%d files were compared, not 1" % len(files)]
    # The last request is the one whose answer is saved.
    source = next((e for e in asked if e["number"] == files[0]["number"]), None)
    if not source or source is not asked[-1]:
        faults.append("the file was compared with answer %s, which is not the one it came from" % files[0]["number"])
    elif not is_whole_get(source):
        faults.append("the file's answer did not go out whole: %s" % said(source))
    if not files[0]["same"] or source and files[0]["received"] != source["sha256"]:
        faults.append("the file is not the one that was sent")
    return faults


def near(color, wanted, by=3):
    return all(abs(a - b) <= by for a, b in zip(color, wanted))


def judge_ground(record, rows, page_color):
    """Every frame from the request of the tab to the page's content shows the ground, and every one after it the page."""
    faults, ground = [], GROUND[bool(record["job"].get("private"))]
    for page in pages_of(record, rows):
        frame, closed = page["frame"], of(page["events"], "closed")
        if not frame or not closed:
            faults.append("%s: its content was never seen, so nothing is known of its ground" % page["request"])
            continue
        before = [f for f in record["frames"] if page["since"] <= f["at"] < frame["at"]]
        after = [f for f in record["frames"] if frame["at"] <= f["at"] < page["start"] + closed[0]["ms"]]
        if not before:
            faults.append("%s: the tab's ground was never seen" % page["request"])
        for text, frames, wanted in (("before the page's content the tab showed %s, not its ground", before, ground), ("after its content the page was gone: %s", after, page_color)):
            other = next(((f, c) for f in frames for c in f["points"] if not near(c, wanted)), None)
            if other:
                faults.append("%s: %s (%.0f ms after the request)" % (page["request"], text % (tuple(other[1]),), other[0]["at"] - page["since"]))
    return faults


# What is measured.

def milestones(record, rows):
    """For each page, in ms: `content` is the common one, from the eye. `own` are the engine's calls under their own names."""
    found = []
    for page in pages_of(record, rows):
        since = page["events"][0]["ms"]
        own = {}
        for e in page["events"]:
            name = {"painted": e.get("by"), "committed": "commit", "finished": "load end", "note": e.get("name")}.get(e["kind"])
            if name:
                own.setdefault(name, e["ms"] - since)
        frame = page["frame"]
        found.append(dict(request=page["request"], own=own, content=round(frame["at"] - page["since"], 1) if frame else None,
                          from_start=round(frame["at"] - page["start"], 1) if frame else None, gap=gap_at(record, page) if frame else None))
    return found


def eye_lags(record):
    """For each patch the app put up itself: ms from the frame's hand-over to the frame in which the eye has it."""
    start = of(record["events"], "created")[0]["from"]
    lags = []
    for e in of(record["events"], "patch"):
        frame = seen_first(record, e["code"], start + e["ms"] - 50, start + e["ms"] + EYE_LAG)
        lags.append(round(frame["at"] - start - e["ms"], 1) if frame else None)
    return lags


def judge_patches(record):
    """Each is up for two frames at most, so an eye that skips frames is found out."""
    lags, codes = eye_lags(record), [e["code"] for e in of(record["events"], "patch")]
    if codes != record["job"].get("patches") or len(codes) < 5:
        return ["patches %s, not %s" % (codes, record["job"].get("patches"))]
    return ["the eye missed %d of %d patches" % (lags.count(None), len(lags))] if None in lags else []


def by_the_page_before(record, rows):
    """(the page before, the page) -> the times of its content, in ms. The first page pays for the start and does not count, nor does one
    whose time is not known."""
    seen, found = milestones(record, rows), {}
    for before, m in zip(seen, seen[1:]):
        if m["content"] is not None and not m["gap"]:
            found.setdefault((before["request"], m["request"]), []).append(m["content"])
    return found


def held_by(record, rows, plain, held, alike=True):
    """How much later the held page's content comes than the plain one's, in ms: each only where a page of its own kind came before, since a
    page after another kind can take longer in the engine itself (seen on the Pixel, 2026-12-27: 400 ms after 800 came 130 ms later than
    after 400). alike=False is the rule before that day, one median over all. Two of each must be left."""
    at = {name: [v for (before, page), values in by_the_page_before(record, rows).items() for v in values
                 if page == name and (before == name or not alike)] for name in (plain, held)}
    if len(at[plain]) < 2 or len(at[held]) < 2:
        return None
    return round(median(at[held]) - median(at[plain]), 1)


def order_costs(record, rows):
    """page -> how much later its content comes after the other kind of page than after its own, in ms: the engine's own, not the eye's."""
    at = {pair: median(values) for pair, values in by_the_page_before(record, rows).items()}
    return {page: round(ms - at[page, page], 1) for (before, page), ms in at.items() if before != page and (page, page) in at}


def judge_held(measured, known):
    if measured is None:
        return ["the held page could not be measured: too few pages without a missing frame"]
    if abs(measured - known) > HELD_SLACK:
        return ["a page held back by %d ms was measured as %s ms later" % (known, measured)]
    return []


def judge_calibration(record, engine, version, rows, titles, known):
    faults = judge_pages(record, engine, version, rows, titles) + judge_patches(record)
    if record["job"]["probe"] != "calibrate":
        faults.append("this run is no calibration")
    return faults + judge_held(held_by(record, rows, *HELD), known)


def busy(first, second):
    """How much of all cores was in use between two readings of /proc/stat. Not the load average: a phone at rest has a high one."""
    (a, b) = ([int(n) for n in text.splitlines()[0].split()[1:9]] for text in (first, second))
    spent = [y - x for x, y in zip(a, b)]
    return 1 - (spent[3] + spent[4]) / max(1, sum(spent))


def began_late(record):
    """Android never confirmed the app's own first frame, or only after it was asked again."""
    return not of(record["events"], "first frame") or any(e.get("name") == "first frame lost" for e in of(record["events"], "note"))


def losses(records, rows):
    """engine -> its runs, how many began late, and in how many the eye missed a frame at a page's content. Every run that was started,
    also those that were done again: an engine that loses many frames is a result."""
    found = {}
    for record in records:
        count = found.setdefault(record["engine"], dict(runs=0, late=0, missed=0))
        late = began_late(record)
        count["runs"] += 1
        count["late"] += late
        count["missed"] += not late and any(m["gap"] for m in milestones(record, rows))
    return found


def judge_losses(records, rows):
    share, least = LOST
    return ["%s: %d of %d runs began without a confirmed first frame" % (engine, n["late"], n["runs"])
            for engine, n in sorted(losses(records, rows).items()) if n["late"] >= least and n["late"] > share * n["runs"]]


def side(record):
    """What a series compares: the engine with its cover and without."""
    return record["job"]["control"] or "covered"


def cover(record, rows):
    """(from the request to the call that takes the tab's cover away, from there to the content on the screen), in ms, of the run's page."""
    page = pages_of(record, rows)[0]
    lifted = next(e["ms"] for e in page["events"] if e["kind"] == "painted")
    return lifted - page["events"][0]["ms"], round(page["frame"]["at"] - page["start"] - lifted, 1)


def judge_series(series, versions, rows, titles, known):
    """series: `runs`, the records in the order they ran; `calibrations`: engine -> the record before them and the one after.
    Only like is compared with like, neither side has the better places, and what measures is measured itself."""
    runs, faults = series["runs"], []
    sides = [side(r) for r in runs]
    for place, record in enumerate(runs):
        name, version = "%s, run %d: " % (record["engine"], place + 1), versions[record["engine"]]
        faults += [name + f for f in judge_pages(record, record["engine"], version, rows, titles)]
        if record["job"]["kind"] == "warm" and record.get("warmer"):
            faults += [name + "what warmed it: " + f for f in judge_pages(record["warmer"], record["engine"], version, rows, titles)]
        seen = milestones(record, rows)
        if len(seen) != 1 or seen[0]["content"] is None:
            faults.append(name + "no content on the screen")
        elif seen[0]["gap"]:
            faults.append(name + seen[0]["gap"])
    kinds = {r["job"]["kind"] for r in runs}
    if len(kinds) != 1 or not kinds <= {"new", "cold", "warm"}:
        faults.append("kinds of runs are mixed: %s" % sorted(kinds))
    if len({json.dumps([r["job"][k] for k in ("probe", "requests", "private", "hold_ms")]) for r in runs}) != 1:
        faults.append("the runs did different work")
    if len({r["engine"] for r in runs}) != 1 or set(sides) != {"covered", "bare"}:
        faults.append("this is not one engine with its cover and without: %s" % " ".join(sides))
    if len({r["job"]["base"] for r in runs}) != len(runs):
        faults.append("two runs had the same origin")
    first = sides[0] if sides else ""
    if len(runs) < 4 or len(runs) % 4 or len(set(sides)) != 2 or any(
            [e == first for e in sides[i:i + 4]] not in ([True, False, False, True], [False, True, True, False]) for i in range(0, len(runs), 4)):
        faults.append("the order is not ABBA: %s" % " ".join(sides))
    for engine in sorted({r["engine"] for r in runs}):
        around = series["calibrations"].get(engine, [])
        if len(around) != 2 or not all(around) or not around[0]["number"] < min(r["number"] for r in runs) or not around[1]["number"] > max(r["number"] for r in runs):
            faults.append("%s was not calibrated before and after" % engine)
            continue
        for when, record in zip(("before", "after"), around):
            faults += ["%s, calibration %s: %s" % (engine, when, f) for f in judge_calibration(record, engine, versions[engine], rows, titles, known)]
    return faults


def uncertainty(records, rows, known):
    """Of one time of this engine, in ms, from its calibrations: a frame of the display, how much the eye's lag varies, and how far off
    the held page came out."""
    interval = max(1000 / e["hertz"] for r in records for e in of(r["events"], "page"))
    lags = [lag for r in records for lag in eye_lags(r)]
    return interval + max(lags) - min(lags) + max(abs(held_by(r, rows, *HELD) - known) for r in records)


def rank(count):
    """The largest k for which the true median lies between the k-th smallest and the k-th largest of so many values in at least 95 % of cases:
    each value is above it or below it like a coin. 0: there is none, below 6 values."""
    k, outside = 0, 0
    while True:
        outside += 2 * comb(count, k) / 2 ** count
        if outside > 0.05 or 2 * k >= count:
            return k
        k += 1


def spread(values):
    """How far the median may be off by chance: to the farther end of the range that `rank` gives. Below 6 values half of the whole range, which
    proves nothing."""
    k = rank(len(values))
    if k == 0:
        return (max(values) - min(values)) / 2
    inside, middle = sorted(values)[k - 1:len(values) - k + 1], median(values)
    return max(middle - inside[0], inside[-1] - middle)


def compare(series, rows, known):
    """side -> its values, their median and how exact that is; and the verdict. Only for a series without a fault."""
    found = {}
    for name in sorted({side(r) for r in series["runs"]}, reverse=True):
        runs = [r for r in series["runs"] if side(r) == name]
        values = [milestones(r, rows)[0]["from_start"] for r in runs]
        method = uncertainty(series["calibrations"][runs[0]["engine"]], rows, known)
        chance = spread(values)
        found[name] = dict(values=values, median=median(values), method=method, spread=chance, error=method + chance)
    (a, x), (b, y) = found.items()
    apart, error = abs(x["median"] - y["median"]), x["error"] + y["error"]
    few = min(len(x["values"]), len(y["values"]))
    weight = "" if rank(few) else "; a pointer and no proof: only %d values of one side" % few
    if apart <= error:
        return found, "no difference (%.0f ms apart, and they could be %.0f ms off)%s" % (apart, error, weight)
    return found, "%s is %.0f ms earlier, give or take %.0f%s" % (a if x["median"] < y["median"] else b, apart, error, weight)


# What a page before costs the page after it. Findings about the engine: they fail nothing but a run that proves nothing.

WAITS = ["/spike/quick", "/spike/wait100", "/spike/wait200", "/spike/held", "/spike/longer"]


def each_after_each(pages):
    """An order in which every page comes once after every page, itself too. The first one only begins it."""
    left, way, at = {p: list(pages) for p in pages}, [], [pages[0]]
    while at:
        if left[at[-1]]:
            at.append(left[at[-1]].pop())
        else:
            way.append(at.pop())
    return way[::-1]


def journeys(record, rows):
    """For each page whose content's time is known, but the first: the pages before it, its content's time, and where the time went, in ms.
    `leave`: from being asked for until the server has the request; `take`: from the answer's first byte to the commit. The server has a clock of
    its own, so both are told against the run's shortest `leave`: only their differences within a run mean something."""
    pages, seen, found = pages_of(record, rows), milestones(record, rows), []
    apart = min((p["document"]["arrived"] - p["since"] for p in pages if p["document"]), default=0)
    for n in range(1, len(pages)):
        page, m = pages[n], seen[n]
        if m["content"] is None or m["gap"] or page["commit"] is None:
            continue
        found.append(dict(request=page["request"], before=[p["request"] for p in pages[max(0, n - 2):n]], content=m["content"],
                          leave=page["document"]["arrived"] - page["since"] - apart, take=page["commit"] + apart - page["document"]["answered"]))
    return found


def quick_and_slow(pages, turn):
    """Each page after the quick page or the one of 800 ms, by turns; the next turn swaps them. The first pair pays for the process's start."""
    order = ["/spike/quick", "/spike/quick"]
    for n, page in enumerate(pages):
        order += [HELD[1] if (n + turn) % 2 else "/spike/quick", page]
    return order


def after_slow(quick, slow):
    """page -> its times after a quick page, and after a slow one. Whether a slow page makes the next one later, or sooner: the medians of at
    least nine pages, and all but at most one the same way. By chance that comes in less than one of 25 cases."""
    apart = {page: median(slow[page]) - median(quick[page]) for page in quick if quick[page] and slow.get(page)}
    if len(apart) < 9:
        return apart, "no verdict: only %d pages have both times" % len(apart)
    later = sum(ms > 0 for ms in apart.values())
    sooner = sum(ms < 0 for ms in apart.values())
    if max(later, sooner) < len(apart) - 1:
        return apart, "no difference: %d of %d pages come later after a slow page" % (later, len(apart))
    return apart, "a page comes %s after a slow page, by %.0f ms (median of %d pages, %.0f to %.0f)" % (
        "later" if later > sooner else "sooner", abs(median(apart.values())), len(apart), min(apart.values()), max(apart.values()))


def judge_kept(record, request):
    """Every store took the word and gave it back. Else the disk says nothing."""
    note = next((n for n in notes_of(record, request) if n["kind"] == "kept"), {})
    return ["no verdict: the word was not kept in %s: %s" % (name, note.get(name)) for name in KEPT if note.get(name) is not True]


def covered(text):
    """What `dumpsys window` says lies over the apps, or None. An app's own window is named after its activity, with a slash; the shade, the
    lock screen and the system's dialogs are not. Of an app that is not ours the name is never given."""
    names = [n for n in re.findall(r"mCurrentFocus=(?:Window\{\S+ \S+ )?([^}\n]+)", text) if n != "null"]
    if any("/" in n for n in names):
        return None
    return "the notification shade" if "NotificationShade" in names else "a window of the system" if names else "something that the system does not name"


def strangers(requests):
    """What was asked of a server that no browser knows yet."""
    said = {(r["method"], r["request"], next((h.split(": ", 1)[1] for h in r["headers"] if h.lower().startswith("user-agent: ")), "none")) for r in requests}
    return ["%s %s, User-Agent: %s" % words for words in sorted(said)]


def judge_disk(record, word):
    disk = of(record["events"], "disk")
    if len(disk) != 1 or record["job"].get("word") != word or not word:
        return ["the disk was not searched for the word"]
    return [] if disk[0]["files"] > 0 else ["the search of the disk read no file"]


def findings(record, after_restart):
    """What a private session left: probe 7's pass mark (docs/plan/02, 6.1). A line here is the engine's, not the run's."""
    found = []
    for disk in of(record["events"], "disk"):
        found += ["the word is in %s" % path for path in disk["found"]]
        if after_restart:
            found += ["the private store %s is still there" % name for name in disk["stores"]]
        found += ["not read: %s" % path for path in disk["unread"]]
    return found + ["%s could not be removed" % name for e in of(record["events"], "old stores") for name in e["failed"]]
