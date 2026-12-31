package com.plainbrowser.spike.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ToldLateTest {
    private val room = BarRoom(1000, topShown = 0, topGone = 0, bottomShown = 100, bottomGone = 0)
    private fun bars(bottom: Int, isResting: Boolean = false) = BarsNow(0, bottom, isResting)

    @Test fun `a page that changes its size does so so many frames late, and hears of the rest after it`() {
        val late = ToldLate(SizedOnce(room).also { it.place(bars(0, true)) }, 3)
        val way = listOf(bars(0), bars(40), bars(80), bars(100, true)).map { late.place(it).height }
        assertEquals(listOf(1000, 1000, 1000, 1000), way)
        assertEquals(listOf(1000, 1000, 900), List(3) { late.next()?.height })
        assertNull(late.next())
    }

    @Test fun `a page hears of the same bars, later`() {
        val heard = mutableListOf<Int>()
        val late = ToldLate(object : PageRoom {
            override fun place(bars: BarsNow) = PagePlace(bars.top, 1000 - bars.bottom).also { heard += bars.bottom }
        }, 2)
        late.forget()
        listOf(bars(100), bars(60), bars(20), bars(0, true)).forEach(late::place)
        do { val more = late.next() } while (more != null)
        assertEquals(listOf(100, 100, 60, 20, 0), heard)
    }

    @Test fun `after a rest nothing of the last motion comes back`() {
        val late = ToldLate(SizedOnce(room).also { it.place(bars(0, true)) }, 3)
        late.place(bars(100, true))
        late.forget()
        assertNull(late.next())
    }
}
