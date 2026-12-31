"""What the numbers of Macrobenchmark mean (docs/plan/01, 2.13): which metrics a change can move, the values of a result file, the device gate with
its ratchet, the check of an A/A, the rows of docs/perf-log.md. No phone and no process here: scripts/lib/perf.py has those.

The verdict of an A/B is not here either: contract/tools/perf_ab.py, the iPhone's own, decides it."""
import importlib.util
import itertools
import json
import math
import re
import statistics
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BUDGETS = ROOT / "perf/budgets.json"
LOG = ROOT / "docs/perf-log.md"
PACKAGE = "com.plainbrowser.benchmark"
# An A/A whose sides are swapped in some rounds is still an A/A: at most so many of these may come out worse or better (proposal, accepted 2026-12-28).
SWAPS_ALLOWED = 0.05

_spec = importlib.util.spec_from_file_location("perf_ab", ROOT / "contract/tools/perf_ab.py")
perf_ab = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(perf_ab)


class Unreadable(Exception):
    """A result that does not hold what the run was for."""


def built(budgets):
    """The metrics whose interaction is there, in the file's order."""
    return {name: spec for name, spec in budgets["metrics"].items() if "waits" not in spec}


def waiting(budgets):
    return {name: spec["waits"] for name, spec in budgets["metrics"].items() if "waits" in spec}


# ------------------------------------------------------------------ which metrics

def _in(path, listed):
    return any(path.startswith(entry) if entry.endswith("/") else path == entry for entry in listed)


def scope(budgets, changed):
    """The built metrics that the files in [changed] can move on an emulator: none, those marked launch, or all."""
    ab = budgets["simAb"]
    code = [p for p in changed if _in(p, ab["appCode"]) and not re.search(r"/src/(test|androidTest)\w*/", p)]
    if not code:
        return []
    only_launch = all(_in(p, ab["launchOnly"]) for p in code)
    return [name for name, spec in built(budgets).items() if not spec.get("deviceOnly") and (spec.get("launch") or not only_launch)]


# ------------------------------------------------------------------ one result file

def _entry(result, test):
    """[test] is Class#method, as in the budgets."""
    name, method = test.split("#")
    found = [b for b in result["benchmarks"] if b["className"] == f"{PACKAGE}.{name}" and b["name"] == method]
    if len(found) != 1:
        raise Unreadable(f"{test}: {len(found)} results in the file, not one")
    return found[0]


def iterations(test):
    """How often a test measures."""
    counts = json.loads(BUDGETS.read_text(encoding="utf-8"))["iterations"]
    return counts.get(test) or counts[test.split("#")[0]]


def _runs(test, key, runs):
    """What each iteration gave, or an error: a test that measured less than it should has not passed."""
    if len(runs or []) != iterations(test):
        raise Unreadable(f"{test}: {len(runs or [])} of {iterations(test)} iterations have {key}")
    return runs


# Below 0 is in time.
SIGNED = ("latestFrameMs", "frameOverrunMs")
MAY_BE_ZERO = ("hitchMsPerS", "mainSliceMs", "binderCalls", "binderMs")


def _numbers(test, key, values):
    for value in values:
        if type(value) not in (int, float) or not math.isfinite(value) or (key not in SIGNED and (value < 0 or value == 0 and key not in MAY_BE_ZERO)):
            raise Unreadable(f"{test}: {key} is {value}")
    return values


def series(result, test, key):
    """The value of each iteration for one of Macrobenchmark's own names."""
    return _numbers(test, key, _runs(test, key, _entry(result, test)["metrics"].get(key, {}).get("runs")))


def values(result, spec):
    """The iterations of a metric, in its budget's unit."""
    scale = 1 / 1024 if spec["reads"].endswith("Kb") and spec["unit"] == "MB" else 1
    return [v * scale for v in series(result, spec["test"], spec["reads"])]


def sampled(result, test, key):
    """Every sample of a metric that has many in one iteration."""
    runs = _runs(test, key, _entry(result, test).get("sampledMetrics", {}).get(key, {}).get("runs"))
    if not all(runs):
        raise Unreadable(f"{test}: an iteration without {key}")
    return _numbers(test, key, [value for run in runs for value in run])


def fewest(result, test, key):
    """The samples of the iteration that has the fewest: an average hides one that saw no motion."""
    sampled(result, test, key)
    return min(len(run) for run in _entry(result, test)["sampledMetrics"][key]["runs"])


