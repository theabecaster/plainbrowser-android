package com.plainbrowser.spike.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BarsTest {
    private val room = BarRoom(height = 2800, topShown = 200, topGone = 80, bottomShown = 350, bottomGone = 50)

    /** Both bars at [gone] of 0..100, in per cent. */
    private fun bars(gone: Int, isResting: Boolean = false) =
        BarsNow(room.topShown - 120 * gone / 100, room.bottomShown - 300 * gone / 100, isResting)

    private fun heights(room: PageRoom, frames: List<BarsNow>) = frames.map { room.place(it).height }
    private fun changes(all: List<Int>) = all.zipWithNext().count { (a, b) -> a != b }
    private val goes = listOf(bars(0, true)) + (1..100 step 9).map { bars(it) } + bars(100, true)

    @Test fun `sized once, a view changes its size at the first frame that goes, and never again`() {
        val seen = heights(SizedOnce(room), goes)
        assertEquals(2800 - 200 - 350, seen[0])
        assertEquals(2800 - 80 - 50, seen[1])
        assertEquals(1, changes(seen))
    }

    @Test fun `on the way back it changes only when the bars rest`() {
        val seen = heights(SizedOnce(room), goes.reversed().mapIndexed { i, b -> b.copy(isResting = i == 0 || i == goes.lastIndex) })
        assertEquals(1, changes(seen))
        assertEquals(2800 - 200 - 350, seen.last())
        assertEquals(2800 - 80 - 50, seen[seen.lastIndex - 1])
    }

    @Test fun `in every frame the view covers what the bars leave free`() {
        val way = SizedOnce(room)
        for (now in goes) {
            val page = way.place(now)
            assertEquals(now.top, page.top)
            assertTrue(page.top + page.height >= room.height - now.bottom, "$now $page")
        }
    }

    private val pill = room.copy(bottomPill = 150)

    /** The bottom bar alone, from one place to another: a rest, nine frames, a rest. */
    private fun way(from: Int, to: Int) = listOf(BarsNow(80, from, true)) + (1..9).map { BarsNow(80, from + (to - from) * it / 10, false) } + BarsNow(80, to, true)

    @Test fun `each way between the three rests, how often the page is laid out, and that it always covers`() {
        // from, to: changes when it grows to the whole pane, and when it grows to the next rest
        val wanted = mapOf(
            (350 to 150) to (2 to 1), (350 to 50) to (1 to 2), (150 to 50) to (1 to 1),
            (50 to 150) to (1 to 1), (150 to 350) to (1 to 1), (50 to 350) to (1 to 1),
        )
        for ((ends, counts) in wanted) for ((growth, count) in listOf(Growth.Whole to counts.first, Growth.NextRest to counts.second)) {
            val page = SizedOnce(pill, growth)
            val places = way(ends.first, ends.second).map { it to page.place(it) }
            assertEquals(count, changes(places.map { it.second.height }), "$ends $growth")
            assertTrue(places.all { (now, at) -> at.top + at.height >= pill.height - now.bottom }, "$ends $growth")
            assertEquals(pill.height - ends.second, places.last().second.let { it.top + it.height }, "a footer rests on the bar: $ends $growth")
        }
    }

    @Test fun `to the next rest, a view goes to the pill in the first frame and stays there`() {
        val seen = heights(SizedOnce(pill, Growth.NextRest), way(350, 150))
        assertEquals(listOf(2800 - 80 - 150), seen.drop(1).distinct())
    }

    @Test fun `a bar that turns back in the middle costs a second change, and no third`() {
        val back = way(350, 200).dropLast(1) + way(200, 350).drop(1)
        for (growth in Growth.entries) assertEquals(2, changes(heights(SizedOnce(pill, growth), back)))
    }

    @Test fun `a bar between its ends goes both ways with the finger`() {
        val drag = BarDrag(slop = 20f, travel = 100f, start = 60f)
        assertEquals(listOf(0f, 59f, 60f, 60f, 61f, 100f), listOf(-90f, -21f, -20f, 20f, 21f, 90f).map(drag::gone))
    }

    @Test fun `a room that is none is refused`() {
        assertThrows(IllegalArgumentException::class.java) { room.copy(bottomPill = 351) }
        assertThrows(IllegalArgumentException::class.java) { room.copy(bottomPill = 49) }
        assertThrows(IllegalArgumentException::class.java) { room.copy(topGone = 201) }
        assertThrows(IllegalArgumentException::class.java) { room.copy(height = 550) }
    }

    @Test fun `a bar takes the finger's way after the slop, and no more than its own`() {
        val drag = BarDrag(slop = 20f, travel = 100f)
        assertEquals(listOf(0f, 0f, 0f, 1f, 100f, 100f), listOf(-50f, 0f, 20f, 21f, 120f, 500f).map(drag::gone))
    }

    @Test fun `a bar that is gone comes back with the finger going down`() {
        val drag = BarDrag(slop = 20f, travel = 100f, start = 100f)
        assertEquals(listOf(100f, 100f, 99f, 0f, 0f), listOf(50f, -20f, -21f, -120f, -500f).map(drag::gone))
    }

    @Test fun `while the bar goes with the finger, the finger rests in the view`() {
        val drag = BarDrag(slop = 20f, travel = 100f)
        val inView = (20..120).map { up -> -up + drag.gone(up.toFloat()) }
        assertEquals(setOf(-20f), inView.toSet())
    }

    @Test fun `a settle begins where the finger left it, at its speed, and ends still`() {
        val settle = Settle(from = 30f, to = 100f, speed = 400f, seconds = 0.35f)
        assertEquals(30f, settle.at(0f), 0.01f)
        assertEquals(400f, (settle.at(0.001f) - settle.at(0f)) / 0.001f, 8f)
        assertEquals(100f, settle.at(1f))
        assertTrue(settle.isOver(1f) && !settle.isOver(0.1f))
        val places = (0..60).map { settle.at(it / 120f) }
        assertEquals(places.sorted(), places)
    }

    @Test fun `a speed away from its end is not kept, and a hard one does not carry it past`() {
        assertTrue(Settle(30f, 100f, -900f, 0.35f).at(0.01f) >= 30f)
        assertTrue((0..100).all { Settle(30f, 100f, 9000f, 0.35f).at(it / 120f) <= 100f })
    }

    @Test fun `the finger goes its way evenly and leaves at its speed`() {
        val path = FingerPath(way = 240f, millis = 80)
        assertEquals(listOf(0f, 120f, 240f, 240f), listOf(-5L, 40L, 80L, 200L).map(path::up))
        assertEquals(3000f, path.speed)
        assertEquals(0f, FingerPath(240f, 800, rest = 100).speed)
        assertEquals(900, FingerPath(240f, 800, rest = 100).length)
    }

    // The rest, called within the last pixel (docs/research/engine-bars-2026-12-28.md, section 15).

    private val stiffness = 25f

    /** A spring without a bounce, by small steps and by no formula of ours: whether it leaves [by] in the next two seconds. */
    private fun leaves(by: Float, away: Float, speed: Float): Boolean {
        var x = away.toDouble()
        var v = speed.toDouble()
        repeat(200_000) {
            v += (-stiffness * stiffness * x - 2 * stiffness * v) * 1e-5
            x += v * 1e-5
            if (kotlin.math.abs(x) >= by) return true
        }
        return false
    }

    @Test fun `within a pixel and slow is near, and a spring that runs through its end is not`() {
        assertTrue(staysWithin(1f, 0.9f, 0f, stiffness))
        assertTrue(staysWithin(1f, 0.9f, -20f, stiffness))
        assertTrue(!staysWithin(1f, 1.1f, 0f, stiffness))
        assertTrue(!staysWithin(1f, 0.5f, -400f, stiffness), "it passes its end and turns pixels beyond it")
        assertTrue(!staysWithin(1f, 0f, 400f, stiffness), "at its end for a moment, and not at rest")
        assertTrue(!staysWithin(1f, 0.9f, 60f, stiffness), "it still moves away")
    }

    @Test fun `near is what a spring in small steps does`() {
        for (away in listOf(-0.95f, -0.5f, -0.1f, 0f, 0.3f, 0.8f, 0.99f)) for (speed in listOf(-900f, -200f, -90f, -40f, -5f, 0f, 5f, 30f, 75f, 300f)) {
            assertEquals(!leaves(1f, away, speed), staysWithin(1f, away, speed, stiffness), "$away $speed")
        }
    }

    /** The frames of a bar on its way from [from] to [to] of [travel], as the shell tells them. */
    private fun frames(from: Float, to: Float, speed: Float = 0f, seconds: Float = 0.25f, hertz: Int = 120, last: Float = 1f): List<BarsNow> {
        val settle = Settle(from, to, speed, seconds)
        fun at(gone: Float) = room.bottomShown - Math.round(gone)
        val all = mutableListOf<BarsNow>()
        for (i in 0..(last * hertz).toInt()) {
            val t = i / hertz.toFloat()
            val gone = settle.at(t)
            all += if (settle.isNear(t, 1f)) BarsNow(80, at(gone), true, 80, at(to)) else BarsNow(80, at(gone), false)
            if (settle.isOver(t)) break
        }
        return all
    }

    @Test fun `the rest is called before the bar's exact end, and the bar goes there as before`() {
        for ((from, to, seconds) in listOf(Triple(300f, 0f, 0.25f), Triple(0f, 300f, 0.35f))) {
            val settle = Settle(from, to, 0f, seconds)
            val near = (0..200).first { settle.isNear(it / 120f, 1f) }
            val over = (0..200).first { settle.isOver(it / 120f) }
            assertTrue(near < over, "$near $over")
            assertTrue(kotlin.math.abs(settle.at(near / 120f) - to) < 1f)
            assertTrue((near..200).all { settle.isNear(it / 120f, 1f) }, "a rest that was called stays called")
        }
    }

    @Test fun `one change of size for each motion, for the final place, at any rate of frames and with a thrown bar`() {
        for (hertz in listOf(24, 60, 90, 120)) for (speed in listOf(0f, 900f, 9000f)) {
            val way = SizedOnce(room)
            val shown = way.place(BarsNow(80, 350, true)).height
            val collapse = heights(way, frames(0f, 300f, speed, 0.35f, hertz))
            assertEquals(1, changes(listOf(shown) + collapse), "collapse $hertz $speed")
            assertEquals(2800 - 80 - 50, collapse.last())
            val expand = heights(way, frames(300f, 0f, -speed, 0.25f, hertz))
            assertEquals(1, changes(listOf(collapse.last()) + expand), "expand $hertz $speed")
            assertEquals(2800 - 80 - 350, expand.last())
        }
    }

    @Test fun `the page has the size of the final place while the bar is still a pixel short of it`() {
        val way = SizedOnce(room)
        way.place(BarsNow(80, 50, true))
        assertEquals(PagePlace(81, 2800 - 80 - 350), way.place(BarsNow(81, 349, true, 80, 350)))
    }

    @Test fun `a finger that catches the bar inside the last pixel, before the rest is called, leaves the page as it is`() {
        val way = SizedOnce(room)
        val whole = way.place(BarsNow(80, 50, true)).height
        assertEquals(listOf(whole, whole, whole), heights(way, listOf(BarsNow(80, 200, false), BarsNow(80, 349, false), BarsNow(80, 349, false))))
    }

    @Test fun `caught after the rest was called, the page keeps that size, and a finger that takes the bar away changes it once`() {
        val way = SizedOnce(room)
        way.place(BarsNow(80, 50, true))
        val rest = way.place(BarsNow(80, 349, true, 80, 350)).height
        assertEquals(2800 - 80 - 350, rest)
        // Held there and let go again: nothing.
        assertEquals(listOf(rest, rest, rest, rest), heights(way, listOf(BarsNow(80, 349, false), BarsNow(80, 349, false), BarsNow(80, 349, true, 80, 350), BarsNow(80, 350, true))))
        way.place(BarsNow(80, 349, true, 80, 350))
        assertEquals(1, changes(listOf(rest) + heights(way, listOf(BarsNow(80, 349, false), BarsNow(80, 340, false), BarsNow(80, 200, false), BarsNow(80, 50, true)))))
        // From the exact end no pixel is left open for a moment.
        way.place(BarsNow(80, 350, true))
        assertEquals(2800 - 80 - 50, way.place(BarsNow(80, 349, false)).height)
    }

    // An expand whose new size is told before the bar has arrived (section 16).

    @Test fun `told at the start of the way back, the page changes once, and a finger that catches the bar changes nothing until it takes it further away`() {
        val way = SizedOnce(room)
        val whole = way.place(BarsNow(80, 50, true)).height
        val short = 2800 - 80 - 350
        val told = listOf(50, 90, 200, 260).map { BarsNow(80, it, true, 80, 350) }
        assertEquals(listOf(short, short, short, short), heights(way, told))
        assertEquals(listOf(short, short), heights(way, listOf(BarsNow(80, 260, false), BarsNow(80, 300, false))))
        assertEquals(listOf(whole, whole), heights(way, listOf(BarsNow(80, 250, false), BarsNow(80, 300, false))))
    }

    @Test fun `the bar is within so many pixels some frames later, and not before`() {
        val settle = Settle(230f, 0f, 0f, 0.25f)
        val lead = 2 / 120f
        val first = (0..60).first { settle.isNear(it / 120f + lead, 3f) }
        assertTrue(settle.at((first + 2) / 120f) < 3f && settle.at((first + 1) / 120f) >= 3f)
        assertTrue(first < (0..60).first { settle.isNear(it / 120f, 1f) } - 5)
    }

    @Test fun `a bar that is gone comes back after a short way of a quick finger or a longer one of a slow finger`() {
        assertEquals(listOf(false, true, false, true), listOf(reveals(7.9f, 2f), reveals(8f, 0.3f), reveals(23.9f, 0.29f), reveals(24f, 0f)))
    }

    @Test fun `a bar that turns round two frames before its arrival uncovers nothing, and the page changes back once`() {
        val way = SizedOnce(room)
        val whole = way.place(BarsNow(80, 50, true)).height
        val short = way.place(BarsNow(80, 345, true, 80, 350)).height
        val back = listOf(BarsNow(80, 340, false), BarsNow(80, 250, false), BarsNow(80, 51, false), BarsNow(80, 50, true))
        val seen = back.map { it to way.place(it) }
        assertEquals(listOf(whole, whole, whole, whole), seen.map { it.second.height })
        assertTrue(short < whole && seen.all { (bars, page) -> page.top + page.height >= room.height - bars.bottom })
    }
}
