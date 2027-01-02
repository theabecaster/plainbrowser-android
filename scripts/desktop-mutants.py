#!/usr/bin/env python3
"""Breaks the rules of Desktop Site one by one, in a copy, and checks that the tests notice each: when a view turns to the other agent, which page comes again, and whose choice counts.

scripts/desktop-mutants.py [part of a name ...]

Runs in the job queue, half a minute for each rule: ask for "engine:", "sites:" or "second:". Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

MODES, SITES, SECOND, LINEAGE = "PageModes.kt", "SiteModes.kt", "SecondLoads.kt", "PageLineage.kt"

ENGINE = [
    ("engine: a load does not turn the view", MODES, "        leads(address)\n        wants(address)?.let { turnTo(it, isLeft = true) }\n", "        leads(address)\n"),
    ("engine: turned where nothing changes", MODES, "        if (this.isDesktop == isDesktop) return\n", ""),
    ("engine: an address without a site is the phone's", MODES, "wants(address) ?: isDesktop", "wants(address) ?: false"),
    ("engine: the page does not get its mode back", MODES, "here?.let { turnTo(it, isLeft = false) }", ""),
    ("engine: the row says what the next page would be", MODES, "get() = here ?: isDesktop", "get() = isDesktop"),
    ("engine: a page of the cache takes the mode of now", MODES, "asked.getOrPut(page) { isDesktop }", "isDesktop.also { asked[page] = it }"),
    ("engine: a form's page comes again", MODES, "= mayComeAgain && !isForm && page !in answers &&", "= mayComeAgain &&"),
    ("engine: an error page comes again", MODES, "= mayComeAgain && !isForm", "= !isForm"),
    ("engine: the kept answer to a form comes again", MODES, " && page !in answers", ""),
    ("engine: the kept answer to a form is thrown away", MODES, "if (page in answers && !sendsForm) leads(address) else before(address)", "before(address)"),
    ("engine: a form that is sent again keeps its mode", MODES, " && !sendsForm", ""),
    ("engine: the answer to a form is never forgotten", MODES, "        answers -= page\n", ""),
    ("engine: a page comes again and again", MODES, "HostDisplay.host(address) !in way && ", ""),
    ("engine: after one page none comes again", MODES, "HostDisplay.host(address) !in way", "way.isEmpty()"),
    ("engine: a second time is never forgotten", MODES, "        aim = address\n        cameAgain = emptySet()\n", "        aim = address\n"),
    ("engine: what came again counts for the next way", MODES, "        aim = null\n        cameAgain = emptySet()\n        val", "        aim = null\n        val"),
    ("engine: the desktop page on www. is left", MODES, "isWrong && !(how && from != null && wants(from) == true && isOneSite(from, address))", "isWrong"),
    ("engine: a step in the list keeps the desktop page", MODES, "aim.takeIf { !isStep }", "aim"),
    ("engine: a load that came to nothing counts for the next", MODES, "        aim = null\n        cameAgain = emptySet()\n        here?.let", "        here?.let"),
    ("engine: another site keeps the desktop page", MODES, " && isOneSite(from, address)", ""),
    ("engine: a phone's page keeps its mode on www.", MODES, "isWrong && !(how && from", "isWrong && !(from"),
]
CHOICES = [
    ("sites: a private choice is written down", SITES, "if (isPrivate) synchronized(this) { privately.value += site to mode } else store(site, mode)", "store(site, mode)"),
    ("sites: a private choice counts for all", SITES, "if (isPrivate) privately.value else emptyMap()", "privately.value"),
    ("sites: the stored one goes over the private one", SITES, "if (site in own) own[site] else stored()[site]", "stored()[site] ?: own[site]"),
    ("sites: private cannot take the stored one back", SITES, "if (site in own) own[site] else stored()[site]", "own[site] ?: stored()[site]"),
    ("sites: the private ones outlive the session", SITES, "synchronized(this) { privately.value = emptyMap() }", "Unit"),
    ("sites: the phone's page is kept as a choice", SITES, "if (isDesktop) ContentMode.Desktop else null", "if (isDesktop) ContentMode.Desktop else ContentMode.Mobile"),
]
AGAIN = [
    ("second: what was called off comes late", SECOND, "calledOff.find { it.address == address && it.by === page.there }?.let { return calledOff.remove(it) }\n", ""),
    ("second: what one page was told is the next one's", SECOND, " && it.by === page.there", ""),
    ("second: Stop forgets what the page was told", SECOND, "        if (last?.isTold == true) calledOff += last\n", ""),
    ("second: another link leaves it", SECOND, "load = null else over()", "load = null"),
    ("second: a turn that is over goes on", SECOND, "if (load !== mine) return@turn", "if (false) return@turn"),
    ("second: it goes out in the mode of before", SECOND, "            modes.before(address)\n", ""),
    ("second: a page that refuses is waited for", SECOND, "        page.staysHere()\n", ""),
    ("second: nobody goes, and it is lost", SECOND, "ended(mine) { mine.cannot(mine) }", "ended(mine) { }"),
    ("second: a page that goes elsewhere leaves it", SECOND, "if (isStep || load", "if (false && load"),
    ("second: its own reload is taken for it", SECOND, "if (isStep || load", "if (load"),
    ("second: a page that came wrong comes after Stop", SECOND, "if (again !== mine) return@turn", ""),
    ("second: a page that went nowhere takes the next link with it", SECOND, "                    mine.isTold = false\n", ""),
    ("second: the view's own load comes after another link", SECOND, "        if (last?.isViews == true) page.takesBack()\n", ""),
    ("second: a load that has gone out is taken back", SECOND, "{ if (load === mine) load = null }", "{ }"),
    ("second: what had its request is waited for", LINEAGE, "            awaited = null\n            isTold = false\n", "            isTold = false\n"),
    ("second: a late request counts for the next load", LINEAGE, "        asked -= address\n", ""),
]
SETS = [
    (AGAIN, {SECOND: ["SecondLoadsWalkTests"], LINEAGE: ["PageLineageTests"]}, "engine/web", "testDebugUnitTest"),
    (ENGINE, {MODES: ["PageModesTests"]}, "engine/web", "testDebugUnitTest"),
    (CHOICES, {SITES: ["SiteModesTests"]}, "core/browser-core", "test"),
]
if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("desktop-mutants", rules, tests, module=module, task=task, only=sum(tests.values(), [])) for rules, tests, module, task in chosen], default=1))
