package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** Frameless mode's rules (iPhone: docs/research/frameless-plan.md, section 2). */
class FramelessRulesTests {
    private val reading = FramelessState(url = "https://site.example/a")

    /** Any web page, whatever it did to its fields and however far its load is. */
    @Test fun aWebPageMayHideItsControls() {
        expect(FramelessRules.mayHide(reading))
        for (state in listOf(
            reading.copy(condition = PageCondition.Loading), reading.copy(condition = PageCondition.Loading, hasDrawn = false),
            reading.copy(hasDrawn = false), reading.copy(isInPageField = true)
        )) expect(FramelessRules.mayHide(state), "$state")
        expect(!FramelessRules.mayHide(reading.copy(isKeyboardUp = true)), "somebody types")
        expect(!FramelessRules.mayHide(reading.copy(isInFront = false)), "nobody sees it")
        for (condition in listOf(PageCondition.Loading, PageCondition.Loaded)) {
            for (address in listOf(null, "about:blank", "file:///a.html")) {
                expect(!FramelessRules.mayHide(reading.copy(condition = condition, url = address)), "$condition $address")
            }
        }
    }

    /** Only an assistive technology ends it. Whatever else needs the bars has them for a while. */
    @Test fun whatNeedsTheBarsIsAPause() {
        val pauses = listOf(
            FramelessPause.Page to reading.copy(url = null), FramelessPause.Page to reading.copy(url = "about:blank"),
            FramelessPause.Page to reading.copy(condition = PageCondition.Failed),
            FramelessPause.Page to reading.copy(condition = PageCondition.Crashed),
            FramelessPause.Page to reading.copy(condition = PageCondition.AwaitingResubmit),
            FramelessPause.Screen to reading.copy(isCovered = true), FramelessPause.Panes to reading.copy(hasOtherPane = true),
            FramelessPause.Question to reading.copy(hasOpenQuestion = true),
            FramelessPause.Field to reading.copy(isKeyboardUp = true), FramelessPause.Field to reading.copy(isInPageField = true),
            FramelessPause.Reader to reading.copy(isReaderOpen = true)
        )
        for ((cause, state) in pauses) {
            expect(FramelessRules.outcome(state) == FramelessOutcome.Pause(cause), "$state")
            expect(!FramelessRules.mayReturn(state), "$state")
            expect(FramelessRules.mayHide(state) == state.isInPageField, "a push says more than a focus nobody types in")
            expect(FramelessRules.outcome(state.copy(usesAssistiveTech = true)) == FramelessOutcome.End(FramelessEnd.Accessibility))
        }
        // Find has its own bar: it stays, but nothing begins under it.
        expect(FramelessRules.outcome(reading.copy(isFindOpen = true)) == FramelessOutcome.Stay)
        expect(!FramelessRules.mayHide(reading.copy(isFindOpen = true)))
    }

    /** Another site, a load, and a link's new tab before it has an address. */
    @Test fun itStaysThroughEveryLoad() {
        for (address in listOf("https://site.example/b", "https://other.example/", null)) {
            expect(FramelessRules.outcome(reading.copy(condition = PageCondition.Loading, url = address)) == FramelessOutcome.Stay, "$address")
        }
    }

    /** By itself it goes on only where there is something to see. */
    @Test fun itComesBackToAPageThatShowsSomething() {
        expect(FramelessRules.mayReturn(reading))
        expect(FramelessRules.mayReturn(reading.copy(condition = PageCondition.Loading)))
        expect(FramelessRules.mayReturn(reading.copy(hasDrawn = false)), "loaded, and an empty page")
        expect(!FramelessRules.mayReturn(reading.copy(condition = PageCondition.Loading, hasDrawn = false)))
        expect(!FramelessRules.mayReturn(reading.copy(isInFront = false)))
    }

    @Test fun aQuestionNamesItsSiteByItsHost() {
        for (site in listOf("https://site.example", "http://127.0.0.1:8080")) expect(FramelessRules.namesItsSite(site), site)
        for (site in listOf("", "null", "://", "about:blank", "file:///")) expect(!FramelessRules.namesItsSite(site), site)
    }

