package com.plainbrowser.ui.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a list may hand on to its sheet: never more than the finger went. */
class FingerTravelTests {
    private val finger = FingerTravel()

    @Test fun aListThatCountsTheSheetsOwnWayTwiceMovesItNoFurtherThanTheFinger() {
        finger.down(673f)
        var sheet = 0f
        // What a list on a Pixel asked for: 45 more at each event, and as much again while the finger stood.
        for (at in 1..20) { finger.moved(673f + 45 * at); sheet += finger.spend(45f * at) }
        repeat(13) { finger.moved(1573f); sheet += finger.spend(900f) }
        assertEquals(900f, sheet, 0.01f)
    }

    @Test fun whatTheListTookForItselfIsGone() {
        finger.down(0f)
        finger.moved(100f)
        assertEquals(70f, finger.spend(70f), 0f)
        assertEquals(30f, finger.spend(100f), 0f)
        assertEquals(0f, finger.spend(100f), 0f)
    }

    /** Compose hands on a move an event later. */
    @Test fun whatIsNotTakenAtOnceStays() {
        finger.down(0f)
        finger.moved(-40f)
        finger.moved(-60f)
        assertEquals(-60f, finger.spend(-60f), 0f)
    }

    @Test fun aFingerThatTurnsRoundBeginsAgain() {
        finger.down(0f)
        finger.moved(100f)
        finger.moved(90f)
        assertEquals("nothing the way it no longer goes", 0f, finger.spend(100f), 0f)
        assertEquals(-10f, finger.spend(-100f), 0f)
    }

    /** The numbers of a Pixel: a list counts whole pixels from its own top, which moves with the sheet, so it asked for a little more than the finger went, twice. */
    @Test fun goingUpTheListWaitsUntilTheSheetIsThere() {
        finger.down(1000f)
        var room = 366f
        var list = 0
        var y = 1000f
        for ((by, asked) in listOf(7.4746f to 8, 14.3916f to 15)) {
            y -= by
            finger.moved(y)
            val rise = finger.rise(asked, room)
            room -= rise.way
            list += asked - rise.taken
        }
        assertEquals("the list has not moved", 0, list)
        assertEquals("the sheet went with the finger", 344.1338f, room, 0.01f)
    }

    @Test fun whatTheSheetHasNoRoomForIsTheLists() {
        finger.down(1000f)
        finger.moved(960f)
        val rise = finger.rise(40, 12.3f)
        assertEquals(12.3f, rise.way, 0f)
        assertEquals(12, rise.taken)
        assertEquals("the rest of the finger's way", -27.7f, finger.spend(-40f), 0.01f)
    }

    @Test fun afterTheLiftNothingMovesIt() {
        finger.down(0f)
        finger.moved(100f)
        finger.lifted()
        assertEquals(0f, finger.spend(50f), 0f)
    }

    /** Two fingers, and the first lifts: the other stands elsewhere, and nothing jumps. */
    @Test fun anotherFingerBeginsWhereItStands() {
        finger.down(0f)
        finger.moved(20f)
        finger.goesOnAt(500f)
        finger.moved(510f)
        assertEquals(30f, finger.spend(999f), 0f)
    }
}
