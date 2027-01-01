package com.plainbrowser.ui.designsystem.compose

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.Glyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The header, the rows and the question as TalkBack finds them in a window of the phone: what is there, where it stands, and in which order. */
@RunWith(AndroidJUnit4::class)
class SheetPartsOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()

    private class Seen(val words: String, val node: AccessibilityNodeInfo) {
        val place = Rect().also(node::getBoundsInScreen)
    }

    /** One reader for the whole class: asked for with other flags, Android connects it anew, and it sees no window for a while. */
    private val reader get() = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)

    /** All that has words, in the order of the tree. */
    private fun seen(): List<Seen> {
        val root = reader.rootInActiveWindow ?: return emptyList()
        val all = mutableListOf<Seen>()
        fun walk(node: AccessibilityNodeInfo) {
            val words = node.text ?: node.contentDescription
            if (!words.isNullOrEmpty()) all += Seen(words.toString(), node)
            for (at in 0 until node.childCount) node.getChild(at)?.let(::walk)
        }
        walk(root)
        return all
    }

    private fun find(words: String): Seen {
        val end = System.nanoTime() + 10_000_000_000
        while (true) {
            seen().firstOrNull { it.words == words }?.let { return it }
            check(System.nanoTime() < end) { "$words is not there: ${seen().map { it.words }}" }
            frames(2)
        }
    }

    private fun Seen.press() {
        val pressed = generateSequence(node) { it.parent }.first { it.isClickable }
        assertTrue(pressed.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        frames(3)
    }

    private fun shows(fontScale: Float = 1f, isMirrored: Boolean = false, content: @Composable () -> Unit, test: (ComponentActivity) -> Unit) = inWindow { activity ->
        onMain {
            activity.setContentView(ComposeView(activity).apply {
                setContent {
                    PlainTheme {
                        CompositionLocalProvider(
                            LocalDensity provides Density(activity.resources.displayMetrics.density, fontScale),
                            LocalLayoutDirection provides if (isMirrored) LayoutDirection.Rtl else LayoutDirection.Ltr,
                        ) { Column(Modifier.fillMaxWidth().safeDrawingPadding()) { content() } }
                    }
                }
            })
        }
        test(activity)
    }

    @Test fun theHeaderReadsWayOutNameDone() {
        for (mirrored in listOf(false, true)) {
            var backs = 0
            var dones = 0
            shows(isMirrored = mirrored, content = { SheetHeader("Settings", leading = { SheetBack("Back") { backs++ } }) { SheetHeaderButton("Done", isMain = true) { dones++ } } }) { activity ->
                val title = find("Settings")
                assertEquals(listOf("Back", "Settings", "Done"), seen().map { it.words })
                assertTrue(title.node.isHeading)
                val width = activity.resources.displayMetrics.widthPixels
                assertEquals("in the middle", width / 2f, title.place.exactCenterX(), 2f)
                assertEquals("Back is on the side where reading begins", mirrored, find("Back").place.centerX() > width / 2)
                assertEquals(!mirrored, find("Done").place.centerX() > width / 2)
                find("Back").press()
                find("Done").press()
                assertEquals(listOf(1, 1), onMain { listOf(backs, dones) })
            }
        }
    }

    /** The list makes room for 44, as on the iPhone; a finger has 48. */
    @Test fun aQuietButtonReachesOverItsPlace() = shows(content = {
        BasicText("Over")
        QuietDestructiveButton("Delete Account") {}
        BasicText("Under")
    }) { activity ->
        val density = activity.resources.displayMetrics.density
        val target = Rect().also(generateSequence(find("Delete Account").node) { it.parent }.first { it.isClickable }::getBoundsInScreen)
        // TalkBack's frame of "Over" ends where the button reaches over it, so its height is that of "Under".
        val under = find("Under").place
        assertEquals(44f, (under.top - find("Over").place.top - under.height()) / density, 0.5f)
        assertEquals(48f, target.height() / density, 0.5f)
    }

    /** At 200 % a long title gives way and both buttons stay whole. */
    @Test fun aLongNameAtTheLargestTextLeavesBothSidesAlone() = shows(fontScale = 2f, content = {
        SheetHeader("A page with a name that is much too long", leading = { SheetHeaderButton("Clear") {} }) { SheetHeaderButton("Done", isMain = true) {} }
    }) { activity ->
        val title = find("A page with a name that is much too long").place
        val gap = 8 * activity.resources.displayMetrics.density
        assertTrue("${find("Clear").place} $title", title.left >= find("Clear").place.right + gap - 1)
        assertTrue("$title ${find("Done").place}", title.right <= find("Done").place.left - gap + 1)
    }

    /** A name of several lines has its symbol at the first one, and a name of one line in its middle. */
    @Test fun aRowsSymbolStandsAtTheFirstLine() = shows(fontScale = 2f, content = {
        Column(Modifier.width(240.dp)) {
            ValueLabel("About", null, glyph = Glyph.About)
            ValueLabel("Set as Default Browser", null, glyph = Glyph.Open)
        }
    }) { activity ->
        val one = find("About").place
        val long = find("Set as Default Browser").place
        assertTrue("several lines: $long after $one", long.height() > one.height() * 3 / 2)
        fun Bitmap.symbolOf(name: Rect) = (name.top until name.bottom).filter { y -> (0 until name.left).any { x -> getPixel(x, y).let { Color.blue(it) - Color.red(it) > 80 } } }
        // TalkBack knows the rows before the screen shows them.
        val picture = generateSequence { frames(2); reader.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false) }.take(60).firstOrNull { it.symbolOf(one).isNotEmpty() && it.symbolOf(long).isNotEmpty() }
        checkNotNull(picture) { "no symbol beside $one and $long" }
        fun middleOfSymbol(name: Rect) = picture.symbolOf(name).run { (first() + last()) / 2f - name.top }
        val near = 3 * activity.resources.displayMetrics.density
        assertEquals(one.height() / 2f, middleOfSymbol(one), near)
        assertEquals(one.height() / 2f, middleOfSymbol(long), near)
    }

    /** Both would fit one line. */
    @Test fun aShortValueStandsUnderItsNameOnlyAtTheLargestText() {
        for (scale in listOf(1.8f, 2f)) shows(scale, content = { ValueLabel("About", "1.0") }) { activity ->
            val name = find("About").place
            val value = find("1.0").place
            if (scale < 2f) return@shows assertTrue("beside: $name $value", value.left >= name.right && value.top < name.bottom)
            assertEquals("under: $name $value", name.left, value.left)
            assertEquals(4f, (value.top - name.bottom) / activity.resources.displayMetrics.density, 0.5f)
        }
    }

    /** The pair of chevrons is higher than the text and makes no row higher. */
    @Test fun aRowWithAMenuIsAsHighAsOneWithAValue() {
        for (scale in listOf(1f, 2f)) {
            val heights = IntArray(2)
            shows(scale, content = {
                Box(Modifier.onSizeChanged { heights[0] = it.height }) { CardRow(CardPlace.Only) { ValueLabel("Look", "System", glyph = Glyph.Appearance) } }
                Box(Modifier.onSizeChanged { heights[1] = it.height }) { ChoiceRow(CardPlace.Only, "Look", Glyph.Appearance, listOf("System"), { it }, "System") {} }
            }) {
                frames(3)
                onMain { assertEquals("at $scale", heights[0], heights[1]) }
            }
        }
    }

    /** The sign's ink begins a little inside the header's edge, and the finger's place is as large as ever. */
    @Test fun backStandsAtTheEdgeOfTheHeader() = shows(content = { SheetHeader("Settings", leading = { SheetBack("Back") {} }) }) { activity ->
        val density = activity.resources.displayMetrics.density
        val target = find("Back").place
        assertEquals(listOf(16f, 48f, 48f), listOf(target.left, target.width(), target.height()).map { Math.round(it / density).toFloat() })
        fun Bitmap.ink() = (0 until target.right).firstOrNull { x -> (target.top until target.bottom).any { y -> getPixel(x, y).let { Color.blue(it) - Color.red(it) > 80 } } }
        val ink = generateSequence { frames(2); reader.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false) }.take(60).firstNotNullOfOrNull { it.ink() }
        assertEquals(17f, checkNotNull(ink) { "no sign in $target" } / density, 0.7f)
    }

    /** Two long words at the largest text in a narrow sheet: neither lies on the other, each can be hit, and TalkBack says all of them. */
    @Test fun longButtonsShareTheHeader() = shows(fontScale = 2f, content = {
        Column(Modifier.width(260.dp)) { SheetHeader("Name", leading = { SheetHeaderButton("Alle Einträge zurücksetzen") {} }) { SheetHeaderButton("Änderungen übernehmen", isMain = true) {} } }
    }) { activity ->
        val density = activity.resources.displayMetrics.density
        val first = find("Alle Einträge zurücksetzen").place
        val last = find("Änderungen übernehmen").place
        assertTrue("$first $last", first.right <= last.left)
        for (place in listOf(first, last)) assertTrue("$place", place.width() > 40 * density)
        assertTrue("$first $last", last.right <= activity.resources.displayMetrics.widthPixels && last.right - first.left <= 260 * density)
    }

    @Test fun aDimmedButtonDoesNothing() {
        var clears = 0
        shows(content = { SheetHeader("Archive", leading = { SheetHeaderButton("Clear", isEnabled = false) { clears++ } }) }) {
            val clear = find("Clear").node
            assertFalse(generateSequence(clear) { it.parent }.take(2).all { it.isEnabled })
            generateSequence(clear) { it.parent }.take(2).forEach { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
            frames(3)
            assertEquals(0, clears)
        }
    }

    /** A row of a history is one stop for TalkBack, and at least 48 dp high. */
    @Test fun aRowIsOneThingThatCanBePressed() {
        var opened = 0
        shows(content = { CardRow(CardPlace.Only, onClick = { opened++ }) { TimedRowLabel("The history of paper", "example.com", "10:42") } }) { activity ->
            val end = System.nanoTime() + 10_000_000_000
            var rows = emptyList<Rect>()
            while (rows.isEmpty() && System.nanoTime() < end) {
                rows = seen().map { seen -> generateSequence(seen.node) { it.parent }.firstOrNull { it.isClickable }?.let { Rect().also(it::getBoundsInScreen) } }.filterNotNull().distinct()
                frames(2)
            }
            assertEquals("one row", 1, rows.size)
            assertTrue(rows.single().height() >= 48 * activity.resources.displayMetrics.density - 1)
            val said = seen().joinToString(" ") { it.words }
            for (part in listOf("The history of paper", "example.com", "10:42")) assertTrue("$part in $said", part in said)
            seen().first().press()
            assertEquals(1, onMain { opened })
        }
    }

    @Test fun clearEmptiesTheFieldAndIsThereOnlyWithWords() {
        val state = TextFieldState("weather")
        shows(content = { SheetSearchRow(state, "Search", clear = "Clear") }) {
            find("Clear").press()
            eventually("empty", "") { state.text.toString() }
            find("Search")
            assertFalse(seen().any { it.words == "Clear" })
        }
    }

    /** With little room and the largest text the question scrolls, and each of its answers is whole and can be pressed. */
    @Test fun theAnswersStayWholeAtTheLargestText() {
        val done = mutableListOf<String>()
        val question = Question(
            "Delete this chat with everything that is in it?", "It goes from this phone, and from your other devices. ".repeat(8),
            listOf(Question.Answer("Delete", isDestructive = true) { done += "Delete" }), "Cancel",
        ) { done += "Cancel" }
        var left = 0
        val turns = QuestionTurns(question) { left++ }
        shows(fontScale = 2f, content = { Column(Modifier.height(420.dp)) { QuestionContent(question, turns) } }) { activity ->
            val density = activity.resources.displayMetrics.density
            val delete = find("Delete")
            val cancel = find("Cancel")
            val title = find("Delete this chat with everything that is in it?")
            assertTrue("the words have room of their own: ${title.place}", title.place.height() >= 40 * density && title.place.bottom <= delete.place.top)
            assertTrue("in this order", delete.place.bottom <= cancel.place.top)
            for (answer in listOf(delete, cancel)) assertTrue("${answer.words} ${answer.place}", answer.place.height() >= 24 * density && answer.place.width() > 40 * density)
            delete.press()
            cancel.press()
            assertEquals("once, and nothing before the sheet is gone", listOf(1, emptyList<String>()), onMain { listOf(left, done.toList()) })
            onMain { turns.gone() }
            assertEquals(listOf("Delete"), done)
        }
    }

    /** Long answers in a low window at the largest text: they have more than the room, so they scroll too, and the last one can be reached and pressed. */
    @Test fun answersThatNeedMoreThanTheRoomScroll() {
        val done = mutableListOf<String>()
        val answers = (1..4).map { at -> Question.Answer("Delete this chat on all of my devices, number $at", isDestructive = true) { done += "$at" } }
        val question = Question("Delete this chat?", "It goes from this phone. ".repeat(6), answers, "Cancel") { done += "Cancel" }
        val turns = QuestionTurns(question) {}
        shows(fontScale = 2f, content = { Column(Modifier.height(300.dp)) { QuestionContent(question, turns) } }) { activity ->
            val density = activity.resources.displayMetrics.density
            val title = find("Delete this chat?")
            assertTrue("the question can be read: ${title.place}", title.place.height() >= 20 * density)
            fun lists() = mutableListOf<AccessibilityNodeInfo>().also { all ->
                fun walk(node: AccessibilityNodeInfo) { if (node.isScrollable) all += node; for (at in 0 until node.childCount) node.getChild(at)?.let(::walk) }
                reader.rootInActiveWindow?.let(::walk)
            }
            val end = System.nanoTime() + 10_000_000_000
            while (seen().none { it.words == "Cancel" && it.place.height() >= 20 * density } && System.nanoTime() < end) { lists().lastOrNull()?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD); frames(10) }
            find("Cancel").press()
            onMain { turns.gone() }
            assertEquals(listOf("Cancel"), done)
        }
    }

    /** The row goes while its menu is open, with a list that changes or a sheet that closes: the menu goes too, and chooses nothing. */
    @Test fun aChoiceThatGoesTakesItsMenuAlong() {
        val chosen = mutableListOf<String>()
        inWindow { activity ->
            var isThere by mutableStateOf(true)
            val menu = onMain {
                val frame = android.widget.FrameLayout(activity)
                val menu = com.plainbrowser.ui.designsystem.PlainMenu(activity)
                frame.addView(ComposeView(activity).apply {
                    setContent {
                        PlainTheme {
                            CompositionLocalProvider(LocalPlainMenu provides menu) {
                                Column(Modifier.safeDrawingPadding()) { if (isThere) ChoiceRow(CardPlace.Only, "Appearance", Glyph.Reader, listOf("Automatic", "Light"), { it }, "Automatic") { chosen += it } }
                            }
                        }
                    }
                })
                frame.addView(menu, android.widget.FrameLayout.LayoutParams(-1, -1))
                activity.setContentView(frame)
                menu
            }
            find("Appearance").press()
            eventually("open", true) { menu.isOpen }
            onMain { isThere = false }
            eventually("gone", View.GONE) { menu.visibility }
            assertEquals(emptyList<String>(), chosen)
        }
    }

    /** Another row comes in the place of the one whose menu is open, or that one gets other choices: the menu was the first one's, and goes. */
    @Test fun aRowThatBecomesAnotherTakesItsMenuAlong() {
        class Row(val name: String, val choices: List<String>)
        val chosen = mutableListOf<String>()
        for (next in listOf(Row("Search Engine", listOf("Automatic", "Light")), Row("Appearance", listOf("Automatic", "Dark")))) inWindow { activity ->
            var row by mutableStateOf(Row("Appearance", listOf("Automatic", "Light")))
            val menu = onMain {
                val frame = android.widget.FrameLayout(activity)
                val menu = com.plainbrowser.ui.designsystem.PlainMenu(activity)
                frame.addView(ComposeView(activity).apply {
                    setContent {
                        PlainTheme {
                            CompositionLocalProvider(LocalPlainMenu provides menu) {
                                Column(Modifier.safeDrawingPadding()) { row.let { now -> ChoiceRow(CardPlace.Only, now.name, Glyph.Reader, now.choices, { it }, "Automatic") { chosen += "${now.name} $it" } } }
                            }
                        }
                    }
                })
                frame.addView(menu, android.widget.FrameLayout.LayoutParams(-1, -1))
                activity.setContentView(frame)
                menu
            }
            find("Appearance").press()
            eventually("open", true) { menu.isOpen }
            // Drawn anew with the same choices it is the same row.
            onMain { row = Row("Appearance", listOf("Automatic", "Light")) }
            frames(5)
            assertTrue("still its own", onMain { menu.isOpen })
            onMain { row = next }
            eventually("gone", View.GONE) { menu.visibility }
            assertEquals(emptyList<String>(), chosen)
        }
    }

    /** The menu of a choice opens at its row, with the check on what is chosen. */
    @Test fun aChoiceOpensTheWindowsMenu() {
        val chosen = mutableListOf<String>()
        inWindow { activity ->
            val menu = onMain {
                val frame = android.widget.FrameLayout(activity)
                val menu = com.plainbrowser.ui.designsystem.PlainMenu(activity)
                frame.addView(ComposeView(activity).apply {
                    setContent {
                        PlainTheme {
                            CompositionLocalProvider(LocalPlainMenu provides menu) {
                                Column(Modifier.safeDrawingPadding()) {
                                    ChoiceRow(CardPlace.Only, "Appearance", Glyph.Reader, listOf("Automatic", "Light", "Dark"), { it }, "Automatic") { chosen += it }
                                }
                            }
                        }
                    }
                })
                frame.addView(menu, android.widget.FrameLayout.LayoutParams(-1, -1))
                activity.setContentView(frame)
                menu
            }
            find("Appearance").press()
            eventually("open", true) { menu.isOpen }
            find("Dark").press()
            eventually("gone", View.GONE) { menu.visibility }
            assertEquals(listOf("Dark"), onMain { chosen.toList() })
        }
    }
}
