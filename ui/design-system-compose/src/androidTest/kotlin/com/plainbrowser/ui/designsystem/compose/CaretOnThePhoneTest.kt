package com.plainbrowser.ui.designsystem.compose

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.TextStyle
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The caret of a field in Compose, by the pixels of its colour. */
@RunWith(AndroidJUnit4::class)
class CaretOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()

    /** @property ends how much of the colour each pixel of its first and its last line has, 0 to 1 */
    private data class Seen(val left: Int, val width: Int, val height: Int, val ends: List<List<Float>>)

    private class Field(val activity: ComponentActivity, val view: View, val state: TextFieldState) {
        val density get() = activity.resources.displayMetrics.density

        /** The field on the screen. */
        val place = Rect()

        /** The whole window's, cut around the field's own place: wherever it stands, the caret is in it. */
        private fun picture(): Bitmap {
            val whole = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            whole.eraseColor(Color.WHITE)
            view.draw(Canvas(whole))
            val at = IntArray(2).also(view::getLocationOnScreen)
            val room = (ROOM * density).toInt()
            val cut = Rect(0, place.top - at[1] - room, whole.width, place.bottom - at[1] + room)
            check(cut.intersect(0, 0, whole.width, whole.height)) { "no field at $place" }
            return Bitmap.createBitmap(whole, cut.left, cut.top, cut.width(), cut.height())
        }

        /** The caret, or null while there is none. */
        fun caret(name: String? = null): Seen? {
            val picture = picture()
            val accent = Palette.accentOnPaper[Look.of(view.context)]
            val wide = picture.width
            val pixels = IntArray(wide * picture.height).also { picture.getPixels(it, 0, wide, 0, 0, wide, picture.height) }
            fun isCaret(color: Int) = abs(Color.red(color) - Color.red(accent)) + abs(Color.green(color) - Color.green(accent)) + abs(Color.blue(color) - Color.blue(accent)) < 24
            val places = pixels.indices.filter { isCaret(pixels[it]) }
            if (places.isEmpty()) return null
            val across = places.minOf { it % wide }..places.maxOf { it % wide }
            var top = places.first() / wide
            var foot = places.last() / wide
            val ground = Color.red(pixels[foot * wide + across.first - 4])
            fun share(x: Int, y: Int) = (Color.red(pixels[y * wide + x]) - ground).toFloat() / (Color.red(accent) - ground)
            val middle = (across.first + across.last) / 2
            while (share(middle, top - 1) > 0.4f) top--
            while (share(middle, foot + 1) > 0.4f) foot++
            if (name != null) File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }.resolve("caret-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return Seen(across.first, across.count(), foot - top + 1, listOf(top, foot).map { y -> across.map { share(it, y) } })
        }

        fun focus() {
            val reader = instrumentation.uiAutomation
            fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? = node?.let { if (it.isEditable) it else (0 until it.childCount).firstNotNullOfOrNull { at -> find(it.getChild(at)) } }
            val end = System.nanoTime() + 10_000_000_000
            while (true) {
                val node = find(reader.rootInActiveWindow)
                if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return node.getBoundsInScreen(place)
                check(System.nanoTime() < end) { "no field" }
                frames(2)
            }
        }

        /** It blinks. */
        fun lit(name: String): Seen {
            var seen: Seen? = null
            eventually("a caret is drawn, $name", true) { seen = caret(name.replace(' ', '-')); seen != null }
            return seen!!
        }
    }

    private fun inField(words: String = "", fontScale: Float = 1f, isMirrored: Boolean = false, test: (Field) -> Unit) = inWindow { activity ->
        val state = TextFieldState(words)
        val view = onMain {
            ComposeView(activity).also {
                it.setContent {
                    PlainTheme {
                        CompositionLocalProvider(
                            LocalDensity provides Density(activity.resources.displayMetrics.density, fontScale),
                            LocalLayoutDirection provides if (isMirrored) LayoutDirection.Rtl else LayoutDirection.Ltr,
                        ) { Box(Modifier.padding(top = TOP.dp)) { SheetSearchRow(state, "Search", clear = "Clear") } }
                    }
                }
                activity.setContentView(it)
            }
        }
        test(Field(activity, view, state).also { it.focus() })
    }

    @Test fun itIsTheAddressFields() {
        for ((scale, mirrored) in listOf(1f to false, 1.3f to false, 2f to false, 1f to true)) inField(fontScale = scale, isMirrored = mirrored) { field ->
            val name = "$scale $mirrored"
            val seen = field.lit(name)
            assertEquals("$name, width", 2 * field.density, seen.width.toFloat(), 1f)
            val text = Density(field.density, scale).run { TextStyle.Body.sp.sp.toPx() }
            assertEquals("$name, height", 1.29f * text, seen.height.toFloat(), 1.5f)
            for (end in seen.ends) assertTrue("$name, a round end: $end", end.first() < end[end.size / 2] / 2 + 0.2f && end.last() < end[end.size / 2] / 2 + 0.2f)
        }
    }

    /** By night the accent of paper is another colour than the bar's. */
    @Test fun byNightItHasTheAccentOfPaper() {
        assumeTrue("a person's phone keeps its look", PhoneSettings.isEmulator)
        setNight("yes")
        eventually("night", true) { instrumentation.targetContext.resources.configuration.isNightModeActive }
        inField { field ->
            val look = onMain { Look.of(field.view.context) }
            assertNotEquals(Palette.accent[look], Palette.accentOnPaper[look])
            field.lit("night")
        }
    }

    /** Half a second there, half a second away. */
    @Test fun itBlinks() = inField { field ->
        repeat(2) {
            field.lit("turn $it")
            eventually("and away", null) { field.caret() }
        }
    }

    @Test fun itStandsStillWhileSomebodyTypes() = inField { field ->
        field.lit("before")
        repeat(12) { at ->
            onMain { field.state.edit { append('a') } }
            frames(6)
            assertTrue("letter $at", onMain { field.caret() } != null)
        }
    }

    @Test fun withoutTheFocusThereIsNone() = inField { field ->
        field.lit("with the focus")
        onMain { field.activity.currentFocus?.clearFocus() }
        frames(3)
        // Longer than it is away when it blinks.
        repeat(45) { frames(2); assertNull("look $it", onMain { field.caret() }) }
    }

    /** More words than the field is wide: it scrolls, and the caret stands in the field at either end of them. */
    @Test fun inALongTextItStandsInTheField() {
        for ((mirrored, words) in listOf(false to "a paper about herons ".repeat(8), true to "\u0648\u0631\u0642\u0629 ".repeat(30))) inField(words, isMirrored = mirrored) { field ->
            val places = listOf(0, words.length, words.length - 5).map { at ->
                onMain { field.state.edit { selection = TextRange(at) } }
                frames(4)
                field.lit("$mirrored at $at").left
            }
            val place = field.place
            assertTrue("$mirrored: $places in $place", places.all { it in place.left..<place.right })
            // The first letter's place is where reading begins, the last one's at the other end.
            assertTrue("$mirrored: far apart, $places", (if (mirrored) places[0] - places[1] else places[1] - places[0]) > place.width() / 2)
            // At both ends the field's own edge would hold a caret that scrolls wrongly.
            assertTrue("$mirrored: a few letters in from the end, $places", (if (mirrored) places[2] - places[1] else places[1] - places[2]) > 10 * field.density)
        }
    }

    private companion object {
        /** In dp: below the bars of the screen, and above and below the field for a caret that is higher than its line. */
        const val TOP = 200
        const val ROOM = 16
    }
}
