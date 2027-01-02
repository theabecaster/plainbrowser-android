package com.plainbrowser.core.browsercore

import kotlin.math.abs
import kotlin.math.max
import kotlin.time.DurationUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** When and how the splash's mark moves and what is felt with it, held against the pinned iPhone's numbers. */
class SplashMotionTests {
    private val file = contractFile("splash.json")
    private val rise = fields(file["rise"])
    private val fold = fields(file["fold"])

    private fun number(value: Any?) = value.toString().toDouble()
    private fun numbers(value: Any?) = (value as List<*>).map(::number)

    /** [most]: 1e-9 for what the iPhone works out in doubles, more for its floats. */
    private fun same(theirs: Any?, ours: Double, what: String, most: Double = 1e-9) =
        number(theirs).let { assertEquals(it, ours, most * max(abs(it), 1.0), what) }

    @Test fun theMarkComesUpAsOnTheIPhone() {
        same(rise["burst"], SplashRise.burst, "burst")
        same(rise["duration"], SplashRise.duration, "duration")
        val frames = rise.list("frames")
        assertEquals(161, frames.size)
        for (frame in frames) {
            val t = number(frame["at"])
            same(frame["strain"], SplashPress.strain(t), "strain at $t")
            same(frame["flinch"], SplashPress.flinch(t), "flinch at $t")
            same(frame["height"], SplashRise.height(t), "height at $t")
            same(frame["ring"], SplashRise.ring(t), "ring at $t")
            same(frame["dawn"], SplashRise.dawn(t), "dawn at $t")
            same(frame["relief"], SplashRise.relief(t), "relief at $t")
            same(frame["pull"], SplashRise.pull(t), "pull at $t")
            val shadow = SplashRise.shadow(t)
            for ((i, value) in listOf(shadow.x, shadow.y, shadow.softness, shadow.opacity).withIndex()) {
                same((frame["shadow"] as List<*>)[i], value, "shadow $i at $t")
            }
        }
        same(rise["scale"], SplashRise.scale(number(rise["top"])), "scale")
        same(rise["strained"], 0.4, "strained")
    }

    @Test fun theCornerTurnsAsOnTheIPhone() {
        val frames = fold.list("frames")
        assertEquals(41, frames.size)
        // Core Animation's curve is worked out to seven places.
        for (frame in frames) same(frame["progress"], SplashFold.progress(number(frame["at"])), "progress at ${frame["at"]}", 2e-7)
        assertEquals(0.0, SplashFold.progress(0.0), "nothing is lifted at its start")
        same(fold["land_time"], SplashFold.landTime, "land_time", 1e-6)
        same(fold["eye"], SplashFold.eye, "eye")
    }

    @Test fun thePaperBendsAsOnTheIPhone() {
        val sheets = fold.list("sheet")
        assertEquals(21, sheets.size)
        for (sheet in sheets) {
            val shape = SplashFold.shape(number(sheet["progress"]))
            val name = "${sheet["progress"]}:"
            same(sheet["start"], shape.start, "$name start", FLOATS)
            same(sheet["length"], shape.length, "$name length", FLOATS)
            same(sheet["angle"], shape.angle, "$name angle", FLOATS)
            if (sheet["upright"] == null) assertNull(shape.upright, name) else same(sheet["upright"], shape.upright!!, "$name upright", FLOATS)
            for (place in sheet["places"] as List<*>) {
                val (paper, along, height, turned) = numbers(place)
                val ours = shape.place(paper)
                // Seven digits of the paper's place are fewer of what is left of it past a fold this tight.
                for ((theirs, mine) in listOf(along to ours.along, height to ours.height, turned to ours.turned)) assertEquals(theirs, mine, 2e-4, "$name $paper")
            }
        }
    }

    @Test fun eachPieceBeginsWhenTheIPhonesDoes() {
        for (plan in file.list("plans")) for (start in plan.list("starts")) {
            val ours = SplashStarts.of(number(start["elapsed"]), plan.on("presses"), plan.on("folds"))
            for ((name, value) in listOf("rise" to ours.rise, "fold" to ours.fold, "dive" to ours.dive)) {
                if (start[name] == null) assertNull(value, "$name: $plan") else same(start[name], value!!, "$name: $plan")
            }
        }
    }

    @Test fun theHandFeelsWhatTheIPhonesDoes() {
        val felt = file.list("felt").filter { number(it["slow"]) == 1.0 }
        val cues = listOf(SplashCues.press, SplashCues.burst, SplashCues.fold, SplashCues.dive)
        assertEquals(felt.map { it["name"].toString().lowercase() }, cues.map { it.name.name.lowercase() })
        for ((theirs, ours) in felt.zip(cues)) {
            assertEquals(theirs.on("whole"), ours.isWhole, "${ours.name}")
            val taps = theirs["taps"] as List<*>
            assertEquals(taps.size, ours.taps.size, "${ours.name}")
            for ((tap, mine) in taps.zip(ours.taps)) {
                val parts = listOf(mine.time.toDouble(DurationUnit.SECONDS), mine.strength, mine.sharpness, mine.body.toDouble(DurationUnit.SECONDS))
                // A duration counts nanoseconds.
                for ((i, part) in parts.withIndex()) same((tap as List<*>)[i], part, "${ours.name} $i", 1e-6)
            }
        }
    }

    private companion object { const val FLOATS = 2e-5 }
}
