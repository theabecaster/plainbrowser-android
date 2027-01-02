package com.plainbrowser.ui.shell

import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against the iPhone's start page, read from its pictures at these shares of the window's height. */
class StartLightTests {
    private val shares = listOf(0.35f, 0.45f, 0.55f, 0.65f, 0.75f, 0.85f, 0.95f)

    private fun on(paper: List<Int>, color: Int, height: Float): List<Int> {
        val (red, green, blue, alpha) = StartLight.strength((height - 0.35f) / 0.65f, color)
        return listOf(red, green, blue).zip(paper) { light, ground -> (light * 255 * alpha + ground * (1 - alpha)).roundToInt() }
    }

    private fun compare(name: String, paper: List<Int>, color: Int, seen: List<List<Int>>) {
        for ((share, iPhones) in shares.zip(seen)) {
            val ours = on(paper, color, share)
            assertTrue("$name at $share: $ours, the iPhone's $iPhones", ours.zip(iPhones).all { (one, other) -> abs(one - other) <= 2 })
        }
    }

    @Test fun byDay() = compare(
        "day", listOf(255, 246, 230), 0x2933DBC7,
        listOf(listOf(254, 245, 229), listOf(248, 241, 225), listOf(243, 237, 222), listOf(238, 235, 220), listOf(233, 236, 220), listOf(228, 237, 221), listOf(224, 240, 223)),
    )

    @Test fun atNight() = compare(
        "night", listOf(10, 33, 51), 0x473A2FCF,
        listOf(listOf(10, 33, 51), listOf(10, 32, 50), listOf(11, 31, 52), listOf(12, 31, 57), listOf(14, 32, 64), listOf(17, 34, 74), listOf(21, 35, 87)),
    )
}
