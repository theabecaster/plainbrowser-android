package com.plainbrowser.ui.designsystem.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.plainbrowser.ui.designsystem.Edge
import com.plainbrowser.ui.designsystem.Look
import kotlin.math.ceil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlainThemeTests {
    private val looks = listOf(Look.Day, Look.Night, Look.Coal).flatMap { listOf(it, Look(it.isDark, it.isPrivate, isHighContrast = true)) }

    /** Written out from the pinned palette. */
    @Test fun `Material's main roles are Plain's`() {
        fun roles(look: Look) = plainColorScheme(look).run { listOf(background, surface, onSurface, primary, onPrimary, surfaceContainer) }
        assertEquals(listOf(0xFFFFF6E6, 0xFFFFF6E6, 0xFF0A2133, 0xFF2366F0, 0xFFFFFFFF, 0xFFFFF9EE).map(::Color), roles(Look.Day))
        assertEquals(listOf(0xFF0A2133, 0xFF0A2133, 0xFFFFF6E6, 0xFF8DB6FF, 0xFF0A2133, 0xFF11293D).map(::Color), roles(Look.Night))
        assertEquals(listOf(0xFF121212, 0xFF121212, 0xFFF4F4F4, 0xFFECECEC, 0xFF0C0C0C, 0xFF2C2C2C).map(::Color), roles(Look.Coal))
    }

    /** A role that nobody gave a colour would show Material's violet. */
    @Test fun `no colour of Material's own is left`() {
        for (look in looks) {
            val ours = colors(plainColorScheme(look))
            val theirs = colors(if (look.isDark) androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme())
            assertTrue(ours.size > 35)
            // White and black say nothing about whose they are.
            val left = ours.filter { (name, color) -> theirs[name] == color && color != Color.White && color != Color.Black }
            assertEquals("$look", emptyMap<String, Color>(), left)
        }
    }

    /** Compose draws a border as wide as its width in pixels, rounded up; the Views' line is `Edge.pixels` wide. */
    @Test fun `a card's line is as many pixels in Compose as in Views`() {
        for (density in listOf(1f, 1.5f, 2f, 2.625f, 2.8125f, 3f, 3.5f, 4f)) assertEquals("$density", Edge.pixels(density), ceil(Density(density).run { hairline.toPx() }).toInt())
    }

    /** By the getters, whose names carry a suffix because `Color` is a value class. */
    private fun colors(scheme: Any): Map<String, Color> = scheme.javaClass.methods
        .filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType == Long::class.javaPrimitiveType && "-0d7_KjU" in it.name }
        .associate { it.name.removePrefix("get").substringBefore("-") to Color((it.invoke(scheme) as Long).toULong()) }

    @Test fun `everything in Material's private scheme is neutral, but for what went wrong`() {
        val scheme = plainColorScheme(Look.Coal)
        for ((name, color) in colors(scheme)) if (color != scheme.error) assertTrue("$name $color", color.red == color.green && color.green == color.blue)
    }

    @Test fun `body text is 17`() = assertEquals(17.sp, plainTypography.bodyLarge.fontSize)
}
