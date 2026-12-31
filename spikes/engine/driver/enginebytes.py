"""The engine's own bytes of a tab: the cases B1 to B5 of docs/research/engine-frames-2026-12-28.md (docs/plan/02, 2.7).

  enginebytes.py [--build debug|measure] [--out <folder>] size|hold

ANDROID_SERIAL names the device. `size`: B1. `hold`: B2 to B5. What they hold is written down, not judged; a fault is a run that proves nothing, a
crash, or a control that finds what cannot be there. The app ends itself with SIGKILL between the two launches. One version of the engine is on the
phone, so this says nothing about bytes that another version wrote.
"""
import json
import statistics
import sys

import judge
import state
from state import Case

FIELD = "<input id=field>"
state.PAGE = state.PAGE.replace("<div id=tall", FIELD + "<div id=tall")
TABS = 50


def told(events, what):
    return next((e for e in events if e["kind"] == "tab" and e["what"] == what), None)


def last(events, kind, **values):
    return next((e for e in reversed(judge.of(events, kind)) if all(e.get(k) == v for k, v in values.items())), None)


def visit(n):
    return [["load", "/p/%d-a" % n], ["load", "/p/%d-b" % n], ["store", "word-%d" % n], ["scroll", state.place_of(n)], ["wait", 60]]


def size():
    steps = []
    for n in range(1, TABS + 1):
        steps += [["open", "t%d" % n]] + visit(n) + [["bytes", "bytes%d" % n], ["close"]]

    def read(facts):
        found = judge.of(facts.launches[0], "bytes")
        sizes = [e["size"] for e in found]
        if len(sizes) != TABS or not all(sizes):
            return ["bytes of %d tabs, %d of them empty" % (len(sizes), sizes.count(0))], ["not every tab gave bytes"]
        return ["B1, %d tabs as text: %d bytes in all, median %d, largest %d; %s" % (TABS, sum(sizes), statistics.median(sizes), max(sizes), found[0]["names"])], []
    return Case("size", [steps], read)


# B2: two pages with a word in a field, a place and a state each.
def hold(name, with_bytes):
    first = [["open", "t"], ["load", "/p/1"], ["fill", "first"], ["scroll", 500], ["wait", 200], ["load", "/p/2"], ["click", "push"], ["fill", "second"], ["store", "kept"], ["scroll", 700],
             ["wait", 800], ["bytes", "bytes"], ["kill"]]
    back = [["restore bytes", "bytes"]] if with_bytes else [["load", "/pushed/2"]]
    second = [["open", "other"]] + back + [["tell", "current"]] + ([["go", -2], ["wait", 800], ["tell", "earlier"]] if with_bytes else [])

    def read(facts):
        now, before = told(facts.launches[1], "current"), told(facts.launches[1], "earlier")
        if not (now and now.get("page")):
            taken = last(facts.launches[1], "restored bytes")
            return ["B2: no page came of the bytes (%s)" % (taken and taken["taken"])], [] if with_bytes else ["the control has no page"]
        page = now["page"]
        found = {"list": len(now["list"]) == 3 and now["current"] == 2, "address": page["url"].endswith("/pushed/2"), "scroll": abs(page["y"] - 700) <= 2, "field": page["field"] == "second",
                 "history.state": page["state"] == "1", "sessionStorage": page["storage"].get("word") == "kept"}
        if with_bytes:
            earlier = (before or {}).get("page") or {}
            found |= {"earlier page": earlier.get("url", "").endswith("/p/1"), "earlier scroll": abs(earlier.get("y", -9) - 500) <= 2, "earlier field": earlier.get("field") == "first"}
        line = "B2, %s: %s" % (name, ", ".join("%s %s" % (k, "yes" if v else "no") for k, v in found.items()))
        there = [k for k, v in found.items() if v and k != "address"]
        return [line], [] if with_bytes or not there else ["without bytes there still is: %s" % there]
    return Case(name, [first, second], read)


