#!/usr/bin/env python3
"""Breaks the rules of the phone's bar one by one, in a copy, and checks that the tests of :core:browser-core notice each.

scripts/phone-bar-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (lead, fit, row, inset, gate, history, signs), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

LEAD, FIT, ROW, INSET, GATE, HISTORY, SIGNS = "PillLead.kt", "PillFit.kt", "PhoneBarSlots.kt", "BottomInset.kt", "BarGate.kt", "HistoryMenu.kt", "StatusSigns.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("lead: Translated goes before Reader", LEAD, "isReader -> Reader", "isReader && !isTranslated -> Reader"),
    ("lead: Post View is none", LEAD, "isPostView -> PostView", "false -> PostView"),

    ("fit: the mark fades with the host", FIT, "ceil(width(text.upTo(text.string.length - hostLength)) * scale)", "0.0 * hostLength"),
    ("history: Back to an opener has a list", HISTORY, "reach.back && rules.back.isEnabled", "rules.back.isEnabled"),
    ("history: a narrow bar hides the pages forward", HISTORY, "forward && !rules.forwardInPhoneBar", "false"),
    ("history: the pages forward are listed twice", HISTORY, "forward && !rules.forwardInPhoneBar", "forward"),
    ("history: a page without a title has an empty row", HISTORY, "if (title.isEmpty()) HistoryRow(site ?: address, null) else ", ""),
    ("history: a site with its www", HISTORY, '?.removePrefix("www.")', ""),
    ("history: blue counts as light", HISTORY, "0.0722 * light(0)", "0.7152 * light(0)"),
    ("history: no ground is dark", HISTORY, "< light(FixedChoices.darkGroundWhite)", "< 0.0"),
    ("signs: a veil is not seen", HISTORY, "* (1 - strength) +", "* 1.0 +"),
    ("signs: a listener waits for the next turn", SIGNS, "            isOverDark?.let { value?.invoke(it) }\n", ""),
    ("signs: told in each frame", SIGNS, "if (isDark == isOverDark) return\n", ""),
    ("signs: another ground or veil waits for the next motion", SIGNS, "        this.fieldVeil = fieldVeil\n        tell()\n", "        this.fieldVeil = fieldVeil\n"),
    ("signs: a veil is always whole", SIGNS, "/ 255.0 * share", "/ 255.0"),
    ("signs: the field dims nothing", SIGNS, "under(fieldVeil, field, ground ?: return)", "ground ?: return"),
    ("signs: the sheet dims nothing", SIGNS, "under(sheetVeil, sheet, ", "under(0, sheet, "),
    ("signs: a held row's menu dims nothing", SIGNS, "under(sheetVeil, menu, ", "under(0, menu, "),
    ("signs: the field over the sheet", SIGNS, "under(sheetVeil, sheet, under(fieldVeil, field, ground ?: return))", "under(fieldVeil, field, under(sheetVeil, sheet, ground ?: return))"),
    ("signs: the field has the sheet's veil", SIGNS, "under(fieldVeil, field", "under(sheetVeil, field"),
    ("fit: Reload stays beside a name that is cut", FIT, "wholeName <= pillWidth - leadingRoom(glyphs.count) - RELOAD_ROOM", "true"),
    ("fit: Reload without its room", FIT, "wholeName <= pillWidth - leadingRoom(glyphs.count) - RELOAD_ROOM", "wholeName <= pillWidth - leadingRoom(glyphs.count)"),
    ("fit: the glyphs stay while a site is cut", FIT, "if (parts?.isRegistrable == true) wholeName else", "if (false) wholeName else"),
    ("fit: the package stays longest", FIT, "if (left.packages && !fits(counted())) left = left.copy(packages = false)", ""),
    ("fit: the comments never leave", FIT, "if (left.comments && !fits(counted())) left = left.copy(comments = false)", ""),
    ("fit: Page Appearance never leaves", FIT, "if (isNarrowRow && left.appearance && !fits(left.count)) left = left.copy(appearance = false)", ""),
    ("fit: Page Appearance leaves a wide row", FIT, "if (isNarrowRow && left.appearance && !fits(left.count))", "if (left.appearance && !fits(left.count))"),
    ("fit: always the whole host", FIT, "if (alone != null && lengthOf(whole.mustFit) > room) alone else whole", "whole"),
    ("fit: always the site alone", FIT, "if (alone != null && lengthOf(whole.mustFit) > room) alone else whole", "alone ?: whole"),
    ("fit: the word stays before a host that is cut", FIT, "if (page.lead == null || lengthOf(texts.resting) <= room) texts.resting else compact", "texts.resting"),
    ("fit: never a lead's word", FIT, "if (page.lead == null || lengthOf(texts.resting) <= room) texts.resting else compact", "if (page.lead == null) texts.resting else compact"),
    ("fit: Not Secure in words however long", FIT, "if (lengthOf(it) <= room) return it", "return it"),
    ("fit: Not Secure never in words", FIT, "if (lengthOf(it) <= room) return it", ""),
    ("fit: ten characters of a site are enough", FIT, "if (parts?.isRegistrable == true) characters else least", "least"),
    ("fit: Private never leaves", FIT, "if (!kept.fits || kept.characters < enough) kept = kept(plain, keep, withWord = false, room)", ""),
    ("fit: the warning never leaves", FIT, "if (bare.characters > kept.characters) kept = bare", ""),
    ("fit: the warning leaves a pill that is not private", FIT, "if (unmarked != null && page.lead == PillLead.NotSecure) resting(page, null, siteAlone) else null", "null"),
    ("fit: each cut is tried", FIT, "if (fits(cutEnd(string, keep, middle))) high = middle else low = middle + 1", "if (fits(cutEnd(string, keep, low))) high = low else low += 1"),
    ("fit: the subdomain reads as the site", FIT, "PillText(parts.subdomain, PillInk.Quiet) + site", "PillText(parts.subdomain, PillInk.Site) + site"),
    ("fit: a search keeps its line breaks", FIT, "PillText(oneLine(page.query), PillInk.Site)", "PillText(page.query, PillInk.Site)"),
    ("fit: a search hides Reader", FIT, "if (page.query != null && lead == null) return", "if (page.query != null) return"),
    ("fit: an empty private tab has no mark", FIT, "if (page.isPrivate) marked(it, page.address != null) else it", "if (page.isPrivate && page.address != null) marked(it, true) else it"),
    ("fit: a long name is drawn whole", FIT, "if (hostFades && room > 0 && ceil(natural) > ceil(room) + HALF)", "if (false)"),
    ("fit: it shrinks without end", FIT, "scale = maxOf(FixedChoices.pillHostMinimumScale, floor(room / natural * 100) / 100)", "scale = floor(room / natural * 100) / 100"),
    ("fit: it fades at its tail", FIT, "if (fades) start + room - natural * scale else", "if (fades) start else"),
    ("fit: in the middle of its room", FIT, "val middle = (pillWidth - seen) / 2", "val middle = start + (room - seen) / 2"),
    ("fit: under Reload", FIT, "swiftMax(start, swiftMin(middle, start + room - seen))", "middle"),

    ("row: no end to its width", ROW, "swiftMin(MAX_WIDTH, lane.width - 2 * MARGIN)", "lane.width - 2 * MARGIN"),
    ("row: at the lane's start", ROW, "lane.start + (lane.width - it) / 2", "lane.start + MARGIN"),
    ("row: the start screen's slots as a page's", ROW, "if (isBesidePill) ChromeGeometry.barHeight else FixedChoices.topBarHeight", "FixedChoices.topBarHeight"),
    ("row: Back on the start screen", ROW, "if (isBesidePill) emptyList() else BarButtonKind", "BarButtonKind"),
    ("row: no gap", ROW, "maxOf(1, before.size) * slot + ChromeGeometry.gap", "maxOf(1, before.size) * slot"),
    ("row: a finger has 44", ROW, "private const val REACH = 4.0", "private const val REACH = 0.0"),
    ("row: a finger takes the pill's end", ROW, "private const val REACH = 4.0", "private const val REACH = 8.0"),

    ("inset: the line alone", INSET, "swiftMax(mandatoryGestures, swiftMax(tappable, navigationBar))", "navigationBar"),
    ("inset: the gestures alone", INSET, "swiftMax(mandatoryGestures, swiftMax(tappable, navigationBar))", "mandatoryGestures"),
    ("inset: a hidden line has no room", INSET, "if (hidesItsLine) swiftMax(told, FixedChoices.hiddenGestureLineInset) else told", "told"),
    ("inset: room for a line where there are no gestures", INSET, "!hasButtons && sideGestures > 0", "!hasButtons"),

    ("gate: nothing waits", GATE, "if (isHeld) waiting[kind] = change else change()", "change()"),
    ("gate: no turn for the lift", GATE, "nextTurn { if (generation == asked) release() }", "release()"),
    ("gate: a new touch does not count", GATE, "nextTurn { if (generation == asked) release() }", "nextTurn { release() }"),
    ("gate: a lift ends an open menu's hold", GATE, "if (isTouched || openMenus > 0) return", "if (isTouched) return"),
    ("gate: a menu's end ends the finger's hold", GATE, "if (isTouched || openMenus > 0) return", "if (openMenus > 0) return"),
    ("gate: a menu alone does not hold", GATE, "openMenus += 1\n        hold()", "openMenus += 1"),
    ("gate: held without end", GATE, "if (isHeld && hold == begun) leftFront()", ""),
    ("gate: an old limit ends a new hold", GATE, "if (isHeld && hold == begun) leftFront()", "if (isHeld) leftFront()"),
    ("gate: each touch has its own limit", GATE, "if (isHeld) return\n        isHeld = true", "isHeld = true"),
    ("gate: a change of a change jumps ahead", GATE, "            first.value()\n        }\n        isHeld = false", "            isHeld = false\n            first.value()\n        }"),
    ("gate: nobody hears of the release", GATE, "if (had) released()", ""),
    ("gate: a menu is forgotten in the front", GATE, "openMenus = 0\n        generation += 1", "generation += 1"),
]

# Which classes test the rules of a file.
TESTS = {
    LEAD: ["PillLeadTests"],
    FIT: ["PillFitTests"],
    ROW: ["PhoneBarSlotsTests"],
    INSET: ["BottomInsetTests"],
    GATE: ["BarGateTests"],
    HISTORY: ["HistoryMenuTests", "StatusSignsTests"],
    SIGNS: ["StatusSignsTests"],
}

if __name__ == "__main__":
    sys.exit(mutants.main("phone-bar-mutants", BREAKS, TESTS))
