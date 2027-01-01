package com.plainbrowser.ui.feature.sheets

import android.app.UiAutomation
import android.app.UiModeManager
import android.content.Context
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.SharedInput
import com.plainbrowser.core.storage.ShareAnswer
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.testing.phone.PhoneShell
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.compose.ComposeSheetContent
import com.plainbrowser.ui.designsystem.compose.NothingFound
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What is written in the system's own text colours, and not in the ink of paper. */
abstract class TextInks(private val folder: String) : ScreenOnThePhone(folder, folder) {
    /** Every place that is off, so that one run names them all. */
    protected val wrong = ArrayList<String>()
    @After fun allAreRight() = assertEquals(emptyList<String>(), wrong)

    /** @param quiet the opacity of the supporting text, of 255 */
    protected class Inks(val name: String, val isDark: Boolean, val isPrivate: Boolean, val quiet: Int) {
        val words = if (isDark) 0xFFFFFF else 0x000000
        val thin = if (isDark) 0xEBEBF5 else 0x3C3C43
    }

    protected val usual = listOf(Inks("day", false, false, 153), Inks("night", true, false, 153), Inks("private", true, true, 153))
    protected val firmer = listOf(Inks("day-contrast", false, false, 204), Inks("night-contrast", true, false, 178), Inks("private-contrast", true, true, 178))

    protected fun inHigherContrast(work: () -> Unit) {
        val shell = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val was = PhoneShell.ask(shell, "settings get secure contrast_level").trim()
        val modes = instrumentation.targetContext.getSystemService(UiModeManager::class.java)
        val before = modes.contrast
        try {
            PhoneSettings.set("secure", "contrast_level", "1.0")
            until("higher contrast") { modes.contrast == 1f }
            work()
        } finally {
            PhoneSettings.putBack {
                set("secure", "contrast_level", was)
                until("the contrast is as it was") { modes.contrast == before }
            }
        }
    }

    /** The same window by day and by night, then both in higher contrast, and back: what stands there takes each look. [isPrivate] stays dark. */
    protected fun follows(isPrivate: Boolean, content: (Context) -> SheetContent, check: (Inks) -> Unit) {
        val modes = instrumentation.targetContext.getSystemService(UiModeManager::class.java)
        // Of this app alone.
        fun night(isOn: Boolean) = modes.setApplicationNightMode(if (isOn) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO)
        try {
            night(false)
            inSheet(null, isPrivate, "en", 1f, { place, _ -> content(place) }) { activity ->
                fun look(isDark: Boolean, inks: List<Inks>) {
                    night(isDark)
                    until("dark $isDark") { onMain { activity.resources.configuration.isNightModeActive } == isDark }
                    frames()
                    check(if (isPrivate) inks[2] else if (isDark) inks[1] else inks[0])
                }
                look(false, usual)
                look(true, usual)
                inHigherContrast {
                    look(true, firmer)
                    look(false, firmer)
                }
                look(false, usual)
                assertFalse("the window was made anew", activity.isDestroyed || activity.isFinishing)
            }
        } finally { modes.setApplicationNightMode(UiModeManager.MODE_NIGHT_AUTO) }
    }

    protected fun place(id: String) = Rect().also(waitFor(id) { byId(id).firstOrNull() }::getBoundsInScreen)

    protected fun parts(color: Int) = listOf(16, 8, 0).map { color shr it and 255 }

    /** Another number is noted and ends nothing, so that the places behind it are looked at too. */
    protected fun Inks.count(what: String, lines: List<Pair<Int, Int>>, expected: Int): List<Pair<Int, Int>> {
        if (lines.size != expected) wrong += "$name, $what: ${lines.size} lines, not $expected: ${lines.map { (ground, seen) -> parts(ground) to parts(seen) }}"
        return lines.ifEmpty { listOf(0 to 0) }
    }

    /** The lines that stand in [place], from the top: of each the ground, and the pixel that is furthest from it. */
    protected fun lines(place: Rect): List<Pair<Int, Int>> {
        val all = shot(place)
        // Paper has so many colours that the one of a short word can be the most frequent: the middle of each part is the paper's.
        val ground = listOf(16, 8, 0).fold(0) { color, part -> color shl 8 or all.map { it shr part and 255 }.sorted()[all.size / 2] }
        fun far(pixel: Int) = parts(pixel).zip(parts(ground)).sumOf { (a, b) -> abs(a - b) }
        val lines = ArrayList<Pair<Int, Int>>()
        var best: Int? = null
        for (y in 0 until place.height()) {
            val pixel = (0 until place.width()).maxOf { x -> far(all[y * place.width() + x]).toLong() shl 32 or (all[y * place.width() + x] and 0xFFFFFF).toLong() }.toInt()
            if (far(pixel) > 90) best = best?.takeIf { far(it) >= far(pixel) } ?: pixel
            else best = best?.let { lines += ground to it; null }
        }
        best?.let { lines += ground to it }
        return lines
    }

