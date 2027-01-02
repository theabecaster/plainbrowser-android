package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.StartMaking.Door
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

/** Which start screens are made in front of the person (Swift: `StartMakingTests`). */
class StartMakingTests {
    private fun decide(door: Door, canPlay: Boolean = true, searchCoversIt: Boolean = false, pours: Boolean = false, sinceLast: Duration? = null) =
        StartMaking.decide(door, canPlay, searchCoversIt, pours, sinceLast)

    @Test fun aNewTabIsMadeAndThenSearchComes() {
        assertEquals(StartMaking.MadeThenSearch, decide(Door.NewTab))
        assertEquals(StartMaking.Made, decide(Door.LastTabClosed))
    }

    @Test fun whatIsAlreadyThereOrCameByItselfIsPlain() {
        for (door in listOf(Door.Swipe, Door.TakesFallback, Door.Other)) assertEquals(StartMaking.Plain, decide(door), "$door")
    }

    @Test fun whereItCannotPlayNothingWaits() {
        for (door in Door.entries) assertEquals(StartMaking.Plain, decide(door, canPlay = false), "$door")
    }

    @Test fun underACardThatCoversItSearchComesAtOnce() {
        assertEquals(StartMaking.Plain, decide(Door.NewTab, searchCoversIt = true))
        assertEquals(StartMaking.Made, decide(Door.LastTabClosed, searchCoversIt = true))
    }

    @Test fun theOtherModesInkPlaysAlone() {
        for (door in Door.entries) assertEquals(StartMaking.Plain, decide(door, pours = true), "$door")
    }

    @Test fun tabsMadeInARowOpenStraightToSearch() {
        val rest = FixedChoices.startMakingRest
        for (door in listOf(Door.NewTab, Door.LastTabClosed)) {
            assertEquals(StartMaking.Plain, decide(door, sinceLast = rest - 100.milliseconds), "$door")
            assertNotEquals(StartMaking.Plain, decide(door, sinceLast = rest), "$door")
        }
    }
}
