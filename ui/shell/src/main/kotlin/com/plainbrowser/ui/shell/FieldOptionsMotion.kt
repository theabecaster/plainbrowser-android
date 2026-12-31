package com.plainbrowser.ui.shell

import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Spring
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.DurationUnit

/** What the search field offers at its trailing end. */
enum class FieldOption { Copy, Clear, Mic }

/**
 * Where each option stands and how much of it shows while they change (`show` in FieldOptions.swift): what leaves fades, what stays slides to its place, what is new
 * arrives. Every part starts from what is on the screen, so a change in the middle of another turns it around.
 */
class FieldOptionsMotion {
    private class Part(var ink: Double = 0.0, var place: Double = 0.0) {
        var fromInk = 0.0
        var toInk = 0.0
        var inkAt = 0.0
        var fromPlace = 0.0
        var toPlace = 0.0
        var placeAt = 0.0
    }

    private val parts = FieldOption.entries.associateWith { Part() }
    private fun part(option: FieldOption) = parts.getValue(option)

    /** What shows once all is at rest, from the trailing end inward. */
    var shown = emptyList<FieldOption>()
        private set

    fun ink(option: FieldOption) = part(option).ink

    /** In targets, from the trailing end. */
    fun place(option: FieldOption) = part(option).place

    /** Without a motion. */
    fun show(next: List<FieldOption>) {
        shown = next
        for ((option, part) in parts) {
            val at = next.indexOf(option)
            part.toInk = if (at < 0) 0.0 else 1.0
            if (at >= 0) part.toPlace = at.toDouble()
            part.ink = part.toInk
            part.place = part.toPlace
        }
    }

    /** @param after what leaves waits this long, for a button that turns off first. @return how long it all takes, in seconds. */
    fun change(next: List<FieldOption>, after: Double = 0.0): Double {
        val before = shown
        shown = next
        val slides = next.any { it in before && part(it).toPlace != next.indexOf(it).toDouble() }
        val leaves = before.any { it !in next }
        val slideAt = after + if (leaves) FADE else 0.0
        val arriveAt = slideAt + if (slides) FADE else 0.0
        var whole = 0.0
        for ((option, part) in parts) {
            val at = next.indexOf(option)
            part.fromInk = part.ink
            part.toInk = if (at < 0) 0.0 else 1.0
            part.inkAt = if (at < 0) after else arriveAt
            // Out of sight it is put where it arrives; still on its way out, it comes back from there.
            if (at >= 0 && option !in before && part.ink < 0.05) part.place = at.toDouble()
            part.fromPlace = part.place
            if (at >= 0) part.toPlace = at.toDouble()
            part.placeAt = if (option in before) slideAt else arriveAt
            if (part.fromInk != part.toInk) whole = max(whole, part.inkAt + if (at < 0) FADE else ARRIVAL)
            if (part.fromPlace != part.toPlace) whole = max(whole, part.placeAt + slide.settling(part.toPlace - part.fromPlace, 0.0) / 1e9)
        }
        return whole
    }

    /** [seconds] since [change]. */
    fun at(seconds: Double) {
        for ((option, part) in parts) {
            val since = seconds - part.inkAt
            val share = if (option in shown) arrival.at((since / ARRIVAL).coerceIn(0.0, 1.0)) else (since / FADE).coerceIn(0.0, 1.0)
            part.ink = part.fromInk + (part.toInk - part.fromInk) * share
            val way = part.toPlace - part.fromPlace
            val slid = seconds - part.placeAt
            part.place = when {
                way == 0.0 || slid <= 0 -> part.fromPlace
                slid * 1e9 >= slide.settling(way, 0.0) -> part.toPlace
                else -> part.fromPlace + slide.value(way, 0.0, slid)
            }
        }
    }

    /** The option that is seen [places] targets from the trailing end: only that takes a touch, and all else is the text's. */
    fun touched(places: Double) = shown.firstOrNull { part(it).ink > 0.4 && abs(places - part(it).place - 0.5) <= 0.5 }

    companion object {
        /** The most options that show at once. */
        const val MOST = 2
        private const val EDGE_ROOM = 4.0
        private const val DISC = 40.0
        private val FADE = Motion.stepFadeOut.toDouble(DurationUnit.SECONDS)
        private val ARRIVAL = Motion.suggestionFade.toDouble(DurationUnit.SECONDS)
        private val slide = Spring(Motion.quick.duration)
        private val arrival = Curve.EaseOut

        /** The disc's side in dp: by the person's size of text, never nearer to the field's edge than [EDGE_ROOM], and with a gap to the disc in the next target. */
        fun side(fontScale: Double, fieldHeight: Double) = min(min(max((DISC * fontScale).roundToInt().toDouble(), 34.0), DISC), max(fieldHeight - 2 * EDGE_ROOM, 28.0))

        /** The glyph's text size in a disc of [side]. */
        fun glyph(side: Double) = side * 0.41
    }
}
