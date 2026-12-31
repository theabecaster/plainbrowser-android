package com.plainbrowser.engine.web

import com.plainbrowser.engine.web.Tiers.Page
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TiersTests {
    private fun id(number: Int) = UUID(0, number.toLong())
    private fun page(number: Int, isShown: Boolean = false, isBusy: Boolean = false, isHeard: Boolean = false, hasWindow: Boolean = true, isNeighbour: Boolean = false, lastShown: Int = number) =
        Page(id(number), isShown, number.toLong(), lastShown.toLong(), isBusy, isHeard, hasWindow, isNeighbour)

    private fun gone(most: Int, vararg pages: Page) = Tiers.discarded(pages.toList(), most).map { it.leastSignificantBits.toInt() }.sorted()
    private fun kept(most: Int, vararg pages: Page) = Tiers.stands(pages.toList(), most).filterValues { it == Stand.Kept }.keys.map { it.leastSignificantBits.toInt() }.sorted()

    @Test fun thoseUsedLongestAgoGoFirst() {
        assertEquals(listOf(1, 2), gone(3, page(3), page(1), page(5), page(2), page(4)))
        assertEquals(emptyList<Int>(), gone(5, page(3), page(1), page(5), page(2), page(4)))
    }

    @Test fun shownOnesCountAndNeverGo() {
        assertEquals(listOf(3, 4), gone(2, page(1, isShown = true), page(2, isShown = true), page(3), page(4)))
        assertEquals(emptyList<Int>(), gone(1, page(1, isShown = true), page(2, isShown = true)))
    }

    @Test fun busyOnesNeverGoAndCount() {
        assertEquals(listOf(2, 3), gone(2, page(1, isBusy = true), page(2), page(3), page(4), page(5, isShown = true)))
        // As on the iPhone, one that is counted after the limit was reached takes nobody else's place.
        assertEquals(listOf(2), gone(2, page(1, isBusy = true), page(2), page(3), page(4, isShown = true)))
    }

    @Test fun theOneShownLastAndTheNeighboursStayDrawn() {
        val pages = arrayOf(page(1, isNeighbour = true), page(2, isNeighbour = true), page(3), page(4), page(5), page(6, isShown = true))
        assertEquals(listOf(1, 2, 5), kept(3, *pages))
        assertEquals(listOf(2, 5), kept(2, *pages))
        assertEquals(emptyList<Int>(), kept(0, *pages))
    }

    @Test fun oneThatNobodyHasSeenIsNotTheLast() {
        assertEquals(listOf(1), kept(3, page(1), page(2, lastShown = 0)))
        assertEquals(emptyList<Int>(), kept(3, page(2, lastShown = 0)))
        assertEquals(listOf(2), kept(3, page(2, lastShown = 0, isNeighbour = true)))
    }

    @Test fun oneThatIsHeardStaysAwakeAndTakesNoPlace() {
        val stands = Tiers.stands(listOf(page(1), page(2, isHeard = true), page(3, isHeard = true, hasWindow = false), page(4, hasWindow = false)), 1)
        assertEquals(listOf(Stand.Kept, Stand.Heard, Stand.Apart, Stand.Apart), (1..4).map { stands[id(it)] })
    }
}
