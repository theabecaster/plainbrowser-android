package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.PullConsent.Act
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A pull whose page says yes, no, late or never. */
class PullConsentTests {
    private fun pull(known: Boolean? = null) = PullConsent().apply { val _ = began(known) }

    @Test fun theArrowWaitsForTheAnswer() {
        val pull = pull()
        expect(!pull.isGiven)
        assertEquals(Act.None, pull.answered(true))
        expect(pull.isGiven)
        assertEquals(Act.Reload, pull.lifted(isArmed = true))
        expect(pull(known = true).isGiven)
    }

    @Test fun aPageThatSaysNoLoadsNothing() {
        for (known in listOf(null, false)) {
            val pull = pull(known)
            if (known == null) assertEquals(Act.Leave, pull.answered(false))
            expect(!pull.isGiven)
            assertEquals(Act.None, pull.waited(), "its time is over, and it has said no")
            assertEquals(Act.None, pull.answered(false), "that is known")
            assertEquals(Act.Leave, pull.lifted(isArmed = true))
        }
    }

    @Test fun aLateNoStillEndsThePullUnderTheFinger() {
        val pull = pull()
        assertEquals(Act.None, pull.waited())
        expect(pull.isGiven)
        assertEquals(Act.Leave, pull.answered(false))
        assertEquals(Act.Leave, pull.lifted(isArmed = true))
    }

    /** Lifted before the answer: whichever comes first, the answer or the end of the time, and the other one does nothing more. */
    @Test fun itNeverLoadsTwice() {
        for (first in listOf<PullConsent.() -> Act>({ answered(true) }, { waited() })) {
            val pull = pull()
            assertEquals(Act.None, pull.lifted(isArmed = true))
            assertEquals(Act.Reload, pull.first())
            assertEquals(listOf(Act.None, Act.None, Act.None), listOf(pull.answered(true), pull.waited(), pull.answered(false)))
        }
        val refused = pull()
        refused.lifted(isArmed = true)
        assertEquals(Act.Leave, refused.answered(false))
        assertEquals(Act.None, refused.waited())
    }

    @Test fun notArmedOrEndedItOwesNothing() {
        val short = pull()
        assertEquals(Act.Leave, short.lifted(isArmed = false))
        assertEquals(Act.None, short.answered(true))
        val gone = pull()
        gone.lifted(isArmed = true)
        gone.ended()
        assertEquals(Act.None, gone.waited())
        assertEquals(Act.None, gone.lifted(isArmed = true))
    }

    /** Its load stays due while the next finger catches the page, and that finger has had it then. */
    @Test fun aSecondFingerLeavesTheFirstItsLoad() {
        for (isArmed in listOf(true, false)) {
            val pull = pull()
            pull.lifted(isArmed = true)
            expect(!pull.began(known = null), "the page is not asked again, and its time goes on")
            assertEquals(Act.None, pull.lifted(isArmed = isArmed))
            assertEquals(Act.Reload, pull.waited())
        }
        val pull = pull()
        pull.lifted(isArmed = true)
        pull.began(known = null)
        assertEquals(Act.Reload, pull.answered(true))
        expect(!pull.isGiven)
        assertEquals(Act.None, pull.lifted(isArmed = true))
    }

    /**
     * Every order of up to seven of these: a finger comes, leaves armed or not, the page says yes or no, its time is over, another page. Beside it what has happened on
     * this page is read from its beginning each time. An answer or an end of the time comes only for a page that was asked, and the time of a page that left never ends.
     */
    @Test fun inEveryOrderAPageIsLoadedOnceAndOnlyForAPullOfItsOwn() {
        /** What the last act has to bring, from all acts on this page. */
        fun right(acts: String): Act {
            var word: Boolean? = null
            var isDown = false
            var isDue = false
            var act = Act.None
            for (one in acts) {
                act = Act.None
                val before = word
                when (one) {
                    'd' -> isDown = true
                    'a', 's' -> if (isDown) {
                        isDown = false
                        act = if (word == false || one == 's' && !isDue) Act.Leave else if (one == 's') Act.None else if (word == true) Act.Reload else Act.None.also { isDue = true }
                    }
                    'y' -> word = true
                    'n' -> word = false
                    't' -> if (word == null) word = true
                }
                if (word != before) {
                    if (word == true && isDue) act = Act.Reload
                    if (word == false && (isDue || isDown)) act = Act.Leave
                    isDue = false
                }
                if (act == Act.Reload) isDown = false
            }
            return act
        }
        var loads = 0
        fun walk(order: String) {
            val pull = PullConsent()
            var page = ""
            var isAsked = false
            var hasAnswered = false
            var isTimed = false
            for (one in order) {
                if ((one == 'y' || one == 'n') && (!isAsked || hasAnswered) || one == 't' && !isTimed) return
                if (one == 'p') {
                    pull.ended()
                    page = ""
                    isAsked = false
                    hasAnswered = false
                    isTimed = false
                    continue
                }
                page += one
                val act = when (one) {
                    'd' -> {
                        // The engine says at each pull what it knows by then.
                        val known = if (hasAnswered) page.last { it == 'y' || it == 'n' } == 'y' else null
                        assertEquals(!isAsked, pull.began(known), "$order: a page is asked once")
                        if (!isAsked) isTimed = true
                        isAsked = true
                        Act.None
                    }
                    'a' -> pull.lifted(isArmed = true)
                    's' -> pull.lifted(isArmed = false)
                    't' -> { isTimed = false; pull.waited() }
                    else -> { hasAnswered = true; pull.answered(one == 'y') }
                }
                assertEquals(right(page), act, order)
                if (act == Act.Reload) loads++
            }
            if (order.length < 7) for (one in "dasyntp") walk(order + one)
        }
        walk("")
        expect(loads > 1000, "$loads")
    }
}
