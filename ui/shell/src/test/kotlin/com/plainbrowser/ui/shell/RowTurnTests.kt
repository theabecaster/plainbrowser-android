package com.plainbrowser.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RowTurnTests {
    private class Row(val at: RowPlace)

    private fun rows(vararg names: String) = names.mapIndexed { place, name -> Row(RowPlace(name, place)) }
    private fun turn(next: List<String>, shown: List<Row>, leaving: List<Row> = emptyList()) = RowTurn.of(next, shown, leaving, at = Row::at)

    @Test fun whatStaysAtItsPlaceKeepsItsRow() {
        val shown = rows("a", "b", "c")
        val turn = turn(listOf("a", "x", "c"), shown)
        assertEquals(listOf(shown[0], null, shown[2]), turn.rows)
        assertEquals(listOf(shown[1]), turn.leaves)
        assertTrue(turn.fadesIn)
        assertFalse(turn.goesToTop)
    }

    @Test fun whatChangesPlaceGoesThereAndComesHere() {
        val shown = rows("a", "b")
        val turn = turn(listOf("b", "a"), shown)
        assertEquals(listOf(null, null), turn.rows)
        assertEquals(shown, turn.leaves)
        assertTrue("another first one", turn.goesToTop)
    }

    @Test fun aRowOnItsWayOutComesBackAtItsPlaceAlone() {
        val gone = Row(RowPlace("b", 1))
        val shown = rows("a")
        assertSame(gone, turn(listOf("a", "b"), shown, listOf(gone)).rows[1])
        assertEquals("at another place", listOf(null, null), turn(listOf("b", "a"), shown, listOf(gone)).rows)
    }

    @Test fun whenWhatStandsOverThemGoesNoRowStays() {
        val shown = rows("a", "b")
        val turn = RowTurn.of(listOf("a", "b"), shown, emptyList(), isMoved = true, at = Row::at)
        assertEquals(listOf(null, null), turn.rows)
        assertEquals(shown, turn.leaves)
    }

    @Test fun underARowThatWasClosedTheOthersKeepTheirs() {
        val shown = rows("a", "b", "c")
        val turn = RowTurn.of(listOf("b", "c"), shown, emptyList(), closesGap = true, at = Row::at)
        assertEquals(listOf(shown[1], shown[2]), turn.rows)
        assertEquals(listOf(shown[0]), turn.leaves)
    }

    @Test fun theFirstRowsStandAtOnceAndTheLastOnesLeave() {
        val first = turn(listOf("a"), emptyList())
        assertFalse(first.fadesIn)
        assertTrue(turn(listOf("a"), emptyList(), rows("b")).fadesIn)
        val shown = rows("a", "b")
        assertEquals(shown, turn(emptyList(), shown).leaves)
    }
}
