package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** How the sticker leaves by itself: it dries, its glue fails, it falls. The rules of the iPhone's own tests, and its numbers. */
class NoticePaperTests {
    private fun paper(seed: Long, width: Float = 386f, height: Float = 65f, mirrored: Boolean = false, room: Float = 775f) =
        need(NoticePaper.solve(width, height, room, mirrored, seed) { true })

    private fun NoticePaper.at(seconds: Double, laid: Float = 0f) = FloatArray(NoticePaper.COUNT * 3).also { points(seconds, laid, it) }
    private val points = 0 until NoticePaper.COUNT
    private fun FloatArray.x(k: Int) = this[k * 3]
    private fun FloatArray.y(k: Int) = this[k * 3 + 1]
    private fun FloatArray.z(k: Int) = this[k * 3 + 2]
    private fun apart(a: FloatArray, b: FloatArray, k: Int): Float {
        val x = a.x(k) - b.x(k)
        val y = a.y(k) - b.y(k)
        val z = a.z(k) - b.z(k)
        return sqrt(x * x + y * y + z * z)
    }

    // MARK: The iPhone's numbers

    private fun theirs(case: Map<String, Any?>): NoticePaper {
        val sheet = numbers(case.getValue("sheet"))
        return paper(need(case.number("seed")).toLong(), sheet[0], sheet[1], case.on("mirrored"), need(case.text("room")).toFloat())
    }

    private fun numbers(line: Any?) = line.toString().split(' ').map { it.toFloat() }

    /**
     * A pixel of the sharpest iPhone is a third of a point. Measured: 0.19 points at most for a point of a pose, 0.18 for the middle and between the frames.
     * More than that is a drift to look into.
     */
    private val pixel = 1f / 3

    /** Each point, by its distance in space. */
    private fun near(theirs: List<Float>, ours: List<Float>, name: String) {
        assertEquals(theirs.size, ours.size, name)
        for (k in theirs.indices step 3) {
            val away = sqrt((0..2).map { theirs[k + it] - ours[k + it] }.map { it * it }.sum())
            expect(away <= pixel, "$name: $away away")
        }
    }

    /** Another library of sines and powers gives other last digits, and a fall makes more of them. What holds, how long and where it goes must be the same. */
    @Test fun itLeavesAsOnTheIPhone() {
        val file = contractFile("notice-paper.json")
        assertEquals(file.text("dries")?.toDouble(), NoticePaper.DRIES)
        assertEquals(file.text("room_ahead")?.toDouble(), NoticePaper.ROOM_AHEAD)
        val cases = file.list("cases") + file.list("whole")
        assertEquals(84, cases.size)
        for (case in cases) {
            val paper = theirs(case)
            val name = (case - "frames" - "poses" - "asked" - "digest").toString()
            for (line in case.texts("frames")) {
                val (f, glue) = line.split(' ').map { it.toFloat().toInt() }
                assertEquals(glue, paper.glues[f], "$name $f")
                val theirs = numbers(line)
                assertEquals(theirs[2], paper.heights[f], pixel, "$name $f")
                near(theirs.drop(3), paper.middle.slice(f * 3 until f * 3 + 3), "$name $f")
            }
            assertEquals(case.text("free")?.toDouble(), paper.free, name)
            assertEquals(case.text("end")?.toDouble(), paper.end, name)
        }
    }

    /** All points in some poses, and some points between the frames. */
    @Test fun sampledPosesAreTheIPhones() {
        for (case in contractFile("notice-paper.json").list("whole")) {
            val paper = theirs(case)
            assertEquals(paper.frames, case.texts("frames").size)
            assertEquals(8, case.list("poses").size)
            for (pose in case.list("poses")) {
                val from = need(pose.number("frame")) * NoticePaper.COUNT * 3
                val at = pose.texts("points").flatMap(::numbers)
                near(at, paper.points.slice(from until from + NoticePaper.COUNT * 3), "frame ${pose["frame"]}")
            }
            assertEquals(21, case.list("asked").size)
            for (asked in case.list("asked")) {
                val seconds = need(asked.text("at")).toDouble()
                val now = paper.at(seconds, need(asked.text("laid")).toFloat())
                val name = "${asked["at"]} ${asked["laid"]}"
                assertEquals(need(asked.text("height")).toFloat(), paper.height(seconds), pixel, name)
                assertEquals(asked.number("glue"), paper.glue(seconds), name)
                for (line in asked.texts("points")) {
                    val k = line.substringBefore(' ').toInt()
                    near(numbers(line).drop(1), listOf(now.x(k), now.y(k), now.z(k)), name)
                }
            }
        }
    }

    // MARK: The iPhone's own tests

    @Test fun aSeedIsOneLeavingAndNoTwoTheSame() {
        assertArrayEquals(paper(1).points, paper(1).points)
        expect(!paper(1).points.contentEquals(paper(2).points))
    }

    /** While it dries its rim lifts and the words, inside it, lie flat. */
    @Test fun theWordsLieFlatWhileItDries() {
        for (seed in 1L..12) {
            val paper = paper(seed)
            val early = paper.at(0.05)
            expect(points.all { early.z(it) < 3 }, "$seed")
            val dry = paper.at(NoticePaper.DRIES)
            expect(points.any { dry.z(it) > 3 }, "$seed")
            val inside = points.filter { abs(paper.flat.x(it)) < 120 && abs(paper.flat.y(it)) < 12 }
            expect(inside.isNotEmpty() && inside.all { dry.z(it) < 2 && apart(dry, paper.flat, it) < 2 }, "$seed")
        }
    }

