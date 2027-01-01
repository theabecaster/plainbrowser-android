package com.plainbrowser.ui.shell

import android.content.Context
import android.graphics.Insets
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.ChromeState
import com.plainbrowser.core.browsercore.FirstFrame
import com.plainbrowser.core.browsercore.HistoryReach
import com.plainbrowser.core.browsercore.KeyHandOff
import com.plainbrowser.core.browsercore.LayoutFold
import com.plainbrowser.core.browsercore.LayoutRect
import com.plainbrowser.core.browsercore.PageSheetItem
import com.plainbrowser.core.browsercore.PillPage
import com.plainbrowser.core.browsercore.SiteSettingsItem
import com.plainbrowser.core.browsercore.WindowMemory
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.Toast
import java.util.UUID
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The browser's screen in a window of 700 x 860 dp whose folds the test names. Android's own word on a hinge is `WindowOnAFoldTest`'s. */
@RunWith(AndroidJUnit4::class)
class ScreenBesideAFoldTest {
    private val book = LayoutRect(400.0, 0.0, 20.0, 860.0)
    private val laptop = LayoutRect(0.0, 420.0, 700.0, 20.0)
    private fun bent(place: LayoutRect) = listOf(LayoutFold(place, isSeparating = true))

    private object Nothing : BrowserActions {
        override fun goTo(text: String) = true
        override fun copy(address: String) = Unit
        override fun held(address: String) = com.plainbrowser.core.browsercore.HeldPage(address, null, null)
        override fun marks(page: com.plainbrowser.core.browsercore.HeldPage, then: (com.plainbrowser.core.browsercore.PageMarks?) -> Unit) = then(null)
        override fun setFavorite(page: com.plainbrowser.core.browsercore.HeldPage, isOne: Boolean) = {}
        override fun setSaved(page: com.plainbrowser.core.browsercore.HeldPage, isOne: Boolean) = {}
        override fun share(page: com.plainbrowser.core.browsercore.HeldPage) = Unit
        override fun back() = Unit
        override fun forward() = Unit
        override fun reload() = Unit
        override fun stop() = Unit
        override fun previousTab() = Unit
        override fun nextTab() = Unit
        override fun newTab() = Unit
        override fun showAllTabs() = Unit
        override fun reopenClosedTab() = Unit
        override val canReopen = false
        override fun closes() = null
        override fun site(choice: com.plainbrowser.core.browsercore.SiteChoice, of: com.plainbrowser.core.browsercore.PageOrigin) = null
        override fun reloadFromOrigin() = Unit
        override fun history(forward: Boolean) = emptyList<PageStep>()
    }

    private class Told(context: Context, private val insets: WindowInsets) : FrameLayout(context) {
        override fun dispatchApplyWindowInsets(insets: WindowInsets): WindowInsets = super.dispatchApplyWindowInsets(this.insets)
    }

    /** @param folds known as the screen is made */
    private var more = FakeMore(high = 100, builds = setOf(SiteSettingsItem.DesktopSite))

