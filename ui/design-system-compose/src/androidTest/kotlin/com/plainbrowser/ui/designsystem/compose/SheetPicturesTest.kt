package com.plainbrowser.ui.designsystem.compose

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pictures of the sheet itself for a person to look at, in the app's folder `parts`: a question in it, and a list at its middle stop. */
@RunWith(AndroidJUnit4::class)
class SheetPicturesTest {
    @get:Rule val byDay = PhoneByDay()

    @Test fun day() = pictures("day", Look.Day)
    @Test fun night() = pictures("night", Look.Night)
    @Test fun coal() = pictures("private", Look.Coal)
    @Test fun dayContrast() = pictures("day-contrast", Look(isDark = false, isHighContrast = true))
    @Test fun nightContrast() = pictures("night-contrast", Look(isDark = true, isHighContrast = true))
    @Test fun coalContrast() = pictures("private-contrast", Look(isDark = true, isPrivate = true, isHighContrast = true))
    @Test fun dayLarge() = pictures("day-large", Look.Day, isLarge = true)
    @Test fun dayMirrored() = pictures("day-mirrored", Look.Day, isMirrored = true)

    private fun pictures(name: String, look: Look, isLarge: Boolean = false, isMirrored: Boolean = false) {
        setNight(if (look.isDark) "yes" else "no")
        setContrast(if (look.isHighContrast) "1.0" else "0.0")
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }
        for ((what, stops) in listOf("question" to listOf(SheetStop.Fitted), "list" to listOf(SheetStop.Medium, SheetStop.Large))) inWindow { activity ->
            eventually("the look", look) { Look.of(activity.withPrivateLook(look.isPrivate)) }
            val sheet = onMain {
                activity.window.setDecorFitsSystemWindows(false)
                val place = (if (!isLarge) activity else ContextThemeWrapper(
                    activity.createConfigurationContext(Configuration(activity.resources.configuration).apply { fontScale = 2f }), android.R.style.Theme_DeviceDefault_NoActionBar,
                )).withPrivateLook(look.isPrivate)
                val frame = FrameLayout(activity).apply { layoutDirection = if (isMirrored) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
                frame.addView(View(activity).apply { setBackgroundColor(if (look.isDark) 0xFF303030.toInt() else 0xFFFFFFFF.toInt()) })
                val sheet = PlainSheet(place, if (what == "question") question(place) else list(place), stops, "Sheet")
                frame.addView(sheet)
                activity.setContentView(frame)
                sheet
            }
            eventually("there", true) { activity.hasWindowFocus() && sheet.rootView.height > 0 }
            onMain { sheet.open() }
            var last = Float.NaN
            var same = 0
            eventually("it rests", true) { sheet.getChildAt(1).run { same = if (translationY == last && height > 0 && sheet.alpha == 1f) same + 1 else 0; last = translationY }; same > 12 }
            val picture = activity.picture()
            File(folder, "sheet-$what-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            // At rest nothing is seen through: the words have the token's own colour.
            val pixels = IntArray(picture.width * picture.height).also { picture.getPixels(it, 0, picture.width, 0, 0, picture.width, picture.height) }
            assertTrue("$what in $name: the whole ink", pixels.count { it == Palette.ink[look] } > 100)
        }
    }

    private fun question(place: Context) = ComposeSheetContent(place, "sheet") { foot ->
        val question = remember { Question("Delete this chat?", "It goes from this phone, and from your other devices.", listOf(Question.Answer("Delete", isDestructive = true) {}), "Cancel") }
        QuestionContent(question, remember { QuestionTurns(question) {} }, Modifier.padding(bottom = foot))
    }

    private fun list(place: Context) = ComposeSheetContent(place, "sheet") { foot ->
        Column {
            SheetHeader("Settings") { SheetHeaderButton("Done", isMain = true) {} }
            LazyColumn(contentPadding = PaddingValues(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot)) {
                items(20) { at -> CardRow(CardPlace.of(at, 20), lineFrom = glyphRowLine(), onClick = {}) { ValueLabel("Search Engine", "Example", glyph = Glyph.Search) } }
            }
        }
    }
}