    /** The glue goes faster and faster to the last corner, that one holds alone for a moment, and the fall is as long as such a sheet's may be. */
    @Test fun thePeelRunsAwayAndTheLastCornerHolds() {
        val fails = (NoticePaper.DRIES * 120).toInt()
        for (seed in 1L..20) {
            val paper = paper(seed)
            val last = paper.glues.indexOfFirst { it <= 1 }
            fun lost(from: Int, to: Int) = paper.glues[max(from, fails)] - paper.glues[to]
            val steps = listOf(lost(last - 24, last - 16), lost(last - 16, last - 8), lost(last - 8, last))
            expect(steps[0] < steps[1] && steps[1] < steps[2], "$seed: $steps")
            expect(paper.free - NoticePaper.DRIES in 0.5..0.8, "$seed")
            expect(paper.free - (last + 1) / 120.0 > 0.15, "$seed")
            expect(paper.end - paper.free in 0.6..0.85, "$seed")
        }
    }

    /** Any size a notice has, either way round: it lets go, and it is off the screen in the end. */
    @Test fun everySizeGetsOffTheScreen() {
        for ((width, height) in listOf(300f to 65f, 420f to 85f, 386f to 200f, 386f to 330f)) for (mirrored in listOf(false, true)) for (seed in 1L..4) {
            val paper = paper(seed, width, height, mirrored)
            val end = paper.at(paper.end)
            val name = "$width $height $mirrored $seed"
            expect(paper.free > NoticePaper.DRIES && paper.end < 3.6, name)
            expect(points.all { end.y(it) > 740 && end.x(it).isFinite() && end.z(it) >= 0 }, name)
            // Never far enough aside to be cut by its drawn area.
            expect(paper.points.indices.step(3).all { abs(paper.points[it]) < width / 2 + 400 }, name)
        }
    }

    @Test fun pressedOnAgainItIsFlat() {
        val paper = paper(3)
        val laid = paper.at(1.2, laid = 1f)
        expect(points.all { apart(laid, paper.flat, it) < 0.001 })
    }

    // MARK: Android's own

    @Test fun itStopsWhenNobodyWantsIt() {
        val frames = paper(1).frames
        for (most in listOf(0, 1, frames / 2, frames - 1)) {
            var asked = 0
            expect(NoticePaper.solve(386f, 65f, 775f, false, 1) { asked++ < most } == null, "$most")
            assertEquals(most + 1, asked, "it worked on after the answer")
        }
        var asked = 0
        expect(NoticePaper.solve(386f, 65f, 775f, false, 1) { asked++ < frames } != null)
        assertEquals(frames, asked)
    }

    @Test fun aSheetWithoutASizeHasNoLeaving() {
        for (bad in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            expect(NoticePaper.solve(bad, 65f, 775f, false, 1) { true } == null, "$bad wide")
            expect(NoticePaper.solve(386f, bad, 775f, false, 1) { true } == null, "$bad high")
        }
    }

    /** A wide sheet, and a high one, swing too softly to tear it off. */
    @Test fun theLastCornerTires() {
        for ((sheet, seed) in listOf((700f to 65f) to 25L, (700f to 65f) to 55L, (386f to 330f) to 26L)) {
            val paper = paper(seed, sheet.first, sheet.second)
            val last = paper.glues.indexOfFirst { it <= 1 }
            assertEquals(0.45, paper.free - (last + 1) / 120.0, 1.0 / 120, "$sheet $seed")
        }
    }

    /** The fall is the same on each screen, and is over in the first frame in which all of the sheet is below it. */
    @Test fun theRoomDecidesTheEnd() {
        for (seed in 1L..4) {
            val tall = paper(seed, room = 1300f)
            for (room in listOf(60f, 250f, 500f, 775f)) {
                val paper = paper(seed, room = room)
                val below = (0 until tall.frames).first { f -> points.all { tall.points[(f * NoticePaper.COUNT + it) * 3 + 1] > room } }
                assertEquals(below + 1, paper.frames, "$seed $room")
                assertArrayEquals(tall.points.copyOf(paper.points.size), paper.points)
            }
        }
    }

    @Test fun aSizeThatIsTooMuchHasNoLeaving() {
        for ((width, height) in listOf(Float.MAX_VALUE to 65f, 386f to Float.MAX_VALUE, 1e30f to 65f)) {
            expect(NoticePaper.solve(width, height, 775f, false, 1) { true } == null, "$width $height")
        }
    }

    @Test fun beforeAndAfterItStandsStill() {
        val paper = paper(7, mirrored = true)
        assertEquals(paper.glues.first() to paper.heights.first(), paper.glue(-2e7) to paper.height(-2e7))
        assertEquals(paper.glues.last() to paper.heights.last(), paper.glue(2e7) to paper.height(2e7))
    }

    @Test fun piIsSwifts() = assertEquals(0x40490FDA, PaperMath.PI.toRawBits())

    @Test fun itEndsOnAnyScreen() {
        assertEquals(1, paper(1, room = -100f).frames)
        assertEquals(NoticePaper.MOST_FRAMES, assertDoesNotThrow<NoticePaper> { paper(1, room = 1e9f) }.frames)
    }
}
