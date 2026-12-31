package com.plainbrowser.ui.designsystem.compose

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.Spacing

// The parts of sheets and menus (docs/plan/03, step P3-05), in debug builds alone: on the token screen, and in the pictures that a test on a phone takes.
// The words are the samples' own, of no language file.

private const val MENU_HEIGHT = 430f
private const val BUTTON = 48f

/** Two menus that stand open: choices with a check, and one with a second page and a row that deletes. */
fun menuSamples(place: Context): View = LinearLayout(place).apply {
    orientation = LinearLayout.VERTICAL
    clipChildren = false
    fun does(title: String, subtitle: String? = null, glyph: Glyph? = null, isOn: Boolean? = null, isDestructive: Boolean = false, isEnabled: Boolean = true) =
        MenuItem.Action(title, subtitle, glyph, isOn = isOn, isDestructive = isDestructive, isEnabled = isEnabled) {}
    val menus = listOf(
        Menu(listOf(
            MenuSection(listOf(does("Dark", "Always", Glyph.Reader, isOn = true), does("Light", glyph = Glyph.Translate, isOn = false), does("Off", glyph = Glyph.Close, isOn = false))),
            MenuSection(listOf(does("Use for All Sites", glyph = Glyph.CopyLink))),
        ), title = "This Site"),
        Menu(listOf(
            MenuSection(listOf(does("Copy Link"), MenuItem.More("Speed", listOf(MenuSection(listOf(does("1×")))), subtitle = "1×"), does("Zoom Out", isEnabled = false))),
            MenuSection(listOf(does("Close Tab", isDestructive = true))),
        )),
    )
    for (menu in menus) {
        val density = resources.displayMetrics.density
        val large = resources.configuration.fontScale > 1.5f
        val host = FrameLayout(place).apply { clipChildren = false }
        val button = View(place)
        host.addView(button, FrameLayout.LayoutParams((BUTTON * density).toInt(), 1, Gravity.CENTER_HORIZONTAL or Gravity.TOP))
        val view = PlainMenu(place)
        host.addView(view, FrameLayout.LayoutParams(-1, -1))
        addView(host, LinearLayout.LayoutParams(-1, (MENU_HEIGHT * density * if (large) 1.6f else 1f).toInt()))
        host.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { host.post { view.open(menu, button) } }
            override fun onViewDetachedFromWindow(v: View) = Unit
        })
    }
}

/** Headers, a card of every kind of row, a search field, an empty list and a question. */
fun sheetSamples(place: Context): View = PlainComposeHost(place, "samples") { SheetParts() }

@Composable private fun SheetParts() = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(Spacing.xl.dp)) {
    SheetHeader("Settings") { SheetHeaderButton("Done", isMain = true) {} }
    SheetHeader("A page with a long name", leading = { SheetBack("Back") {} }) { SheetHeaderButton("Done", isMain = true) {} }
    SheetHeader("Archived Tabs", leading = { SheetHeaderButton("Clear", isEnabled = false) {} }) { SheetHeaderButton("Done", isMain = true) {} }
    SheetSearchRow(rememberTextFieldState(), "Search", clear = "Clear")
    SheetSearchRow(rememberTextFieldState("weather"), "Search", clear = "Clear")
    Column {
        CardRow(CardPlace.First, lineFrom = glyphRowLine(), onClick = {}) { ValueLabel("Search Engine", "Example", glyph = Glyph.Search) }
        ChoiceRow(CardPlace.Middle, "Appearance", Glyph.Reader, listOf("Automatic", "Light", "Dark"), { it }, "Automatic") {}
        CardRow(CardPlace.Last, lineFrom = glyphRowLine(), onClick = {}) { ValueLabel("Notifications", null, glyph = Glyph.Notifications) }
    }
    Column {
        CardRow(CardPlace.First, onClick = {}) { TimedRowLabel("The history of paper and of what was written on it", "example.com/history/of/paper", "10:42") }
        CompositionLocalProvider(LocalListWidth provides 280f) {
            CardRow(CardPlace.Middle, onClick = {}) { TimedRowLabel("The history of paper and of what was written on it", "example.com/history/of/paper", "10:42") }
        }
        CardRow(CardPlace.Last, onClick = {}) { TimedRowLabel("No address", "", "Yesterday") }
    }
    PaperEmptyState("No downloads yet.", Glyph.Save, footer = "They stay on this phone.")
    ReadFailed("The history could not be read.", Glyph.Retry, "Try Again") {}
    QuietDestructiveButton("Delete Account") {}
    val question = remember { Question("Delete this chat?", "It goes from this phone, and from your other devices.", listOf(Question.Answer("Delete", isDestructive = true) {}), "Cancel") }
    // As in a sheet, whose height has an end: without one the words, which take what is left, would take nothing.
    Box(Modifier.heightIn(max = 460.dp)) { QuestionContent(question, remember { QuestionTurns(question) {} }) }
}
