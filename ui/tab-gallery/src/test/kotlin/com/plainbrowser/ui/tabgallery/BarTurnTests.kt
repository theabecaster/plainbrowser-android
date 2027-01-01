package com.plainbrowser.ui.tabgallery

import com.plainbrowser.ui.tabgallery.BarPart.Done
import com.plainbrowser.ui.tabgallery.BarPart.More
import com.plainbrowser.ui.tabgallery.BarPart.NewTab
import com.plainbrowser.ui.designsystem.Metrics
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/** The order in which the controls of the gallery's bar come and go. */
class BarTurnTests {
    private val told = mutableListOf<String>()
    private val due = mutableListOf<() -> Unit>()
    private var isFree = true
    private val turn: BarTurn = BarTurn(object : BarTurn.Row {
        override fun leaves() { told += "leaves" }
        override fun arrives() { told += "arrives" }
        override fun lands() { told += "lands" }
    }) { time, act ->
        assertEquals(100.milliseconds, time)
        due += act
        { val _ = due.remove(act) }
    }

    private fun to(vararg parts: BarPart) = turn.to(parts.toSet()) { isFree }
    private fun later() { for (act in due.toList()) act() }

    @Test fun whatLeavesGoesBeforeWhatComes() {
        to(NewTab, Done)
        assertEquals(listOf("leaves"), told)
        assertEquals(setOf(NewTab, Done), turn.shown)
        later()
        assertEquals(listOf("leaves", "arrives"), told)
    }

    @Test fun theSameRowDoesNothing() {
        to(More, NewTab, Done)
        assertEquals(emptyList<String>(), told)
    }

    @Test fun underAFingerItIsThereAtOnce() {
        isFree = false
        to(NewTab, Done)
        later()
        assertEquals(listOf("lands"), told)
    }

    @Test fun aFingerThatComesBetweenEndsTheMotion() {
        to(NewTab, Done)
        isFree = false
        later()
        assertEquals(listOf("leaves", "lands"), told)
    }

    /** Only the last row comes. */
    @Test fun anotherRowMeanwhileTakesThePlaceOfTheFirst() {
        to(NewTab, Done)
        to(More, NewTab)
        assertEquals(listOf("leaves", "leaves"), told)
        later()
        assertEquals(listOf("leaves", "leaves", "arrives"), told)
    }

    @Test fun oneThatLandsCallsOffTheRowBefore() {
        to(NewTab, Done)
        isFree = false
        to(More, NewTab, Done)
        later()
        assertEquals(listOf("leaves", "lands"), told)
    }

    @Test fun itsEndLeavesNothingHalfDone() {
        to(NewTab, Done)
        turn.end()
        later()
        assertEquals(listOf("leaves", "lands"), told)
    }

    /** Each button keeps its place: the glass gives way at the side of the one that is gone. */
    @Test fun theGlassIsAsWideAsWhatItHolds() {
        val (start, end) = GalleryBar.trailingEnds(newTab = true, done = true)
        assertEquals(0.0, end, 0.0)
        assertEquals(start - Metrics.controlSize to 0.0, GalleryBar.trailingEnds(newTab = false, done = true))
        assertEquals(start to Metrics.controlSize.toDouble(), GalleryBar.trailingEnds(newTab = true, done = false))
    }
}