    /** Paper has a texture, so what is thin may be a few steps off. */
    protected fun Inks.holds(what: String, line: Pair<Int, Int>, isQuiet: Boolean, words: Int = this.words) {
        val (ground, seen) = line
        val opacity = if (isQuiet) quiet / 255.0 else 1.0
        val expected = parts(if (isQuiet) thin else words).zip(parts(ground)).map { (ink, under) -> ink * opacity + under * (1 - opacity) }
        val off = expected.zip(parts(seen)).maxOf { (a, b) -> abs(a - b) }
        if (off > if (isQuiet) 8 else 2) wrong += "$name, $what: ${parts(seen)}, not ${expected.map { it.toInt() }}"
    }
}

@RunWith(AndroidJUnit4::class)
class NothingFoundInksTest : TextInks("nothingFound") {
    private fun content(place: Context) = ComposeSheetContent(place, "Sheet") {
        Box(Modifier.semantics { testTagsAsResourceId = true }) { NothingFound("No Results for “zzz”", "Check the spelling.") }
    }

    private fun check(inks: Inks) {
        // Without the sheet's round corners, where the window shows.
        val lines = inks.count("the sheet", lines(place("nothingFound").apply { inset(width() / 8, 0) }), 3)
        inks.holds("the sign", lines.first(), isQuiet = true)
        inks.holds("the title", lines[lines.size / 2], isQuiet = false)
        inks.holds("the line below", lines.last(), isQuiet = true)
    }

    private fun look(looks: List<Inks>) = looks.forEach { inks ->
        inSheet(inks.isDark, inks.isPrivate, "en", 1f, { place, _ -> content(place) }) { activity ->
            picture(activity, inks.name)
            check(inks)
        }
    }

    @Test fun itsInks() = look(usual)
    @Test fun itsInksInHigherContrast() = inHigherContrast { look(firmer) }
    @Test fun itsInksFollowTheLook() = follows(isPrivate = false, ::content, ::check)
    @Test fun itsPrivateInksFollowTheContrast() = follows(isPrivate = true, ::content, ::check)
}

@RunWith(AndroidJUnit4::class)
class ShareCardInksTest : TextInks("share.card") {
    private fun link(place: Context) = shareCard(place, "Plain", ShareCard().apply {
        input = SharedInput.Link("https://heron.example/coast", "The heron")
        canSave = true
        failure = ShareAnswer.Failed
    }, {}, {})
    private fun nothing(place: Context) = shareCard(place, "Plain", ShareCard(), {}, {})

    /** Beside the sign that stands at its left. */
    private fun beside(id: String, sign: Float) = place(id).apply { left += (sign * instrumentation.targetContext.resources.displayMetrics.density).toInt() }

    private fun Inks.all(what: String, lines: List<Pair<Int, Int>>) {
        assertTrue("$name, $what: no words", lines.isNotEmpty())
        for (line in lines) holds(what, line, isQuiet = false)
    }

    private fun checkLink(inks: Inks) {
        inks.all("the name at the top", lines(Rect().also(waitFor("Plain") { words("Plain").firstOrNull() }::getBoundsInScreen)))
        val cancel = inks.count("the button", lines(place("share.cancel")), 1)
        inks.holds("Cancel", cancel[0], isQuiet = false, words = if (inks.isPrivate) 0xECECEC else 0x2973FF)
        assertNoLine(inks)
        val text = inks.count("the link", lines(beside("share.link", 44f)), 2)
        inks.holds("the title", text.first(), isQuiet = false)
        inks.holds("the host", text.last(), isQuiet = true)
        inks.all("the notice", lines(beside("share.notice", 24f)))
        for (id in listOf("share.favorite", "share.readLater")) {
            // The middle alone: the button's round ends are another ground, and its sign has the accent.
            val button = place(id).apply { inset(width() / 4, height() / 5); left += width() / 4 }
            inks.all(id, lines(button))
        }
    }

