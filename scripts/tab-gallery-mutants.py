#!/usr/bin/env python3
"""Breaks the rules of the tab gallery one by one, in a copy, and checks that the tests of :ui:tab-gallery, :ui:shell and :app notice each.

scripts/tab-gallery-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (place, move, scroll, lift, touch, read, ground, list, close, window, menu, bar), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

PLACE, MOVE, SCROLL, LIST, GROUND, LIFT = "TabGalleryLayout.kt", "CardMotion.kt", "CardScroll.kt", "GalleryTabs.kt", "PageGround.kt", "CardLift.kt"
TOUCH, TAB = "CardTouch.kt", "GalleryTab.kt"
BAR_TURN, CHROME = "BarTurn.kt", "GalleryChrome.kt"
CLOSING, GALLERY_MENU, TABS_MENU, REGISTRY, FLOWS = "TabClosing.kt", "GalleryMenu.kt", "TabsMenu.kt", "WindowRegistry.kt", "TabFlows.kt"

# Name, file, the line as it is, the line broken.
CARDS = [
    ("place: a camera covers the cards", PLACE, "max(safeTop, if (isCascade) occludedTop else 0.0)", "safeTop"),
    ("place: a camera at the side lowers the cards", PLACE, " && it.maxY <= height / 2", ""),
    ("place: a low camera lowers the cards", PLACE, " && it.minY < height / 4", ""),
    ("place: a camera beside the cards lowers them", PLACE, "it.maxX > left && it.minX < right && ", ""),
    ("place: the last camera counts, not the deepest", PLACE, "atTheTop.maxOfOrNull { it.maxY }", "atTheTop.lastOrNull()?.maxY"),
    ("place: a camera takes all the room", PLACE, "min(atTheTop.maxOfOrNull { it.maxY } ?: 0.0, height / 5)", "atTheTop.maxOfOrNull { it.maxY } ?: 0.0"),
    ("place: a grid's card is as long as the page", PLACE, "else -> pageAspect.coerceIn(FixedChoices.tabGalleryGridAspect.min, FixedChoices.tabGalleryGridAspect.max)", "else -> pageAspect"),
    ("place: few tabs stay small", PLACE, "val isSparse = !isCascade && tabCount in 1..FixedChoices.tabGallerySparseCount && isWideCountReadable", "val isSparse = false"),
    ("place: columns too narrow to read", PLACE, " && gridCardWidth(wideCount) >= FixedChoices.tabGalleryMinGridCardWidth", ""),
    ("place: one row on a page", PLACE, "min(min(gridCardWidth(columns), forTwoRows), if", "min(gridCardWidth(columns), if"),
    ("place: a second row is lost by rounding", PLACE, "if (!isCascade && it > roomForTwoRows && roomForTwoRows >= 1) floor(roomForTwoRows) else it", "it"),
    ("place: a card in a low window has no height", PLACE, " && roomForTwoRows >= 1", ""),
    ("place: less than a dp is rounded to nothing", PLACE, "roomForTwoRows >= 1)", "roomForTwoRows >= thumbnailAspect)"),
    ("place: words under the next card", PLACE, "((width - safeRight - left) / cardWidth).coerceIn(siteColumnMinShare, 1.0)", "1.0"),
    ("place: a sparse grid is not centred", PLACE, "val centeredRows = if (isSparse) min(rows, (tabCount + columns - 1) / columns) else rows", "val centeredRows = rows"),
    ("place: half a page more", PLACE, "else -> (count + cardsPerPage - 1) / cardsPerPage", "else -> count / cardsPerPage"),
    ("place: a card jumps between two places", PLACE, "fraction > 0.0001 ->", "fraction > 2.0 ->"),
    ("place: a card at the edge is left out", PLACE, "ceil(at + CascadeCurve.farthestRight).toInt()", "at.toInt()"),
    ("place: a low window is the grid", PLACE, " || height < FixedChoices.galleryGridHeight", ""),
    ("place: a card on its side is too low", PLACE, "if (width > height) 0.0 else safeTop", "safeTop"),
    ("place: an upright card is too long", PLACE, "if (width > height) 0.0 else safeTop", "0.0"),
    ("place: a flick moves nothing", PLACE, "if (stop == start && abs(velocity) > minimumFlick) stop += if (velocity > 0) 1 else -1", ""),
    ("place: a flick back goes on", PLACE, "stop += if (velocity > 0) 1 else -1", "stop += 1"),
    ("place: two pages at once", PLACE, "if (!isCascade) stop = stop.coerceIn(start - 1, start + 1)", ""),
    ("place: past the last card", PLACE, "stop.coerceIn(0.0, stopCount(count) - 1.0) * snapUnit", "stop * snapUnit"),

    ("move: a second change forgets the first", MOVE, "slots.getOrPut(id) { Way() }.value += by", "slots[id] = Way(by)"),
    ("move: a new card is there at once", MOVE, "growing[id] = Way(-1.0)", "Unit"),
    ("move: the scroll jumps", MOVE, "shift.value += by", "Unit"),
    ("move: the wait counts as motion", MOVE, "val seconds = if (isFirst) 0.0 else", "val seconds ="),
    ("move: a late frame leaps", MOVE, ".coerceIn(0.0, LONGEST_FRAME)", ""),
    ("move: it moves where nothing may", MOVE, "if (on.reducesMotion || !on.isShown) return complete()", ""),
    ("move: nobody hears of the end", MOVE, "due.forEach { it() }", ""),

    ("scroll: the finger's speed is lost", SCROLL, "private val push = speed + pace * way", "private val push = pace * way"),
    ("scroll: it shoots far over the end", SCROLL, "private val pace = max(PACE,", "private val pace = PACE + 0 * max(PACE,"),
    ("scroll: no band at the first card", SCROLL, "wanted < 0 -> -give(-wanted, width)", "wanted < 0 -> wanted"),
    ("scroll: a finger that takes hold makes it jump", SCROLL, "shown < 0 -> -taken(-shown, width)", "shown < 0 -> shown"),
    ("scroll: it rests beside the card", SCROLL, "end?.let { offset = it.to }", ""),

    ("scroll: it runs on to cards that are gone", SCROLL, "end?.takeIf { it.to > last } ?: return", "end?.takeIf { false } ?: return"),
    ("scroll: a shorter list stops it", SCROLL, "settle(last, end.speed(shown),", "settle(last, 0.0,"),

    ("lift: a flick is not enough", LIFT, "speed < -CLOSE_SPEED -> true", "speed < -CLOSE_SPEED -> false"),
    ("lift: flicked down it closes", LIFT, "speed > KEEP_SPEED -> false", "speed > KEEP_SPEED -> true"),
    ("lift: where it would have come to does not count", LIFT, "offset + speed / 1_000 * SLOWING / (1 - SLOWING) <", "offset <"),
    ("lift: a thumb's arc scrolls", LIFT, "-down > abs(across) * UP_SLOPE", "-down > abs(across)"),
    ("lift: down it goes with the finger", LIFT, "if (way <= 0 || height <= 0) way else", "if (true) way else"),
    ("lift: caught below its place it jumps", LIFT, "if (offset <= 0 || height <= 0) offset else", "if (true) offset else"),
    ("lift: it jumps as it is taken", LIFT, " - takeUp * max(0.0, 1 - abs(way - takeUp) / TAKE_UP)", ""),
    ("lift: caught on its way it jumps", LIFT, "from = CardSwipe.way(driver.stop(), height)", "from = 0.0"),
    ("lift: the way back over the line is not felt", LIFT, "if (wasArmed) HapticKind.Selection else null", "null"),
    ("lift: an old flick throws it", LIFT, "        this.speed = 0.0\n", ""),

    ("touch: a second finger lifts a card", TOUCH, "if (isOpen) card = null", "Unit"),
    ("touch: a second finger takes a lifted card away", TOUCH, "if (isOpen) card = null", "card = null"),
    ("touch: a finger that stopped the cards lifts with two", TOUCH, "if (isOpen) card = null", "if (turn == Turn.Undecided) card = null"),
    ("touch: the card of a closed tab stays held", TOUCH, "if (held == id) finish()", "Unit"),
    ("touch: any closed tab ends the lift", TOUCH, "if (held == id) finish()", "if (held != null) finish()"),
    ("touch: a closed tab ends one that holds nothing", TOUCH, "if (held == id) finish()", "if (card == id) finish()"),
    ("touch: the finger that is left jumps", TOUCH, "        downY += y - this.y\n", ""),
    ("touch: the scroll jumps to the finger that is left", TOUCH, "        downY += y - this.y\n        this.x = x\n", "        downY += y - this.y\n"),
    ("touch: it goes on with the finger that left", TOUCH, "    fun goOn(pointer: Int, x: Float, y: Float) {\n        this.pointer = pointer\n", "    fun goOn(pointer: Int, x: Float, y: Float) {\n"),
    ("touch: it changes its mind", TOUCH, "if (!isOpen || hypot", "if (hypot"),
    ("touch: the next one begins beside", TOUCH, "        isDown = false\n        isBeside = false\n", "        isDown = false\n"),

    ("read: always the one before", TAB, "drop(at + 1) + take(at + 1).asReversed()", "take(at + 1).asReversed() + drop(at + 1)"),
    ("read: none after the last", TAB, "drop(at + 1) + take(at + 1).asReversed()", "drop(at + 1)"),
    ("read: the first one at the end", TAB, "take(at + 1).asReversed()", "take(at + 1)"),
    ("read: a card that went too", TAB, ".firstOrNull { isThere(it.id) }", ".firstOrNull { it.id != id }"),

    ("ground: no colour is stronger", GROUND, " * FixedChoices.galleryGroundSaturation", ""),
    ("ground: a colour leaves its range", GROUND, "(value - grey) * FixedChoices.galleryGroundSaturation).coerceIn(0.0, 255.0)", "(value - grey) * FixedChoices.galleryGroundSaturation)"),
    ("ground: it is as bright as the page", GROUND, " * FixedChoices.galleryGroundShare", ""),
    ("ground: half the blur", GROUND, "FixedChoices.galleryGroundBlur / SIDE", "FixedChoices.galleryGroundBlur / SIDE / 2"),
    ("ground: blurred in one direction", GROUND, "blurred(across, all.height, all.width, weights)", "blurred(across, all.height, all.width, floatArrayOf(1f))"),
    ("ground: the page at the window's corner", GROUND, "(y - top)", "y"),
]
LISTS = [
    ("list: Plain's own empty tab is a card", LIST, "if (store().userTabCount(window, isPrivate) == 0) emptyList() else store().tabs(", "store().tabs("),
    ("list: a tab is made anew each time", LIST, "?.takeIf { it.first === entry }", "?.takeIf { false }"),
    ("list: a card does not hear of its picture", LIST, "entry.thumbnail?.revision", "null"),
    ("list: a tab that is gone takes the offer along", LIST, "if (id in store().tabs) closed = ", "closed = "),
    ("list: New Tab beside an empty one", LIST, "val lone = store().loneFallback(window, isPrivate)", "val lone: TabID? = null"),
    ("list: each way back from private opens one more", LIST, "if (last != null && last.url == null) store().select(last.id) else new()", "new()"),
    ("list: the way back from private shows a page", LIST, "last != null && last.url == null", "last != null"),
    ("list: a search opens after the last card", LIST, "shown != null || showsPrivate == isPrivate", "shown != null"),
    ("list: Plain's own empty tab counts as closing", LIST, "if (store().userTabCount(window, isPrivate) == 0) emptyList() else store().tabsToClose", "store().tabsToClose"),
    ("list: private has a last close", LIST, "!isPrivate && store()", "store()"),
    ("list: the whole list does not come back", LIST, "closed = closing.closeAll(", "val _ = closing.closeAll("),
    ("list: another window's close comes back first", LIST, "reopenLastClosed(store().profileID(window), window)", "reopenLastClosed(store().profileID(window))"),

    ("list: the others do not come back", LIST, "closed = closing.closeOthers(", "val _ = closing.closeOthers("),
    ("list: the others count the close before", LIST, "lastOrNull { it.id == closed }", "lastOrNull()"),

    ("close: always the opener", CLOSING, "if (wentOn(tab)) ", "if (false) "),
    ("close: never the opener", CLOSING, "if (wentOn(tab)) ", ""),
    ("close: the opener is forgotten too late", CLOSING, "            if (wentOn(tab)) it.forgetOpener(tab)\n            it.close(tab)\n", "            it.close(tab)\n            if (wentOn(tab)) it.forgetOpener(tab)\n"),
    ("close: an empty tab brings back the close before", CLOSING, ".takeIf { it != before }", ""),
    ("close: a tab that came since goes too", CLOSING, "it.closeOtherTabs(keeping, confirmed)", "it.closeOtherTabs(keeping)"),
    ("close: all takes a tab that came since", CLOSING, "it.closeAllTabs(window, isPrivate, confirmed = confirmed)", "it.closeAllTabs(window, isPrivate)"),
    ("close: a pinned tab does not show", CLOSING, "if (hadOne && it.selectedTabID(window) == null)", "if (false)"),
]
WINDOWS = [
    ("window: a tab that comes back stays covered", REGISTRY, "live[other]?.let(::clear)", "Unit"),
    ("window: a window that shows another tab is cleared", REGISTRY, " && store.selectedTabID(other) in ids", ""),
    ("window: nobody hears of a close", FLOWS, "        if (change.recentlyClosedChanged) closed.value = store.recentlyClosed\n", ""),
    ("window: the next store's closed tabs are not told", FLOWS, "        closed.value = next.recentlyClosed\n", ""),
]
MENU = [
    ("menu: the gallery's question is jumped over", GALLERY_MENU, "action = askToCloseAll", "action = reopen"),
    ("menu: private has the other list's words", GALLERY_MENU, "if (rules.state.isPrivateList) string", "if (false) string"),
    ("menu: an empty tab has a link", GALLERY_MENU, "if (hasPage) {", "if (true) {"),
    ("menu: nobody hears of the swipe", GALLERY_MENU, "text(string.s_or_swipe_the_card_up_078faeb5)", "null"),
    ("menu: a card's closing stands in black", GALLERY_MENU, '"card.closeTab", isDestructive = true', '"card.closeTab"'),
    ("menu: closing stands in black", GALLERY_MENU, '"gallery.closeAll", isDestructive = true', '"gallery.closeAll"'),
]
TURN_RULES = [
    ("bar: what comes does not wait", BAR_TURN, "callOff = after(BarTurnMotion.glideDelay) { if (mayMove()) row.arrives() else row.lands() }", "row.arrives()"),
    ("bar: it moves under a finger", BAR_TURN, "if (!mayMove()) return row.lands()", "Unit"),
    ("bar: a finger that comes between is not seen", BAR_TURN, "{ if (mayMove()) row.arrives() else row.lands() }", "{ row.arrives() }"),
    ("bar: the row before comes too", BAR_TURN, "        shown = next\n        callOff()\n", "        shown = next\n"),
    ("bar: the same row turns", BAR_TURN, "if (next == shown) return", "Unit"),
    ("bar: its end leaves it half done", BAR_TURN, "        callOff = {}\n        row.lands()\n", "        callOff = {}\n"),
    ("bar: the glass keeps the room of New Tab", CHROME, "if (newTab) TRAILING else", "if (true) TRAILING else"),
    ("bar: the glass keeps the room of Done", CHROME, "if (done) 0f else Metrics", "if (true) 0f else Metrics"),
]
BAR_MENU = [
    ("menu: many tabs go unasked", TABS_MENU, "if (CloseOthersWording.asks(closes.others))", "if (false)"),
    ("menu: one tab is asked about", TABS_MENU, "if (CloseOthersWording.asks(closes.others))", "if (true)"),
    ("menu: all go unasked", TABS_MENU, 'ask(closeQuestion(name, "confirm.closeAllTabs", closes.all))', "closes.all()"),
    ("menu: others that are not there", TABS_MENU, " && closes.others > 0", ""),
    ("menu: all are counted by the bar", TABS_MENU, "CloseAllWording.title(closes.everyOne", "CloseAllWording.title(rules.state.closableInList"),
    ("menu: a closed tab does not come back", TABS_MENU, "if (rules.menuReopenClosedTab) row", "if (false) row"),
]

if __name__ == "__main__":
    parts = [
        (CARDS, {PLACE: ["TabGalleryMetricsTests"], MOVE: ["CardMotionTests"], SCROLL: ["CardScrollTests"], GROUND: ["PageGroundTests"], LIFT: ["CardLiftTests"],
                 TOUCH: ["CardTouchTests"], TAB: ["GalleryTabTests"]}, "ui/tab-gallery", "testDebugUnitTest", None),
        (LISTS, {LIST: ["GalleryTabsTests"], CLOSING: ["TabClosingTests"]}, "app", "testDevFullDebugUnitTest", "app/src/main/kotlin/com/plainbrowser/app/"),
        (WINDOWS, {REGISTRY: ["WindowRegistryTests"], FLOWS: ["TabFlowsTests"]}, "app", "testDevFullDebugUnitTest", "app/src/main/kotlin/com/plainbrowser/app/"),
        (MENU, {GALLERY_MENU: ["GalleryMenuTests", "CardMenuTests"]}, "ui/tab-gallery", "testDebugUnitTest", None),
        (TURN_RULES, {BAR_TURN: ["BarTurnTests"], CHROME: ["BarTurnTests"]}, "ui/tab-gallery", "testDebugUnitTest", None),
        (BAR_MENU, {TABS_MENU: ["TabsMenuTests"]}, "ui/shell", "testDebugUnitTest", None),
    ]
    wanted = sys.argv[1:]
    chosen = [part for part in parts if not wanted or any(word in rule[0] for rule in part[0] for word in wanted)]
    sys.exit(max([mutants.main("tab-gallery-mutants", rules, tests, module, task, sources, only=[f"*{name}" for names in tests.values() for name in names]) for rules, tests, module, task, sources in chosen], default=1))
