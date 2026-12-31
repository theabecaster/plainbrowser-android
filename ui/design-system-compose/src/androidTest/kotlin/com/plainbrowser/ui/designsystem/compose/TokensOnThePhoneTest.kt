package com.plainbrowser.ui.designsystem.compose

import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.Popup
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.R
import com.plainbrowser.ui.designsystem.TextStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What only Android itself can say of the tokens: themes in windows, sizes with larger text, the direction of a drawing. */
@RunWith(AndroidJUnit4::class)
class TokensOnThePhoneTest {
    @get:Rule val phone = PhoneByDay()

    // --- Private ---

    /** The ground that each place inside [content] got, by the place's name. */
    private val grounds = ConcurrentHashMap<String, Int>()

    @Composable private fun note(place: String) {
        grounds[place] = MaterialTheme.colorScheme.background.toArgb()
        AndroidView(factory = { context -> View(context).also { grounds["a view in $place"] = if (Look.of(context).isPrivate) COAL else PAPER } })
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable private fun everyPlace() {
        note("the screen")
        Dialog(onDismissRequest = {}) { PlainTheme { note("a dialog") } }
        Popup { PlainTheme { note("a popup") } }
        ModalBottomSheet(onDismissRequest = {}) { PlainTheme { note("a sheet") } }
    }

    private val places = listOf("the screen", "a dialog", "a popup", "a sheet").flatMap { listOf(it, "a view in $it") }.toSet()

    private fun ComponentActivity.show(context: Context, content: @Composable () -> Unit) =
        onMain { setContentView(FrameLayout(this).apply { addView(ComposeView(context).apply { setContent(content) }) }) }

    private fun privately(context: Context) = ContextThemeWrapper(context, R.style.ThemeOverlay_Plain_Private)

    @Test fun composeInAPrivateViewIsPrivate() = inWindow { activity ->
        activity.show(privately(activity)) { PlainTheme { everyPlace() } }
        eventually("grounds", places.associateWith { COAL }) { grounds.toMap() }
    }

    @Test fun everythingInAPrivateThemeIsPrivate() = inWindow { activity ->
        activity.show(activity) { PlainTheme(isPrivate = true) { everyPlace() } }
        eventually("grounds", places.associateWith { COAL }) { grounds.toMap() }
    }

    /** A private view in a page of ours that is not. */
    @Test fun aPrivateViewInARegularThemeIsPrivate() = inWindow { activity ->
        activity.show(activity) {
            PlainTheme {
                note("around")
                AndroidView(factory = { context -> ComposeView(privately(context)).apply { setContent { PlainTheme { note("inside") } } } })
            }
        }
        eventually("grounds", mapOf("around" to PAPER, "a view in around" to PAPER, "inside" to COAL, "a view in inside" to COAL)) { grounds.toMap() }
    }

    @Test fun onlyAThemeThatSaysSoLeavesPrivate() = inWindow { activity ->
        activity.show(privately(activity)) { PlainTheme { PlainTheme(isPrivate = false) { note("regular") }; PlainTheme { note("still private") } } }
        eventually("grounds", mapOf("regular" to PAPER, "a view in regular" to PAPER, "still private" to COAL, "a view in still private" to COAL)) { grounds.toMap() }
    }

    @Test fun aDialogOfAPrivateViewIsPrivate() = inWindow { activity ->
        assertTrue(onMain { Look.of(AlertDialog.Builder(privately(activity)).create().context).isPrivate })
    }

    // --- Glyphs ---

    /** The iPhone takes the size of the text first and the scale of the symbol then. With larger text Android makes large text grow less. */
    @Test fun aGlyphKeepsItsPlaceBesideLargerText() {
        val target = instrumentation.targetContext
        for (percent in listOf(100, 130, 200)) {
            val context = target.createConfigurationContext(Configuration(target.resources.configuration).apply { fontScale = percent / 100f })
            for ((name, size, style, share) in listOf(
                Case("row", GlyphSize.Row, TextStyle.Body, 1f), Case("header", GlyphSize.Header, TextStyle.Body, 1.61f / 1.264f),
                Case("status", GlyphSize.Status, TextStyle.Footnote, 1f / 1.264f), Case("empty", GlyphSize.Empty, TextStyle.Title1, 1f),
            )) {
                val text = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.sp, context.resources.displayMetrics)
                assertEquals("$name at $percent percent", text * 24 / 17 * share, size.pixels(context).toFloat(), 0.51f)
            }
            assertEquals("a plate at $percent percent", GlyphSize.plate(36f).pixels(target), GlyphSize.plate(36f).pixels(context))
        }
    }

    private data class Case(val name: String, val size: GlyphSize, val style: TextStyle, val share: Float)

    @Test fun whatHasADirectionTurnsRound() {
        for (glyph in listOf(Glyph.Back, Glyph.Disclosure)) {
            val (left, right) = listOf("en", "ar").map { drawn(glyph, it) }
            for (y in 0 until SIDE) for (x in 0 until SIDE) {
                assertEquals("$glyph at $x, $y", (left.getPixel(x, y) ushr 24).toFloat(), (right.getPixel(SIDE - 1 - x, y) ushr 24).toFloat(), 40f)
            }
            assertTrue("$glyph is the same both ways", (0 until SIDE).any { y -> (0 until SIDE).any { x -> (left.getPixel(x, y) ushr 24) - (right.getPixel(x, y) ushr 24) > 200 } })
        }
    }

    private fun drawn(glyph: Glyph, language: String): Bitmap {
        val target = instrumentation.targetContext
        val context = target.createConfigurationContext(Configuration(target.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })
        return Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888).also {
            glyph.load(context, GlyphSize.Header).run { setBounds(0, 0, SIDE, SIDE); draw(Canvas(it)) }
        }
    }

    private companion object {
        const val PAPER = 0xFFFFF6E6.toInt()
        const val COAL = 0xFF121212.toInt()
        const val SIDE = 96
    }
}