    /** Over a page alone, a question that names no site is asked by that page only. */
    @Test fun whoMayAskWithoutAName() {
        val page = FramelessOrigin.of("https://site.example/a")
        val other = FramelessOrigin.of("https://other.example")
        val tab = newID()
        val shown = FramelessPage(tab, page)
        fun mayAsk(asker: TabID, origin: FramelessOrigin?, away: Boolean = true, underSheet: Boolean = false) =
            FramelessRules.mayAsk(from = FramelessPage(asker, origin), over = shown, barsAreAway = away, isUnderSheet = underSheet)
        expect(mayAsk(tab, page))
        expect(!mayAsk(newID(), page), "another tab's")
        expect(!mayAsk(tab, other), "from the page before this one")
        expect(!mayAsk(tab, page, underSheet = true), "no address to be seen")
        expect(mayAsk(newID(), other, away = false, underSheet = true), "with the bars here, as ever")
        expect(!FramelessRules.mayAsk(from = shown, over = null, barsAreAway = true, isUnderSheet = false))
    }

    /** The certificate warning names its host itself, but its answer is for the tab whose address is seen. */
    @Test fun whereACertificateIsWarnedOf() {
        val tab = newID()
        expect(FramelessRules.mayWarn(of = tab, over = tab, barsAreAway = true, isUnderSheet = false))
        expect(!FramelessRules.mayWarn(of = newID(), over = tab, barsAreAway = true, isUnderSheet = false), "a tab that is not on screen")
        expect(!FramelessRules.mayWarn(of = tab, over = tab, barsAreAway = true, isUnderSheet = true), "no address to be seen")
        expect(!FramelessRules.mayWarn(of = tab, over = null, barsAreAway = true, isUnderSheet = false))
        expect(FramelessRules.mayWarn(of = newID(), over = tab, barsAreAway = false, isUnderSheet = true), "with the bars here, as ever")
    }

    /** Only the input that closes the reader is no use of the bars. */
    @Test fun usingTheBarsInTheReaderCounts() {
        fun usedOnce(): FramelessControlUse {
            val use = FramelessControlUse()
            use.touched(at = 1)
            use.touched(at = 1)
            expect(use.happened)
            use.forgiveNewest()
            expect(!use.happened, "the tap that closed it, whoever reported it")
            use.touched(at = 2)
            return use
        }
        val use = usedOnce()
        use.touched(at = 3)
        use.forgiveNewest()
        expect(use.happened, "one before it")
        val byKey = usedOnce()
        byKey.keyPressed()
        byKey.forgiveNewest()
        expect(byKey.happened, "closed by a key: the touch before was for something else")
    }

    @Test fun originIsSchemeHostAndPort() {
        val cases = listOf(
            Triple("https://site.example/a", "https://site.example/b", true),
            Triple("https://www.site.example/", "https://site.example/", true),
            Triple("https://site.example/", "https://WWW.Site.example:443/", true),
            Triple("http://site.example/", "https://site.example/", true),
            Triple("https://site.example/", "http://site.example/", false),
            Triple("https://site.example/", "https://shop.site.example/", false),
            Triple("https://site.example/", "https://site.example.evil.example/", false),
            Triple("https://site.example/", "https://site.example:8443/", false),
            Triple("http://site.example:8080/", "https://site.example/", false),
            Triple("https://www.www.site.example/", "https://site.example/", false),
            // Ours: the upgrade goes one way, on odd ports too.
            Triple("https://site.example:80/", "http://site.example:443/", false),
            Triple("https://site.example/", "about:blank", false)
        )
        for ((from, to, stays) in cases) {
            expect(need(FramelessOrigin.of(from)).covers(to) == stays, "$from to $to")
        }
    }

    @Test fun itComesBackOnceThePageIsQuiet() {
        val quiet = FramelessQuiet()
        val looks = listOf(null, null, 10.0, null, 10.0, 12.0, 12.0).map { quiet.look(it) }
        expect(looks == listOf(false, false, false, false, false, false, true), "$looks")
    }

    @Test fun aPageThatTakesTheKeysOverAndOverKeepsTheBarsForAWhile() {
        val pauses = FramelessPauses()
        val start = 5.hours
        fun another(after: Int): Duration? = pauses.another(now = start + after.seconds)
        expect(another(after = 0) == null && another(after = 5) == null)
        expect(another(after = 10) == start + 30.seconds, "the third: until the first is long enough ago")
        expect(another(after = 11) == start + 35.seconds)
        expect(another(after = 41) == null)
    }