    /** Between the header's words and the card's: paper alone, whose texture is a few steps. */
    private fun assertNoLine(inks: Inks) {
        val card = place("share.card")
        val dp = instrumentation.targetContext.resources.displayMetrics.density
        val strip = Rect(card.left + (card.width() / 4), card.top + (46 * dp).toInt(), card.right - card.width() / 4, card.top + (58 * dp).toInt())
        val all = shot(strip)
        val rows = (0 until strip.height()).map { y -> (0 until strip.width()).sumOf { x -> parts(all[y * strip.width() + x]).sum() } / (3.0 * strip.width()) }
        if (rows.max() - rows.min() > 4) wrong += "${inks.name}, the line under the header: rows from ${rows.min()} to ${rows.max()}"
    }

    private fun checkNothing(inks: Inks) = inks.all("the sentence", lines(place("share.status")).drop(1))

    private fun look(looks: List<Inks>) = looks.forEach { inks ->
        for ((name, content, check) in listOf(Triple("link", ::link, ::checkLink), Triple("nothing", ::nothing, ::checkNothing))) {
            inSheet(inks.isDark, inks.isPrivate, "en", 1f, { place, _ -> content(place) }) { activity ->
                picture(activity, "$name-${inks.name}")
                check(inks)
            }
        }
    }

    @Test fun itsInks() = look(usual)
    @Test fun itsInksInHigherContrast() = inHigherContrast { look(firmer) }
    @Test fun itsInksFollowTheLook() = follows(isPrivate = false, ::link, ::checkLink)
    @Test fun itsPrivateInksFollowTheContrast() = follows(isPrivate = true, ::link, ::checkLink)
    /** The name is in the system's headline, in the middle of 48 dp that begin 4 under the edge, and is there at every size of text. */
    @Test fun theNameIsInTheSystemsFace() {
        val metrics = instrumentation.targetContext.resources.displayMetrics
        for (scale in listOf(1f, 2f)) inSheet(false, false, "en", scale, { place, _ -> link(place) }) { activity ->
            fun wide(face: Typeface) = Paint().apply { typeface = face; textSize = 17 * minOf(scale, 23f / 17) * metrics.density }.measureText("Plain")
            val system = wide(Typeface.create(Typeface.DEFAULT, 600, false))
            val serif = onMain { wide(Serif.face(17f)) }
            assertTrue("the control: $system and $serif", abs(system - serif) > 4)
            val name = Rect().also(waitFor("Plain") { words("Plain").firstOrNull() }::getBoundsInScreen)
            val card = place("share.card")
            if (scale > 1) picture(activity, "link-large-text")
            assertEquals("its width, text $scale", system, name.width().toFloat(), 2.5f)
            assertEquals("its middle", 28 * metrics.density, name.exactCenterY() - card.top, 1.5f)
            assertEquals("where the words begin", 60 * metrics.density, (place("share.notice").top - card.top).toFloat(), 2f)
        }
    }
    @Test fun theSavesEndAtTheirSize() {
        val (usual, largest) = listOf(1f, 2f).map { scale ->
            var wide = 0
            inSheet(false, false, "en", scale, { place, _ -> link(place) }) { wide = inkWidth(place("share.readLater")) { red, green, blue -> maxOf(red, green, blue) < 110 } }
            wide
        }
        assertEquals("Read Later: $usual and $largest px", 21f / 15, largest.toFloat() / usual, 0.03f)
    }

    /** "Favoritos" does not fit the half of a narrow window: each button has a line of its own then, and no word breaks. */
    @Test fun theSavesStandUnderEachOtherBeforeAWordBreaks() {
        windowWidth = 320
        for ((scale, isStacked) in listOf(1f to false, 1.5f to true, 2f to true)) inSheet(false, false, "es", scale, { place, _ -> link(place) }) { activity ->
            picture(activity, "narrow-$scale")
            val (later, favorite) = place("share.readLater") to place("share.favorite")
            assertEquals("text $scale: $later, $favorite", isStacked, favorite.top >= later.bottom)
            assertEquals("equally wide", later.width().toFloat(), favorite.width().toFloat(), 1f)
            if (!isStacked) assertEquals("equally high", later.height(), favorite.height())
        }
    }
    @Test fun theSentenceFollowsTheLook() = follows(isPrivate = false, ::nothing, ::checkNothing)
}
