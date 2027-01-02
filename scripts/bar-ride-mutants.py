#!/usr/bin/env python3
"""Breaks the rules of the bar that goes with the page's scroll, of the pull and of the system's bars one by one, in a copy, and checks that the tests of
:core:browser-core notice each.

scripts/bar-ride-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (ride, size, edge, place, pull, coast, consent, system), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

RIDE, PLACE, PULL, CONSENT, SYSTEM = "BarRide.kt", "ChromeGeometry.kt", "PagePull.kt", "PullConsent.kt", "SystemBarsRule.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("size: in each frame", RIDE, "if (free <= size || now <= coveredFrom) return", "if (now <= coveredFrom) return"),
    ("size: a bar that turns back takes the larger one again", RIDE, "if (free <= size || now <= coveredFrom) return", "if (free <= size) return"),
    ("size: a spring beyond the pill frees the rest", RIDE, "now <= 1 || heading == ChromeRest.Pill", "now <= 1"),
    ("size: the way back does not know of it", RIDE, "        val _ = moment.barRested(free, page())\n", ""),
    ("size: the shorter one does not wait for the bar", RIDE, "if (arrives) follow(moment.barArrives(page()))", "follow(moment.barArrives(page()))"),
    ("size: the page does not rise", RIDE, "if (step == PageSizeMoment.Step.SizeAndRise) shell.rise()", ""),
    ("size: it does not rise as the finger leaves", RIDE, "if (moment.fingerLeft(offset)) shell.rise()", "val _ = moment.fingerLeft(offset)"),
    ("size: the rest is not told", RIDE, "            isCovered = false\n        }\n        shell.stands()\n", "            isCovered = false\n        }\n"),
    ("size: a late footer is not told", RIDE, "        shell.size(size)\n        shell.stands()\n", "        shell.size(size)\n"),
    ("size: at once the page knows its old place", RIDE, "        moment = PageSizeMoment()\n", ""),
    ("size: a rest leaves the page as it was", RIDE, "        if (!moment.waits && size != at) give(at)\n", ""),

    ("edge: nobody asked", RIDE, "private var fills = false", "private var fills = true"),
    ("edge: a footer is covered", RIDE, "fills = foot != PageFoot.Stands", "fills = true"),
    ("edge: a footer that makes room ends above the line", RIDE, "fills = foot != PageFoot.Stands", "fills = foot != PageFoot.Stands && foot != PageFoot.Lifts"),
    ("edge: it grows while the bar is away", RIDE, "} else if (fills && foot != PageFoot.None && foot != PageFoot.Clear) {", "} else if (foot != PageFoot.None && foot != PageFoot.Clear) {"),
    ("edge: text in the way makes it shorter", RIDE, "foot != PageFoot.None && foot != PageFoot.Clear", "foot != PageFoot.None"),
    ("edge: the next page has the answer of this one", RIDE, "            fills = false\n            isCovered = false\n        }\n        shell.stands()", "            isCovered = false\n        }\n        shell.stands()"),
    ("edge: an older answer counts", RIDE, "        if (ask != footAsk) return\n", ""),
    ("edge: it gets shorter under a finger", RIDE, "if (isDragging || isHeld) isCovered = true else endsAbove()", "endsAbove()"),
    ("edge: it gets shorter under a finger that rests", RIDE, "if (isDragging || isHeld) isCovered", "if (isDragging) isCovered"),
    ("edge: and as that one stops to scroll", RIDE, "        if (!isHeld) makesRoom()\n    }\n\n    private fun target", "        makesRoom()\n    }\n\n    private fun target"),
    ("edge: a footer that came under a finger is forgotten", RIDE, "private fun makesRoom() { if (isCovered && fillsWindow && rest == ChromeRest.Hidden) endsAbove() }", "private fun makesRoom() {}"),
    ("edge: and it is the next page's", RIDE, "    fun pageLeaves() {\n        isCovered = false\n", "    fun pageLeaves() {\n"),

    ("ride: what nobody scrolled moves it", RIDE, "        if (!isDragging && !isCoasting) {\n            unseen.resetTracking()\n            return collapse.resetTracking()\n        }\n", ""),
    ("ride: it moves under what stands in its place", RIDE, "        if (!mayMove) return counts()\n", ""),
    ("ride: what stands in its place leaves it small", RIDE, "if (!mayMove) return reveal(ChromeRevealReason.Find)", "if (!mayMove) return"),
    ("ride: what it did unseen is forgotten", RIDE, "            takesUnseen()\n", ""),
    ("ride: unseen it never comes back", RIDE, "== ChromeCollapse.Step.Reveal) unseen.settle(0.0)", "== ChromeCollapse.Step.Reveal) return"),
    ("ride: unseen it moves with a short page", RIDE, "        if (!isLongEnough) return\n        if (unseen", "        if (unseen"),
    ("ride: a question leaves it small, unseen", RIDE, "    fun reveal(reason: ChromeRevealReason) {\n        unseen.settle(0.0)\n", "    fun reveal(reason: ChromeRevealReason) {\n"),
    ("ride: another page leaves it small, unseen", RIDE, "        unseen.settle(0.0)\n        snap(", "        snap("),
    ("ride: another tab leaves it small, unseen", RIDE, "        unseen.settle(0.0)\n        rested(", "        rested("),
    ("ride: the finger that is there is no more", RIDE, "if (isDragging) put() else rested(collapse.rest)", "rested(collapse.rest)"),
    ("ride: a bar on its way is at rest", RIDE, "heading == null && collapse.progress == collapse.rest.progress", "true"),
    ("ride: a short page moves it", RIDE, "        if (!isLongEnough) return\n        val step", "        val step"),
    ("ride: judged by the page as it is now", RIDE, "content - room.whole > collapse.distance * 2", "content - height(size) > collapse.distance * 2"),
    ("ride: it hides on a page under two screens", RIDE, "mayHide && content >= room.window * 2", "mayHide"),
    ("ride: it hides where it may not", RIDE, "mayHide && content >= room.window * 2", "content >= room.window * 2"),
    ("ride: it stays away on a page that got short", RIDE, "if (isHidden && !allowsHiding) return reveal(ChromeRevealReason.ShortPage)", ""),
    ("ride: it stays away where it may not", RIDE, "if (!mayHide && collapse.rest == ChromeRest.Hidden)", "if (false)"),
    ("ride: a finger does not take it on its way", RIDE, "if (to != null && to != ChromeRest.Hidden && collapse.progress <= 1)", "if (false)"),
    ("ride: a finger stops one that goes off", RIDE, "if (to != null && to != ChromeRest.Hidden && collapse.progress <= 1)", "if (to != null)"),
    ("ride: a fast move up counts as a slow one", RIDE, "velocity = if (isDragging && isHidden) velocity else 0.0", "velocity = 0.0"),
    ("ride: another page does not wait for the finger", RIDE, "        comesAtRelease = isDragging\n        if (isDragging) return\n", ""),
    ("ride: another page leaves it as it is", RIDE, "if (comes || !isLongEnough", "if (!isLongEnough"),
    ("ride: a flick to the top leaves the pill", RIDE, " || ChromeCollapse.staysAtTop(offset, 0.0, offset + coast)", ""),
    ("ride: a coast is nobody's", RIDE, "isCoasting = coast != 0.0", "isCoasting = false"),
    ("ride: a coast never ends", RIDE, "fun coastEnded() { isCoasting = false }", "fun coastEnded() {}"),
    ("ride: one that is there comes back again", RIDE, "        if ((heading?.progress ?: collapse.progress) == 0.0) return\n", ""),
    ("ride: another tab has it as it was", RIDE, "        unseen.settle(0.0)\n        rested(ChromeRest.Expanded)\n    }\n\n    /**\n     * @param assists", "        unseen.settle(0.0)\n    }\n\n    /**\n     * @param assists"),

    ("place: the pill lies on the buttons", PLACE, "systemButtons > 0 -> viewHeight - systemButtons - edgeMargin", "false -> 0.0"),
    ("place: the glass fades with its signs", PLACE, "return 1 - open / (1 - FixedChoices.chromeGlowOpacity.dark * alpha)", "return alpha"),
    ("place: the glow under the glass counts for nothing", PLACE, "return 1 - open / (1 - FixedChoices.chromeGlowOpacity.dark * alpha)", "return 1 - open"),
    ("place: the glass never goes", PLACE, "if (alpha <= 0) return 0.0", ""),
    ("place: the strip lies on the buttons", PLACE, "systemButtons + swiftMax(revealEdgeMinimum, framelessEdge)", "swiftMax(revealEdgeMinimum, framelessEdge)"),

    ("pull: the page goes as far as the finger", PULL, "return height * (1 - 1 / (beyond * RUBBER / height + 1))", "return beyond"),
    ("pull: the page hears of the finger", PULL, "fun told(y: Double): Double = swiftMin(y, from)", "fun told(y: Double): Double = y"),
    ("pull: each step begins it anew", PULL, "if (from == Double.POSITIVE_INFINITY) from = y", "from = y"),
    ("pull: caught it jumps to its place", PULL, "if (way > 0 && way < height) from = y - height / RUBBER * (1 / (1 - way / height) - 1)", "from = y"),
    ("coast: without its sign", PULL, ".withSign(speed)", ""),
    ("coast: a slow finger flicks", PULL, "if (!(pace >= LEAST)) return 0.0", ""),
    ("coast: no largest speed", PULL, "swiftMin(abs(speed), MOST)", "abs(speed)"),
    ("coast: half the brake", PULL, "private const val FRICTION = 0.015", "private const val FRICTION = 0.0075"),

    ("consent: the arrow does not wait", CONSENT, "val isGiven get() = isDown && mayReload == true", "val isGiven get() = isDown && mayReload != false"),
    ("consent: a page that said no loads", CONSENT, "            mayReload == false -> Act.Leave\n            !isArmed", "            mayReload == false && isArmed -> loads()\n            !isArmed"),
    ("consent: one that is not armed loads", CONSENT, "            !isArmed -> if (isOwed) Act.None else Act.Leave\n", ""),
    ("consent: a second finger takes back what the first is owed", CONSENT, "!isArmed -> if (isOwed) Act.None else Act.Leave", "!isArmed -> Act.Leave.also { isOwed = false }"),
    ("consent: let go before the answer it loads nothing", CONSENT, "isOwed = true }", "isOwed = false }"),
    ("consent: it loads twice", CONSENT, "        val isDue = isOwed\n        isOwed = false\n", "        val isDue = isOwed\n"),
    ("consent: a late no counts for nothing", CONSENT, "isNews && (isDown || isDue) -> Act.Leave", "isNews && isDue -> Act.Leave"),
    ("consent: a no that is known leaves again", CONSENT, "isNews && (isDown || isDue) -> Act.Leave", "isDown || isDue -> Act.Leave"),
    ("consent: the wait answers after the page", CONSENT, "if (isAsked && isAwaited) answered", "if (isAsked) answered"),
    ("consent: each pull waits anew", CONSENT, "if (!isAwaited || isAsked) return false", "if (!isAwaited) return false"),
    ("consent: a finger that has had its load goes on", CONSENT, "    private fun loads(): Act {\n        isDown = false\n", "    private fun loads(): Act {\n"),
    ("consent: an ended pull still owes", CONSENT, "        isDown = false\n        isOwed = false\n    }\n}", "        isDown = false\n    }\n}"),
    ("consent: the next page has this one's answer", CONSENT, "    fun ended() {\n        mayReload = null\n", "    fun ended() {\n"),
    ("consent: the next page is not asked", CONSENT, "        mayReload = null\n        isAsked = false\n", "        mayReload = null\n"),

    ("system: a tablet hides its clock", SYSTEM, " && height < tabletLeast", ""),
    ("system: a window beside another hides it", SYSTEM, " && width == screenWidth && height == screenHeight", ""),
    ("system: an upright phone hides it", SYSTEM, "width > height && ", ""),
    ("system: frameless hides the buttons", SYSTEM, "isFrameless && !hasButtons", "isFrameless"),
    ("system: on its side the clock comes to stay", SYSTEM, "if (isFrameless) SystemBars.ComesBack.ToStay else SystemBars.ComesBack.ForAMoment", "SystemBars.ComesBack.ToStay"),
]

TESTS = {RIDE: {"BarRideTests"}, PLACE: {"BarRideTests"}, PULL: {"PagePullTests"}, CONSENT: {"PullConsentTests"}, SYSTEM: {"SystemBarsRuleTests"}}

if __name__ == "__main__":
    sys.exit(mutants.main("bar-ride-mutants", BREAKS, TESTS))