    @Test fun pushEntersPastTheLineOrByAFlick() {
        val whole = FramelessPush(from = 0.0, to = 2.0, length = 56.0)
        expect(whole.enters(travel = 24.0, speed = 0.0))
        expect(!whole.enters(travel = 23.0, speed = 599.0))
        expect(whole.enters(travel = 5.0, speed = 600.0))
        expect(!whole.enters(travel = 72.0, speed = -600.0), "a flick back cancels")
        expect(!whole.enters(travel = -5.0, speed = 600.0), "never past where it began")
    }

    /** The small pill goes on from where it stands, and back to there. */
    @Test fun pushMovesTheBarFromWhereItIs() {
        val pill = FramelessPush(from = 1.0, to = 2.0, length = 66.0, room = 40.0)
        expect(pill.place(0.0) == 1.0 && pill.place(33.0) == 1.5)
        expect(pill.place(-20.0) == 1.0, "turned back it stops where it began")
        expect(pill.place(200.0) == 2.0)
        expect(FramelessPush(from = 0.0, to = 1.0, length = 0.0).place(1.0) == 1.0, "a bar of no height")
    }

    /** Near the edge less is enough, and never as little as a slipping tap. */
    @ParameterizedTest
    @CsvSource("80, 24", "30, 21", "20, 14", "6, 12")
    fun pushNearTheEdgeIsShorter(room: Double, distance: Double) {
        expect(abs(FramelessPush(from = 1.0, to = 2.0, length = 66.0, room = room).distance - distance) < 0.001)
    }

    @Test fun pushBelongsToThePageItBeganOn() {
        val origin = need(FramelessOrigin.of(reading.url))
        expect(FramelessRules.pushGoesOn(reading, from = origin))
        expect(!FramelessRules.pushGoesOn(reading.copy(url = "https://other.example/"), from = origin))
        expect(!FramelessRules.pushGoesOn(reading.copy(isKeyboardUp = true), from = origin))
    }

    @Test fun hintShowsUntilItWasReadAndTheEdgeUsed() {
        var record = FramelessHintRecord()
        expect(record.mayShow)
        // A tap on the edge before the hint could be read, and every other way back, teach nothing.
        record = record.cameBack(FramelessEnd.Edge, wasRead = false)
        for (end in listOf(FramelessEnd.Escape, FramelessEnd.Accessibility)) record = record.cameBack(end, wasRead = true)
        expect(record.mayShow)
        record = record.cameBack(FramelessEnd.Edge, wasRead = true)
        expect(!record.mayShow)
        expect(!record.cameBack(FramelessEnd.Edge, wasRead = false).mayShow, "learned for good")
    }

    // MARK: Android's own (docs/plan/03, 2.9.2)

    /** The small pill has the room down to the system's own strip. With less than 12 dp of it no push begins there. */
    @ParameterizedTest
    @CsvSource("10, false, 12", "12, true, 12", "11.9, false, 12", "20, true, 14", "60, true, 24")
    fun thePushNeedsRoomAboveTheSystemsStrip(room: Double, begins: Boolean, distance: Double) {
        expect(FramelessPush.mayBegin(room) == begins, "$room")
        val push = FramelessPush(from = 1.0, to = 2.0, length = 66.0, room = room)
        expect(abs(push.distance - distance) < 0.001, "$room")
        expect(push.enters(travel = distance, speed = 0.0) && !push.enters(travel = distance - 0.01, speed = 0.0))
        expect(!push.enters(travel = distance * 2, speed = -600.0), "a flick back past the line gives it up")
    }

    @Test fun theWholeBarAlwaysHasTheRoom() {
        expect(FramelessPush.mayBegin(null))
    }

    /** At 600 dp/s and faster only the direction and the side of the start count; slower, only the line. */
    @ParameterizedTest
    @CsvSource(
        "600, 1, true", "600, 0, false", "600, -10, false", "900, 1, true", "900, 0, false", "900, -10, false",
        "599, 1, false", "599, 0, false", "599, -10, false"
    )
    fun aFlickCountsFromTheStart(speed: Double, travel: Double, enters: Boolean) {
        expect(FramelessPush(from = 0.0, to = 2.0, length = 56.0).enters(travel = travel, speed = speed) == enters)
    }