    private fun inScreen(folds: List<LayoutFold> = emptyList(), drawn: (BrowserScreen) -> Unit = {}, test: (BrowserScreen) -> Unit) = inWindow { activity ->
        val screen = onMain {
            val density = activity.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()
            val screen = BrowserScreen(
                activity.looking(), WindowMemory().values(UUID.randomUUID(), isPrivate = false), FirstFrame().apply { drawn() }, KeyHandOff { act -> activity.window.decorView.post(act) }, Nothing, folds, more,
            )
            val insets = WindowInsets.Builder()
                .setInsets(WindowInsets.Type.statusBars(), Insets.of(0, px(40), 0, 0)).setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 0, px(24))).build()
            activity.setContentView(Told(activity, insets).apply { addView(screen, FrameLayout.LayoutParams(px(700), px(860))) })
            screen.show(ChromeState(hasTab = true, hasPage = true, isWebPage = true, canGoBack = true, canGoForward = true, listCount = 2, others = 1), PillPage("https://birds.example/"), HistoryReach(back = true, forward = true))
            screen.viewTreeObserver.addOnDrawListener { if (screen.width > 0) drawn(screen) }
            screen
        }
        eventually("the screen stands", true) { screen.pill.width() > 0 && activity.hasWindowFocus() }
        test(screen)
    }

    /** Where the person sees [this], in the screen's dp. */
    private fun View.seen(screen: BrowserScreen): Rect {
        val density = resources.displayMetrics.density
        val (own, all) = IntArray(2).also(::getLocationInWindow) to IntArray(2).also(screen::getLocationInWindow)
        fun dp(pixels: Int) = (pixels / density).roundToInt()
        return Rect(dp(own[0] - all[0]), dp(own[1] - all[1]), dp(own[0] - all[0] + width), dp(own[1] - all[1] + height))
    }

    private val BrowserScreen.pill get() = findViewById<View>(R.id.browserAddress).seen(this)
    private fun BrowserScreen.bar() = listOf(R.id.browserBack, R.id.browserAddress, R.id.browserMore).map { findViewById<View>(it).seen(this) }
    private val BrowserScreen.row get() = findViewById<View>(R.id.browserFieldRow).seen(this)
    private fun BrowserScreen.folded(folds: List<LayoutFold>) {
        onMain { folds(folds) }
        frames(2)
    }
    private inline fun <reified T> BrowserScreen.child() = (0 until childCount).map(::getChildAt).filterIsInstance<T>().single()

    @Test fun theBarKeepsToOneSideOfABook() = inScreen { screen ->
        screen.folded(bent(book))
        val bar = onMain { screen.bar() }
        assertTrue("$bar", bar.all { it.left >= 0 && it.right <= 388 })
        screen.folded(emptyList())
        assertTrue("and goes back", onMain { screen.pill.right } > 420)
    }

    @Test fun aFlatFoldAndALaptopLeaveTheBarWhereItIs() = inScreen { screen ->
        val before = onMain { screen.bar() }
        for (folds in listOf(listOf(LayoutFold(book)), listOf(LayoutFold(laptop)), bent(laptop))) {
            screen.folded(folds)
            assertEquals("$folds", before, onMain { screen.bar() })
        }
    }

    @Test fun theSearchKeepsToOneSideOfABookWithWhatIsTyped() = inScreen { screen ->
        val field = onMain {
            screen.focusField()
            screen.findViewById<EditText>(R.id.browserField).apply { setText("heron"); setSelection(1, 3) }
        }
        frames(60) // The field rides from the pill to its place.
        screen.folded(bent(book))
        onMain {
            assertTrue("${screen.row}", screen.row.left >= 0 && screen.row.right <= 400)
            assertEquals("heron" to (1 to 3), "${field.text}" to (field.selectionStart to field.selectionEnd))
            assertTrue("the keys stay", screen.isFieldFocused)
        }
        screen.folded(emptyList())
        assertEquals("heron" to true, onMain { "${field.text}" to screen.isFieldFocused })
    }

    @Test fun theSearchStandsInALaptopsLowerHalf() = inScreen { screen ->
        onMain { screen.focusField() }
        frames(60) // The field rides from the pill to its place.
        val before = onMain { screen.row }
        screen.folded(bent(laptop))
        val now = onMain { screen.row }
        assertTrue("$now", now.top >= 440)
        assertEquals("as wide as before", before.left to before.right, now.left to now.right)
    }

    @Test fun aSheetStandsInTheClearHalfWhetherItOpensBeforeOrAfter() = inScreen(bent(book)) { screen ->
        val density = screen.resources.displayMetrics.density
        fun part() = onMain { screen.child<PlainSheet>().clearPart?.run { listOf(left, top, right, bottom).map { (it / density).roundToInt() } } }
        onMain { screen.findViewById<View>(R.id.browserMore).performClick() }
        eventually("the sheet", true) { screen.isSheetOpen }
        assertEquals("known before it was made", listOf(0, 0, 400, 860), part())
        screen.folded(bent(laptop))
        assertEquals(listOf(0, 440, 700, 860), part())
        screen.folded(emptyList())
        assertEquals(null, part())
        assertTrue(onMain { screen.isSheetOpen })
    }

    /** Folded with Site Settings open: the sheet goes to its half, and the menu goes along with its row. */
    @Test fun aMenuGoesWithItsRowToTheClearHalf() = inScreen { screen ->
        onMain { screen.findViewById<View>(R.id.browserMore).performClick() }
        eventually("the sheet", true) { screen.isSheetOpen }
        onMain { more.actions.chosen(PageSheetItem.SiteSettings) }
        frames(60)
        for ((folds, room) in listOf(bent(book) to Rect(0, 0, 400, 860), bent(laptop) to Rect(0, 440, 700, 860))) {
            screen.folded(folds)
            frames(60) // The card glides to its new place.
            val words = onMain { (screen.child<PlainMenu>() as View).all().filterIsInstance<TextView>().single { "${it.text}" == "Desktop Site" }.seen(screen) }
            assertTrue("$words in $room", room.contains(words))
            assertTrue(onMain { screen.isSheetOpen && screen.child<PlainMenu>().isOpen })
        }
    }

    /** A menu longer than the lower half: it stands and scrolls there, and no row lies on the fold or over it. */
    @Test fun aLongMenuStaysInALaptopsLowerHalf() {
        more = FakeMore(high = 100, builds = SiteSettingsItem.entries.toSet())
        inScreen(bent(laptop)) { screen ->
            onMain { screen.findViewById<View>(R.id.browserMore).performClick() }
            eventually("the sheet", true) { screen.isSheetOpen }
            onMain { more.actions.chosen(PageSheetItem.SiteSettings) }
            frames(60)
            val menu = onMain { screen.child<PlainMenu>() }
            fun card() = onMain { (menu.getChildAt(0) as ViewGroup).getChildAt(0).seen(screen) }
            val card = card()
            assertTrue("$card", card.top >= 440 && card.bottom <= 860 - 24 && card.height() > 300)
            onMain { menu.all().filterIsInstance<ScrollView>().single().run { assertTrue("it scrolls", canScrollVertically(1)); scrollTo(0, 100_000) } }
            frames(2)
            val last = onMain { menu.all().filterIsInstance<TextView>().last().seen(screen) }
            assertTrue("the last row $last in $card", card.contains(last))
            screen.folded(emptyList())
            frames(60)
            assertTrue("flat again, it has the window: ${card()}", card().height() > card.height())
        }
    }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { group.getChildAt(it).all() } } ?: emptyList())

    @Test fun aToastKeepsToTheBarsSide() = inScreen(bent(book)) { screen ->
        onMain { screen.say(Toast("heron", "Heron")) }
        frames(60)
        val words = onMain { (screen.child<PaperToastView>() as ViewGroup).let { group -> (0 until group.childCount).map(group::getChildAt).filter { it.isShown }.map { it.seen(screen) } } }
        assertTrue("$words", words.isNotEmpty() && words.all { it.right <= 400 })
    }

    /** What stands in the place of a page has its paper everywhere and its words beside the fold, whether it comes before the fold or after. */
    @Test fun theWordsInThePlaceOfAPageKeepToOneSide() = inScreen(bent(book)) { screen ->
        val offer = DidYouMeanView.Content("developer.apple.clm", listOf("developer.apple.com"), "developer.apple.clm", {}, {}, {})
        val comes = listOf({ screen.pages.offer(offer) }, { screen.pages.say(PageStateView.State("A sentence that is long enough to go over the whole of a wide window", PageStateView.State.Button("Heron") {})) })
        for (come in comes) {
            onMain(come)
            for ((folds, room) in listOf(bent(book) to Rect(0, 0, 400, 860), bent(laptop) to Rect(0, 440, 700, 860), emptyList<LayoutFold>() to Rect(0, 0, 700, 860), bent(book) to Rect(0, 0, 400, 860))) {
                screen.folded(folds)
                val paper = onMain { screen.pages.all().filterIsInstance<StatePaper>().single() }
                val words = onMain { paper.all().filterIsInstance<TextView>().filter { it.isShown }.map { it.seen(screen) } }
                assertTrue("$words in $room", words.isNotEmpty() && words.all { it.left >= room.left && it.right <= room.right && it.top >= room.top })
                assertEquals("the paper is whole", 700, onMain { paper.seen(screen).width() })
            }
        }
    }

    /** A window whose half is narrower than a small phone: Forward leaves the bar in the same frame, and nothing is on its way. */
    @Test fun theBarIsAtItsPlaceAtOnce() = inScreen { screen ->
        fun hasForward() = onMain { screen.findViewById<View>(R.id.browserForward)?.visibility == View.VISIBLE }
        assertTrue("the control", hasForward())
        val before = onMain { screen.bar() }
        val seen = mutableListOf<List<Rect>>()
        val stop = eachFrame { seen += screen.bar() }
        onMain { screen.folds(bent(book.copy(x = 330.0))) }
        frames(40)
        stop()
        val places = onMain { seen.toList() }.dropWhile { it == before }.distinct()
        assertEquals("one place, no way there: $places", 1, places.size)
        assertNotEquals(before, places.single())
        // The larger side is the right one.
        assertTrue("$places", places.single().all { it.left >= 362 })
        assertFalse("no room for Forward", hasForward())
    }

    @Test fun aScreenMadeAnewStandsBesideTheFoldFromItsFirstFrame() {
        val drawn = mutableListOf<Rect>()
        inScreen(bent(book), drawn = { drawn += it.pill }) {
            frames(5)
            assertEquals("one place: ${drawn.distinct()}", 1, onMain { drawn.distinct().size })
            assertTrue("${drawn.first()}", drawn.first().width() > 0 && drawn.first().right <= 388)
        }
    }
}
