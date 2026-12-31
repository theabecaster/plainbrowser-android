"""What the blocker costs beside a page: the cases K4 and K5 of docs/research/engine-frames-2026-12-28.md.

  costs.py [--build debug|measure] [--out <folder>] flash|main

ANDROID_SERIAL names the device. `flash` (K4): how long an element that only a generic rule hides is on screen, counted by the page itself in its own
frames. `main` (K5): the match in shouldOverrideUrlLoading while a view moves above the page.
Everything comes from this server over `adb reverse`.
"""
import argparse
import json
import statistics
import sys

import hiding
import judge

FLASHES = 10
HOPS = 600          # Chromium slows a page down that moves more than 200 times in 10 s


def flash_page(n):
    """Ten pages: the element at the start, in the middle or at the end of a document of 40 to 4,000 more."""
    words = ["<p class='c%d-%d'>words</p>" % (n, k) for k in range(40 * n * n)]
    words.insert({0: 0, 1: len(words) // 2, 2: len(words)}[n % 3], "<div class=general id=it style='height:50px'>an ad</div>")
    return ("""<!doctype html><meta charset=utf-8><title>flash</title><script>
      let frames = 0, first = 0, last = 0;
      const look = (now) => {
        const it = document.getElementById('it');
        if (it && getComputedStyle(it).display !== 'none') { frames++; first ||= now; last = now; }
        if (now < 1500) return requestAnimationFrame(look);
        fetch('/flash/report/%d', { method: 'POST', body: JSON.stringify({ there: !!it, frames, ms: first ? last - first : 0, at_end: !!it && getComputedStyle(it).display !== 'none' }) });
      };
      requestAnimationFrame(look);
    </script><body>""" % n) + "".join(words)


MOVES = """<!doctype html><meta charset=utf-8><title>moves</title><body><p>words<script>
  let n = 0;
  const go = () => { if (n < %d) { location.href = '/none/' + n++; setTimeout(go, 60); } else fetch('/moves/report/0', { method: 'POST', body: '{}' }); };
  addEventListener('load', () => setTimeout(go, 300));</script>""" % HOPS


class Server(hiding.Server):
    def answer(self, site, parts):
        if parts[0] == "flash" and parts[1].isdigit():
            return "text/html", flash_page(int(parts[1]))
        if parts[0] == "moves" and parts[1:] == ["page"]:
            return "text/html", MOVES
        # 204: a page that goes there stays where it is, so that it can go again.
        if parts[0] == "none":
            return "nothing", ""
        return "text/plain", ""


def split(values):
    values = sorted(values)
    return dict(count=len(values), median=round(statistics.median(values), 2), p95=values[len(values) * 95 // 100], p99=values[len(values) * 99 // 100], most=values[-1])


def judged_flash(reports, control):
    """(line, faults): the frames of each page. The control has no rules, so the element has to stay."""
    if sorted(reports, key=int) != [str(n) for n in range(1, FLASHES + 1)] or not all(r["there"] for r in reports.values()):
        return "void", ["%d of %d pages told of their element" % (sum(r["there"] for r in reports.values()), FLASHES)]
    stays = [n for n, r in reports.items() if r["at_end"]]
    if control:
        return "the control: the element stays on %d pages, %d frames at least" % (len(stays), min(r["frames"] for r in reports.values())), [] if len(stays) == FLASHES else ["the control hid the element"]
    line = "on screen before it is hidden, page by page: " + ", ".join("%d frames %d ms" % (reports[str(n)]["frames"], reports[str(n)]["ms"]) for n in range(1, FLASHES + 1))
    return line, ["it stays on the pages %s" % stays] if stays else []


def judged_main(events, control):
    # A location change of the page asks once in shouldOverrideUrlLoading; the same address at the request is not on the main thread.
    times = [int(e["us"]) / 1000 for e in judge.of(events, "asked") if e["at"] == "link" and "/none/" in e["address"]]
    if len(times) < HOPS * 0.9:
        return "void", ["%d matches of %d" % (len(times), HOPS)]
    told, frames = split(times), judge.of(events, "frames")
    line = "match on the main thread, ms: %s; frames, us: %s" % (json.dumps(told), frames[0]["us"] if frames else "none")
    if control:
        return "the control, 2 ms longer: " + line, [] if told["median"] >= 2 else ["the wait of 2 ms is not seen"]
    return line, [] if told["p95"] < 0.3 and told["p99"] < 1 else ["not under 0.3 ms at p95 and 1 ms at p99"]


class Runs(hiding.Runs):
    def __init__(self, options):
        super().__init__(options)
        self.server.close()
        self.server = Server()

    def pages(self, *paths):
        return ["http://good.localhost:%d/%s" % (self.server.port, p) for p in paths]

    def flash(self, engine):
        for control in (False, True):
            _, _, reports = self.one(engine, "flash" + "-control" * control, "hide", True, "end", limit=40, hold_ms=2200, blocker=dict(rules=hiding.RULES, hide="none" if control else "all"),
                                     requests=self.pages(*("flash/%d" % n for n in range(1, FLASHES + 1))))
            yield judged_flash(reports, control)

    def main(self, engine):
        for control in (False, True):
            events, _, _ = self.one(engine, "main" + "-control" * control, "costs", True, "end", limit=75, hold_ms=HOPS * 66 + 2000, requests=self.pages("moves/page"), blocker=dict(built=True, wait=2 * control))
            yield judged_main(events, control)


def main():
    words = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    words.add_argument("--build", default="measure", choices=["debug", "measure"])
    words.add_argument("--out", default="build/engine-frames-proof/costs")
    words.add_argument("part", choices=["flash", "main"])
    options = words.parse_args()
    runs, faults = Runs(options), []
    port = "tcp:%d" % runs.server.port
    runs.device.adb("reverse", port, port)
    try:
        print(json.dumps(runs.device.versions()))
        engine = "webview"
        runs.device.install(engine)
        try:
            for line, wrong in getattr(runs, options.part)(engine):
                print("\n".join(["%s: %s" % (engine, line)] + ["  FAULT " + w for w in wrong]), flush=True)
                faults += wrong
        finally:
            runs.device.uninstall(engine)
    finally:
        runs.device.adb("reverse", "--remove", port)
        runs.server.close()
    print("%d faults" % len(faults))
    sys.exit(1 if faults else 0)


if __name__ == "__main__":
    import run
    run.guarded(main)