    /** A page that moves on under the finger. */
    @Test fun aPushGoesOnThroughAStepWithinTheSite() {
        val origin = need(FramelessOrigin.of("http://site.example/a"))
        val moving = reading.copy(condition = PageCondition.Loading)
        expect(FramelessRules.pushGoesOn(moving.copy(url = "https://www.site.example/b"), from = origin))
        expect(!FramelessRules.pushGoesOn(moving.copy(url = "https://site.example.evil.example/"), from = origin))
        expect(!FramelessRules.pushGoesOn(moving.copy(url = null), from = origin))
    }

    /** The hint counts as read after 2 s of an entry; its × ends it for that entry only. */
    @Test fun theHintHasToHaveBeenUpForItsReadingTime() {
        expect(!FramelessHintRecord.wasRead(shownFor = 1999.milliseconds))
        expect(FramelessHintRecord.wasRead(shownFor = 2.seconds))
        expect(!FramelessHintRecord.wasRead(shownFor = null), "it never showed in this entry")
    }

    /** A question that was on its way as the tab went to another site, and one with a sheet over the page. */
    @Test fun aQuestionOfThePageBeforeIsCancelled() {
        val tab = newID()
        val asker = FramelessPage(tab, FramelessOrigin.of("https://site.example/a"))
        fun over(url: String, underSheet: Boolean = false) = FramelessRules.mayAsk(
            from = asker, over = FramelessPage(tab, FramelessOrigin.of(url)), barsAreAway = true, isUnderSheet = underSheet
        )
        expect(over("https://site.example/b"))
        expect(!over("https://other.example/"))
        expect(!over("https://site.example/b", underSheet = true))
    }

    /** Which touches on the bars mean that they stay. */
    @Test fun aTouchCountsOnlyWhereThePageCouldBeAlone() {
        val counting = mapOf(
            null to true, FramelessPause.Field to true, FramelessPause.Question to true, FramelessPause.Reader to true,
            FramelessPause.Page to false, FramelessPause.Screen to false, FramelessPause.Panes to false
        )
        for (cause in listOf(null) + FramelessPause.entries) expect(FramelessControlUse.counts(cause) == counting[cause], "$cause")
    }

    /** An escape in the host is read, as the iPhone's `URL.host(percentEncoded: false)` does: it is the same site. */
    @Test fun aHostIsReadThroughItsEscapes() {
        val reading = FramelessState(url = "https://example.com/")
        for (asked in listOf("https://%65xample.com/", "https://%45XAMPLE.com/", "https://%77ww.example.com/", "https://www%2Eexample.com:443/a")) {
            expect(FramelessRules.pushGoesOn(reading, from = need(FramelessOrigin.of(asked))), asked)
        }
        expect(need(FramelessOrigin.of("https://b%C3%BCcher.de/")).covers("https://b%c3%bccher.de/a"))
        for (other in listOf("https://%66xample.com/", "https://example.com%2F/", "https://a%40example.com/")) {
            expect(!need(FramelessOrigin.of("https://example.com/")).covers(other), other)
        }
        for (broken in listOf("https://%zz.com/", "https://a%2.com/", "https://a%/")) {
            expect(!FramelessRules.namesItsSite(broken) && FramelessOrigin.of(broken) == null, broken)
        }
        // No text comes of it, so no origin; the iPhone still shows it as it is written.
        expect(FramelessOrigin.of("https://%FF.com/") == null && FramelessRules.namesItsSite("https://%FF.com/"))
    }

    /** An origin is read from the address as it is, however it is written. */
    @Test fun anOriginIsFoundInAnyAddress() {
        fun same(a: String, b: String) = need(FramelessOrigin.of(a)) == need(FramelessOrigin.of(b))
        expect(same("https://user:pass@site.example/a", "https://site.example"))
        expect(same("HTTPS://SITE.EXAMPLE?q=@other.example", "https://site.example"))
        expect(same("https://site.example#@other.example", "https://site.example"))
        expect(same("https://site.example\\@other.example/", "https://site.example"), "engines read a backslash as a slash")
        expect(same("http://[::1]:8080/a", "http://[::1]:8080"))
        expect(!same("http://[::1]:8080/a", "http://[::1]/"))
        expect(same("https://site.example:/", "https://site.example"))
        for (address in listOf("https://", "https:///a", "https://:443/", "https://site.example:99999/", "https://site.example:99999999999999999999/", "https://site.example:x/",
            "javascript:1", "site.example")) {
            expect(FramelessOrigin.of(address) == null, address)
        }
    }
}