def beginnings(result, test, name):
    """The first two frames of each iteration, and the rest. What a tap has to do may still run then and make them late: a number to read, with no mark on it."""
    sampled(result, test, "frameOverrunMs")
    runs = _entry(result, test)["sampledMetrics"]["frameOverrunMs"]["runs"]
    rest = [value for run in runs for value in run[2:]]
    after = f"without them {name} {percentile(rest, name):+.1f}, the latest {max(rest):+.1f}" if rest else "there are no others"
    return f"the first two frames of each run {', '.join(' '.join(f'{v:+.1f}' for v in run[:2]) for run in runs)}; {after}"


def percentile(samples, name):
    """P99: the smallest sample that 99 of 100 are not above."""
    return sorted(samples)[math.ceil(len(samples) * int(name[1:]) / 100) - 1]


# ------------------------------------------------------------------ the A/A

def swaps(rounds, slack, ab, min_rounds):
    """An A/A's own rounds with base and candidate changed over in every combination: (how many come out worse or better, how many there are)."""
    whole = [n for n in sorted(rounds) if rounds[n].get("base") and rounds[n].get("cand")]
    wrong = total = 0
    for turned in itertools.product((False, True), repeat=len(whole)):
        side = {n: {"base": rounds[n]["cand"], "cand": rounds[n]["base"]} if t else rounds[n] for n, t in zip(whole, turned)}
        verdict = perf_ab.decide(side, slack, ab["minEffect"], ab["confidence"], min_rounds)
        total += 1
        wrong += verdict["verdict"] in ("worse", "better")
    return wrong, total


def same_build(summary, shares):
    """Whether an A/A says "no difference": (code, words). 0 yes, 1 no, 4 it cannot tell."""
    verdicts = {name: entry["verdict"] for name, entry in summary.items()}
    if any(v in ("worse", "better") for v in verdicts.values()):
        return 1, "a difference between a build and itself"
    if any(v != "same" for v in verdicts.values()) or not verdicts:
        return 4, "inconclusive, which is not \"no difference\""
    if any(wrong > SWAPS_ALLOWED * total for wrong, total in shares.values()):
        return 1, f"with sides swapped more than {SWAPS_ALLOWED:.0%} come out worse or better"
    return 0, "no difference"


def with_swaps(table, shares, labels):
    """perf_ab.py's table with one more column: the share of [swaps]."""
    out = []
    for line in table.strip().splitlines():
        name = next((n for n, label in labels.items() if line.startswith(f"| {label} |")), None)
        if line.startswith("| Metric |"):
            line += " Sides swapped: worse or better |"
        elif line.startswith("|---"):
            line += "---|"
        elif name:
            wrong, total = shares[name]
            line += f" {wrong} of {total} ({wrong / total:.1%}) |"
        out.append(line)
    return "\n".join(out)


# ------------------------------------------------------------------ the device gate

def spread(found):
    """(median, standard deviation, that over the mean)."""
    sd = statistics.stdev(found) if len(found) > 1 else 0.0
    mean = statistics.mean(found)
    return statistics.median(found), sd, sd / abs(mean) if mean else 0.0


def noisy(found, spec, ratchet):
    """Whether the test runs once more: too wide a spread, and not one that lies inside the slack anyway."""
    _, sd, rsd = spread(found)
    return rsd > ratchet["rsdLimit"] and sd >= ratchet["rerunFloorSlacks"] * spec["slack"]


def limit(best, spec, ratchet):
    return best + max(best * ratchet["tolerance"], spec["slack"])


def faults(name, value, best, spec, ratchet):
    """Why a value fails: over its budget, or past the ratchet."""
    found = []
    if "fail" in spec and value >= spec["fail"]:
        found.append(f"{name} {value:.1f} reaches its budget {spec['fail']}")
    if best is not None and value > limit(best, spec, ratchet):
        found.append(f"{name} {value:.1f} is past {limit(best, spec, ratchet):.1f}, the best of the last rows being {best}")
    return found


# ------------------------------------------------------------------ docs/perf-log.md

def header(budgets):
    return "| Date | SHA | Target | " + " | ".join(spec["column"] for spec in budgets["metrics"].values()) + " | OS | Result |"


def row(budgets, when, sha, target, medians, system, result):
    cells = [f"{medians[name]:.1f}" if name in medians else "not built" if "waits" in spec else "—" for name, spec in budgets["metrics"].items()]
    return "| " + " | ".join([when, sha, target, *cells, system, result]) + " |"


def best(budgets, log, name, system):
    """The metric's best in the last passing device rows of the same system build, or None."""
    titles = [cell.strip() for cell in header(budgets).split("|")]
    place = titles.index(budgets["metrics"][name]["column"])
    rows = [[cell.strip() for cell in line.split("|")] for line in log.splitlines() if re.match(r"\| \d{4}-", line)]
    fits = [r for r in rows if len(r) == len(titles) and r[3] == "device" and r[-3] == system and r[-2].startswith("pass")]
    found = [float(r[place]) for r in fits[-budgets["ratchet"]["window"]:] if re.fullmatch(r"-?\d+(\.\d+)?", r[place])]
    return min(found) if found else None


