#!/usr/bin/env python3
"""Breaks the rules of the page appearance's menu and of its suggestion's moment, and what the engine does for it, one by one, in a copy, and checks that the tests notice each.

scripts/page-appearance-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone. The names begin with the part they belong to (choices, moment, offer, card, fade, script, shades, pool, looks).
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

MENU, MOMENT, CARD, FADE = "SiteSettingsMenu.kt", "PageAppearanceMoment.kt", "PageAppearanceCard.kt", "PageFade.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("choices: a private tab's choice is everybody's", MENU, "now.isOwn && !rules.state.isPrivate", "now.isOwn"),
    ("choices: the default is offered for all sites", MENU, "now.isOwn && !rules.state.isPrivate", "!rules.state.isPrivate"),
    ("choices: nothing says whose it is", MENU, 'whose(site)?.let { "$title · $it" } ?: title', "title"),
    ("choices: the default says this site", MENU, "if (site.appearance.isOwn) string.s_this_site_31dae24b else", ""),
    ("choices: no default says all sites", MENU, "if (site.appearance.hasDefault) string.s_all_sites_cc1ca559 else null", "string.s_all_sites_cc1ca559"),
    ("choices: nothing is checked", MENU, "isOn = pick == now.current", "isOn = false"),
    ("moment: a page asks twice", MOMENT, " || isSame && old.state == DarkPagesPage.Available", ""),
    ("moment: a reload is the same page", MOMENT, " && !(to.isLoading && !old.isLoading)", ""),
    ("moment: the card stays over another page", MOMENT, "if (!isSame || to.state != DarkPagesPage.Available) gone()", "if (!isSame || to.state != DarkPagesPage.Available) Unit"),
    ("moment: a private tab asks", MOMENT, "of.isPrivate || site == null", "site == null"),
    ("moment: the card shows behind a menu", MOMENT, "if (host.isMenuOpen) {", "if (false) {"),
    ("moment: a closed menu brings nothing", MOMENT, "if (waitsForMenu) again()", ""),
    ("moment: the card shows over what covers the page", MOMENT, "        if (host.isPageCovered) return\n", ""),
    ("moment: a page that loads is at rest", MOMENT, "host.isBusy || now.isLoading", "host.isBusy"),
    ("moment: a card that showed does not count", MOMENT, "        host.record = record.shown(site)\n", ""),
    ("moment: No Thanks is forgotten", MOMENT, "host.record = host.record.answer(accepted = false)", "{}"),
    ("offer: a late answer counts", MOMENT, "        if (!isOpen) return\n", ""),
    ("offer: its card stays", MOMENT, "        leaves?.invoke(how)\n", ""),
    ("offer: one without room counts", MOMENT, "        if (!host.show(next)) return next.end(PageAppearanceCard.Outcome.Hidden)\n", "        host.show(next)\n"),
    ("offer: it stays after a default", MOMENT, "to.hasDefault || to.theme != offer?.theme", "to.theme != offer?.theme"),
    ("offer: it stays in other colors", MOMENT, "to.hasDefault || to.theme != offer?.theme", "to.hasDefault"),
    ("offer: another tab has it too", MOMENT, "old.tab == to.tab && ", ""),
    ("offer: another profile has it too", MOMENT, "old.profile == to.profile && ", ""),
    ("offer: a private window has it too", MOMENT, "old.isPrivate == to.isPrivate && ", ""),
    ("card: it jumps as it turns", CARD, "from = if (ink == 0.0) ENTERING else at(ink)", "from = ENTERING"),
    ("moment: Use Dark changes nothing", MOMENT, "                host.makeDefault(theme)\n", ""),
    ("fade: a choice is made twice", FADE, "        if (of.hasChanged) return\n        of.hasChanged = true\n", ""),
    ("fade: a choice is lost with its picture", FADE, "        end(was)\n        change(was)\n", "        end(was)\n"),
    ("fade: the first picture is enough", FADE, "if (--mine.open == 0) change(mine)", "change(mine)"),
    ("fade: a late picture covers the new look", FADE, "turn !== mine || mine.hasChanged", "turn !== mine"),
    ("fade: a page that cannot tell is through at once", FADE, "if (isDrawn) leave(of)", "leave(of)"),
    ("fade: it waits for a page for good", FADE, "if (turn === of) of.cancel = stage.after(FixedChoices.darkPagesCrossfadeTimeout) { leave(of) }", ""),
    ("fade: it waits for a picture for good", FADE, "mine.cancel = stage.after(FixedChoices.darkPagesCrossfadeTimeout) { change(mine) }", ""),
    ("fade: it fades twice", FADE, "turn !== of || of.isLeaving", "turn !== of"),
    ("fade: the picture stays", FADE, "        stage.clear()\n", ""),
    ("fade: the page changes before its picture", FADE, "if (panes.isEmpty()) return change(mine)", "return change(mine)"),
]

SHADES, SCRIPT, POOL = "PageShades.kt", "scripts/AppearanceScript.kt", "EnginePool.kt"
ENGINE = [
    ("script: a default begins with no page", SCRIPT, "!= PageAppearance.Off) EVERYWHERE else", "!= PageAppearance.Off) emptySet() else"),
    ("script: a site left as it is has it from the start", SCRIPT, "if (pick != PageAppearance.Off && PLAIN_HOST.matches(site))", "if (PLAIN_HOST.matches(site))"),
    ("script: a host that no rule can name", SCRIPT, "if (pick != PageAppearance.Off && PLAIN_HOST.matches(site))", "if (pick != PageAppearance.Off)"),
    ("script: www is another site", SCRIPT, 'if (!site.startsWith("www.")) add("${scheme}www.$site")', 'if (false) add("${scheme}www.$site")'),
    ("script: the sites stand in any order", SCRIPT, "choices.sites.toSortedMap()", "choices.sites.toSortedMap(reverseOrder())"),
    ("script: what a page calls by its name stays", SCRIPT, "get() = CLEARED + source", "get() = source"),
    ("shades: a page without a choice has it at its start", SHADES, "if (pickOf(document.host) == PageAppearance.Off) return judge()", ""),
    ("shades: judged while it loads", SHADES, "!isLoaded || wait != null", "wait != null"),
    ("shades: judged under a finger", SHADES, "if (!page.isMoving) return send(document)", "return send(document)"),
    ("shades: two wait for one page", SHADES, "!isLoaded || wait != null", "!isLoaded"),
    ("shades: judged twice", SHADES, "document in said || document in has || document.host == null", "document.host == null"),
    ("shades: no page of the web is judged too", SHADES, " || document.host == null) return\n        if (!page.isMoving)", ") return\n        if (!page.isMoving)"),
    ("shades: the wait of the last page goes on", SHADES, "        wait?.cancel()\n        wait = null\n        val script", "        val script"),
    ("shades: another port waits for the end", SHADES, "if (!script.beginsWith(document.origin)) return send(document)", "if (!script.beginsWith(document.origin)) return"),
    ("shades: a kept page does without it", SHADES, "{ if (!it && document === page.main) send(document) }", "{}"),
    ("shades: a late answer is for the next page", SHADES, "if (!it && document === page.main) send(document)", "if (!it) send(page.main!!)"),
    ("shades: an old choice stays in a page", SHADES, 'if (word.mode != pickOf(document.host).name.lowercase() || word.isOwn != isOwn(document.host)) page.run(choice(document), document)', ""),
    ("shades: whose choice it was does not count", SHADES, " || word.isOwn != isOwn(document.host)", ""),
    ("shades: a page that has gone speaks", SHADES, "        if (document !== page.main) return false\n        val before", "        val before"),
    ("shades: a page asks as a frame", SHADES, "!frame.isMainFrame && frame.host != null", "frame.host != null"),
    ("shades: the colours stay those of the last site", SHADES, "        colouredFor = host\n        colour()", "        colouredFor = host"),
    ("shades: a choice leaves the colours", SHADES, "        colour()\n        val document = page.main\n", "        val document = page.main\n"),
    ("shades: the same colours are asked for again", SHADES, "        if (pick == coloured) return\n", ""),
    ("shades: a page that was not judged misses the choice", SHADES, "        if (!isThere) send(document)\n", ""),
    ("shades: another page's answer counts", SHADES, "drawn(it && document === page.main)", "drawn(it)"),
    ("shades: a darkened page is looked at again", SHADES, "word.state == State.Converted && word.toward != PageAppearance.Light || ", ""),
    ("shades: a page is looked at again while it loads", SHADES, " || word.state == State.Inactive && !isLoaded", ""),
    ("shades: what has gone stays", SHADES, "        said -= document\n", ""),
    ("shades: a frame without a name follows one without", SHADES, " && frame.host != null", ""),
    ("shades: one that had it from its start is sent it again", SHADES, "        if (document !in has) has[document] = false\n", ""),
    ("shades: frames of before stay as they were", SHADES, "if (isOfPage(frame)) page.run(page.script.late, frame)", "{}"),
    ("shades: frames of others follow too", SHADES, " && frame.origin == page.main?.origin", ""),
    ("shades: frames that can ask are sent it", SHADES, " && has[document] == true", ""),
    ("shades: frames are sent it with each word", SHADES, " && before?.state != State.Converted", ""),
    ("shades: each word is news", SHADES, "return word != before", "return true"),
    ("shades: the ground is always dark", SHADES, "if (toward == PageAppearance.Light) LIGHT else DARK", "DARK"),
    ("shades: a page that is as it was has Plain's ground", SHADES, "?.takeIf { it.state == State.Converted }", ""),
    ("pool: the one made ahead has the old choices", POOL, "        warm.page?.appearancesChanged(null)\n", ""),
    ("pool: the hidden ones have the old choices", POOL, "        others.forEach { it.page.appearancesChanged(null) }\n", ""),
    ("pool: the first answer is everybody's", POOL, "if (--open == 0) then(isSure)", "then(isSure)"),
    ("pool: one that cannot tell counts as drawn", POOL, "isSure = isSure && isDrawn", "isSure = isSure || isDrawn"),
    ("pool: a window that nobody sees is waited for", POOL, "it.stand == Stand.Shown && it.window?.isSeen == true }\n        others", "it.stand == Stand.Shown }\n        others"),
]
OF_ENGINE = {SHADES: ["PageShadesTests"], SCRIPT: ["AppearanceScriptTests"], POOL: ["EnginePoolTests"]}

TESTS = {MENU: ["SiteSettingsMenuTests"], FADE: ["PageFadeTests"], MOMENT: ["PageAppearanceMomentTests"], CARD: ["PageAppearanceMomentTests"]}

LOOKS = "PageLooks.kt"
APP = [
    ("looks: the pages change before their picture", LOOKS, "if (waiting == 0) tell { }", "tell { }"),
    ("looks: a choice from elsewhere reaches no page", LOOKS, "if (waiting == 0) tell { }", "{}"),
    ("looks: after one choice none from elsewhere comes", LOOKS, "            waiting -= 1\n", ""),
    ("looks: a private choice answers the suggestion", LOOKS, "if (!isPrivate) answered()", "answered()"),
    ("looks: a default that was not saved says nothing", LOOKS, "catch (_: Exception) { notSaved() }", "catch (_: Exception) { }"),
    ("looks: a launch is no session", LOOKS, "        this.tell = tell\n        beginSession()\n", "        this.tell = tell\n"),
    ("looks: a default from Settings answers nothing", LOOKS, ".collect { answered() }", ".collect { }"),
    ("looks: it asks before it knows", LOOKS, "settings.current.value != null && notes.record.value != null", "settings.current.value != null"),
]

SETS = [(BREAKS, TESTS, "ui/shell", "testDebugUnitTest"), (ENGINE, OF_ENGINE, "engine/web", "testDebugUnitTest"), (APP, {LOOKS: ["PageLooksTests"]}, "app", "testDevFullDebugUnitTest")]

if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("page-appearance-mutants", rules, tests, module=module, task=task, only=sum(tests.values(), [])) for rules, tests, module, task in chosen], default=1))
