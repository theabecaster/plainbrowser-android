package com.plainbrowser.ui.designsystem.compose

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetStop
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Plain's own arrows and Reload away from the bar they were drawn for: a sheet's Back, a row's and a menu's arrow, Try Again. Pictures in the app's folder `parts`,
 * to lay beside the iPhone's. They touch no setting of the phone: the look is a context's own.
 */
@RunWith(AndroidJUnit4::class)
class GlyphPicturesTest {
    @Test fun aPushedPageByDay() = sheet("day", isDark = false)
    @Test fun aPushedPageByNight() = sheet("night", isDark = true)
    @Test fun aMenuByDay() = menu("day", isDark = false)
    @Test fun aMenuByNight() = menu("night", isDark = true)

    private fun sheet(name: String, isDark: Boolean) = inWindow { activity ->
        val sheet = onMain {
            val place = activity.looking(isDark)
            val content = ComposeSheetContent(place, "sheet") { foot ->
                Column {
                    SheetHeader("Search Engine", leading = { SheetBack("Back") {} }) { SheetHeaderButton("Done", isMain = true) {} }
                    LazyColumn(contentPadding = PaddingValues(SheetList.side.dp, SheetList.top.dp, SheetList.side.dp, SheetList.side.dp + foot)) {
                        items(4) { at -> CardRow(CardPlace.of(at, 4), lineFrom = glyphRowLine(), onClick = {}) { ValueLabel("Search Engine", "Example", glyph = Glyph.Search) } }
                    }
                }
            }
            val sheet = PlainSheet(place, content, listOf(SheetStop.Large), "Sheet")
            activity.setContentView(FrameLayout(activity).apply { addView(sheet) })
            sheet
        }
        eventually("there", true) { activity.hasWindowFocus() && sheet.rootView.height > 0 }
        onMain { sheet.open() }
        frames(90)
        activity.picture().keep("pushed-$name")
    }

    private fun menu(name: String, isDark: Boolean) = inWindow { activity ->
        val place = activity.looking(isDark)
        fun does(title: String, glyph: Glyph) = MenuItem.Action(title, glyph = glyph) {}
        val inner = listOf(MenuSection(listOf(does("Reload", Glyph.Retry), does("Copy Link", Glyph.CopyLink))))
        val (menu, button) = onMain {
            val button = View(activity)
            val menu = PlainMenu(place)
            activity.setContentView(FrameLayout(activity).apply {
                setBackgroundColor(if (isDark) 0xFF303030.toInt() else 0xFFFFFFFF.toInt())
                addView(button, FrameLayout.LayoutParams(100, 100, Gravity.CENTER))
                addView(menu)
            })
            menu to button
        }
        eventually("there", true) { activity.hasWindowFocus() && button.width > 0 }
        onMain { menu.open(Menu(listOf(MenuSection(listOf(does("Reload", Glyph.Retry), MenuItem.More("Open With", inner, glyph = Glyph.Open), does("Share", Glyph.Share))))), button, "Menu") }
        frames(60)
        activity.picture().keep("menu-$name")
    }

    private fun Context.looking(isDark: Boolean): Context {
        val own = Configuration(resources.configuration).apply {
            uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or (if (isDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
        return ContextThemeWrapper(createConfigurationContext(own), android.R.style.Theme_DeviceDefault_NoActionBar)
    }

    private fun Bitmap.keep(name: String) {
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