def append(log_file, line):
    text = log_file.read_text(encoding="utf-8")
    log_file.write_text(text.rstrip("\n") + "\n" + line + "\n", encoding="utf-8")


# ------------------------------------------------------------------ the readers, proved on work of a known length (F5.2)

def near(value, wanted, part):
    return abs(value - wanted) <= wanted * part


def made_up_lengths(budgets):
    """{section: ms}: each has its own, or a reader of the wrong one would pass. MadeUpWork.kt makes them in the same order."""
    return {name: 20 + 10 * i for i, name in enumerate(dict.fromkeys(spec["section"] for spec in budgets["metrics"].values() if "section" in spec))}


def prove_sections(budgets, result, part="sections"):
    """Every section is read and has its made-up length, within less than half of what two differ by (proposal)."""
    lengths, out = made_up_lengths(budgets), []
    for name, spec in budgets["metrics"].items():
        if "section" in spec:
            value, length = statistics.median(series(result, f"ReaderProofs#{part}", spec["reads"])), lengths[spec["section"]]
            out.append((abs(value - length) <= 4, f"{name}: {value:.2f} ms for a section of {length} ms"))
    return out


def prove_window(result):
    """Every way of Journeys gave what its family reads, on the browser's own window. How large the numbers are is not judged: they come from one start."""
    of = lambda test, key: series(result, f"WindowProofs#{test}", key)[0]
    work, calls = of("interaction", "mainSliceMs"), of("interaction", "binderCalls")
    period, latest, hitch = (of("motion", key) for key in ("framePeriodMs", "latestFrameMs", "hitchMsPerS"))
    memory = of("memory", "memoryRssAnonLastKb") / 1024
    return [
        (calls > 0, f"interaction: the longest work on the main thread is {work:.1f} ms, {calls:.0f} calls to other processes"),
        # Every refresh rate that a phone has, from 24 to 144 Hz.
        (6 < period < 42, f"motion: a frame every {period:.1f} ms, the latest {latest:+.1f} ms against its deadline, {hitch:.1f} ms/s of hitches"),
        (True, f"motion: {beginnings(result, 'WindowProofs#motion', 'P99')}"),
        (memory > 10, f"memory: {memory:.1f} MB"),
    ]


SCROLL = "PerfTests#pageScrollHitches"


def prove_scroll(budgets, result):
    """A page of ours under one flick: that it moved, and the number that the device gate judges. A page that stands still has no hitch either."""
    spec = budgets["metrics"]["hitchMsPerS"]
    found, period = values(result, spec), statistics.median(series(result, SCROLL, "framePeriodMs"))
    frames = fewest(result, SCROLL, "frameOverrunMs")
    return [
        (frames >= 30, f"scroll: {frames} frames in the shortest flick, one every {period:.1f} ms"),
        (statistics.median(found) <= spec["fail"], f"scroll: {statistics.median(found):.2f} ms/s of hitches ({', '.join(f'{v:.2f}' for v in found)}), at most {spec['fail']}"),
    ]


LINK_PAINT = ["PerfTests#linkTapToFirstPaint", "WindowProofs#lateLinkPaint"]


def prove_link_paint(budgets, result, delay=300.0):
    """A link's first paint, and the same with a page whose text comes late: a time taken when the page only begins would not see that."""
    spec = budgets["metrics"]["linkPaintMs"]
    found, late = values(result, spec), statistics.median(series(result, LINK_PAINT[1], spec["reads"]))
    first = statistics.median(found)
    return [
        (near(late - first, delay, 0.2), f"linkPaint: {late:.1f} ms with a text {delay:.0f} ms late: {late - first:+.1f} ms"),
        (first <= spec["fail"], f"linkPaint: {first:.1f} ms ({', '.join(f'{v:.1f}' for v in found)}), target {spec['target']}, at most {spec['fail']}"),
    ]


TYPING = ["PerfTests#addressBarFocus", "PerfTests#keystrokeToSuggestions"]