# B3
def form(sends):
    first = [["open", "t"], ["load", "/p/1"], ["tap", "form"], ["wait", 500], ["bytes", "bytes"], ["kill"]]
    second = [["open", "other"], ["restore bytes", "bytes", sends]]

    def read(facts):
        if facts.asked("/form", since=0, method="POST") - facts.asked("/form", method="POST") != 1:
            return ["B3: void"], ["the form was not sent once in the first launch"]
        after = last(facts.launches[1], "after bytes")
        return ["B3, the person says %s: the engine asked %d times; %d posts, %d gets; %s" % (
            "send" if sends else "do not send", len(judge.of(facts.launches[1], "form again")), facts.asked("/form", method="POST"), facts.asked("/form", method="GET"),
            "a page came" if after and after["loaded"] else "no page came")], [] if after else ["no word after the bytes"]
    return Case("form sent %s" % sends, [first, second], read)


# B4: broken bytes, then Plain's own list in the same launch.
def broken(how):
    first = [["open", "t"]] + visit(1) + [["wait", 1500], ["bytes", "bytes"], ["close"], ["open", "u"]] + visit(2) + [["wait", 1500], ["bytes", "others"], ["kill"]]
    file = "others" if how == "of another tab" else "bytes"
    second = ([["spoil", file, how]] if file == "bytes" else []) + [["open", "none"], ["restore bytes", file], ["close"], ["open", "t"], ["wait", 250], ["tell", "t"]]

    def read(facts):
        taken, after, tab = last(facts.launches[1], "restored bytes"), last(facts.launches[1], "after bytes"), facts.tab(1, "t")
        faults = state.differs(tab, "/p/1-b", state.pages("1-a", "1-b"), 1, "word-1", state.place_of(1))
        return ["B4, %s: %s, %s; then Plain's list %s" % (how, "taken" if taken and taken["taken"] else "refused", ("a page came, %s" % after["engine says"].replace(facts.origin, "")) if after and after["loaded"]
                else "no page came", "is whole" if not faults else "is not whole")], ["%s: %s" % one for one in faults.items()] + ([] if after else ["the app never got past the bytes"])
    return Case("broken, %s" % how, [first, second], read)


# B5: the bytes while an answer is held.
def moving():
    first = [["open", "t"], ["load", "/p/1"], ["load", "/p/2"], ["wait", 500], ["bytes", "before"], ["start", "/held/1"], ["bytes", "during"], ["kill"]]
    second = [["open", "one"], ["restore bytes", "before"], ["close"], ["open", "two"], ["restore bytes", "during"], ["tell", "during"]]

    def read(facts):
        if not facts.asked("/held/1", since=0) - facts.asked("/held/1"):
            return ["B5: void"], ["the held page was never asked for"]
        said = {e["file"]: a["engine says"].replace(facts.origin, "") for e, a in zip(judge.of(facts.launches[1], "restored bytes"), judge.of(facts.launches[1], "after bytes"))}
        return ["B5: bytes from before lead to %s, those from during the navigation to %s; the held page was asked for %d times after the restore" % (said.get("before"), said.get("during"), facts.asked("/held/1"))], \
            [] if said.get("before") == "/p/2" else ["the bytes from before do not lead to their page"]
    return Case("on its way", [first, second], read)


PARTS = {"size": [size()], "hold": [hold("with the bytes", True), hold("without them, the control", False), form(False), form(True), broken("half"), broken("one byte"), broken("of another tab"), moving()]}


def judged(case, engine, facts):
    """(lines, faults). Every launch but the one that ends itself has to reach its end: one that does not is a crash."""
    for n, events in enumerate(facts.launches):
        if len(judge.of(events, "created")) != 1:
            return ["%s, %s: void" % (engine, case.name)], ["launch %d was started %d times" % (n + 1, len(judge.of(events, "created")))]
    lines, faults = case.judge(facts)
    if not judge.of(facts.launches[-1], "end"):
        faults = faults + ["the last launch never reached its end: a crash, or no answer"]
    late = [json.dumps(e["step"]) for events in facts.launches for e in judge.of(events, "late")]
    return ["%s, %s" % (engine, line) for line in lines], faults + (["no answer to " + ", ".join(late)] if late else [])


if __name__ == "__main__":
    state.PARTS = PARTS
    state.judged = lambda case, engine, facts: (lambda lines, faults: ("\n".join(lines), faults))(*judged(case, engine, facts))
    sys.argv += [] if "--out" in sys.argv else ["--out", "build/engine-frames-proof/bytes"]
    import run
    run.guarded(state.main)