def prove_typing(budgets, result):
    """The field's two numbers. The length of the motion that ends `focusMs` says that it is the keyboard's: Android's takes 0.2 to 0.4 s."""
    focus, letter = (budgets["metrics"][name] for name in ("focusMs", "suggestionsMs"))
    focused, letters = values(result, focus), values(result, letter)
    starts = series(result, TYPING[0], "keyboardStartMs")
    rises = sorted(series(result, TYPING[0], "keyboardRiseMs"))
    of = lambda found, spec: f"{statistics.median(found):.1f} ms ({', '.join(f'{v:.1f}' for v in found)}), target {spec['target']}, at most {spec['fail']}"
    return [
        (200 <= rises[0] and rises[-1] <= 400, f"typing: the keyboard rises for {rises[0]:.0f} to {rises[-1]:.0f} ms"),
        (statistics.median(focused) <= focus["fail"], f"typing: from the tap to the keyboard at rest {of(focused, focus)}; it begins to rise after {statistics.median(starts):.1f} ms"),
        (statistics.median(letters) <= letter["fail"], f"typing: a letter's rows after {of(letters, letter)}"),
    ]


def prove_display(plain, late, delay=300.0):
    first = statistics.median(series(plain, "ReaderProofs#display", "timeToInitialDisplayMs"))
    second = statistics.median(series(late, "ReaderProofs#displayLate", "timeToInitialDisplayMs"))
    slice_ms = statistics.median(series(late, "ReaderProofs#displayLate", "mainSliceMs"))
    calls = statistics.median(series(plain, "ReaderProofs#display", "binderCalls"))
    return [
        (near(second - first, delay, 0.2), f"display: {first:.1f} ms, and {second:.1f} ms with a drawing {delay:.0f} ms late: {second - first:+.1f} ms"),
        (0 < slice_ms < delay, f"main thread: the longest work that is no frame is {slice_ms:.1f} ms, without the {delay:.0f} ms that lie in a frame"),
        (calls > 0, f"main thread: {calls:.0f} calls to other processes in a start"),
    ]


SEARCH = ("open", "openWhileAPageLoads", "close", "openFirst", "drag")
BY_A_TAP = SEARCH[:4]
# A first opening before Plain has made the search's drawings ahead: it makes them in its frames.
AT_ONCE = "openAtOnce"


def prove_search(budgets, result):
    """Each motion of the search (SP-7, SP-10): that it moved, and its frames against the mark of every motion."""
    said, mark, display = [], budgets["frameOverrun"], None
    for name in SEARCH:
        test = f"SearchProofs#{name}"
        frames, hitch = sampled(result, test, mark["reads"]), series(result, test, "hitchMsPerS")
        many, late = fewest(result, test, mark["reads"]), percentile(frames, mark["percentile"])
        period, latest = max(series(result, test, "framePeriodMs")), max(series(result, test, "latestFrameMs"))
        display = display or period
        # The motion is 0.28 s long, and at 60 Hz 17 frames.
        said += [
            # The opening is Plain's own motion. One that has only every other frame of it had time that no finger gives.
            (many >= 15 and period <= 1.5 * display, f"{name}: {many} frames in the shortest run, one every {period:.1f} ms"),
            (late <= mark["fail"], f"{name}: {mark['percentile']} of {len(frames)} frames {late:+.1f} ms against their deadline, the latest {latest:+.1f}, "
                f"{sum(f > 0 for f in frames)} late, {statistics.median(hitch):.1f} ms/s of hitches ({', '.join(f'{v:.1f}' for v in hitch)})"),
        ]
        if name in BY_A_TAP:
            said.append((True, f"{name}: {beginnings(result, test, mark['percentile'])}"))
    frames = sampled(result, f"SearchProofs#{AT_ONCE}", mark["reads"])
    return [*said, (True, f"{AT_ONCE}, no mark: {mark['percentile']} of {len(frames)} frames {percentile(frames, mark['percentile']):+.1f} ms, the latest {max(frames):+.1f}, {sum(f > 0 for f in frames)} late")]


def prove_motion(plain, held):
    return prove_held(plain, held, "ReaderProofs#motion", "ReaderProofs#motionHeld")


def prove_held(plain, held, test, late):
    """That the readers see a main thread which stood still for four frames."""
    period = statistics.median(series(held, late, "framePeriodMs"))
    before = max(series(plain, test, "latestFrameMs"))
    after = min(series(held, late, "latestFrameMs"))
    hitch = [statistics.median(series(r, t, "hitchMsPerS")) for r, t in ((plain, test), (held, late))]
    overrun = max(sampled(held, late, "frameOverrunMs"))
    return [
        (after >= 2 * period, f"frames: {after:.1f} ms over the deadline with a hold of four periods of {period:.1f} ms; at least two are asked"),
        (after > before, f"frames: {before:.1f} ms without the hold"),
        (hitch[1] > hitch[0], f"hitches: {hitch[0]:.1f} ms/s, and {hitch[1]:.1f} with the hold"),
        (overrun >= 2 * period, f"frameOverrunMs, Macrobenchmark's own: {overrun:.1f} ms at most with the hold"),
    ]
