package com.plainbrowser.ui.designsystem.compose

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.RectF
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.LargeLabelPopup
import com.plainbrowser.ui.designsystem.LargeLabelled
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuPresence
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.PaperToastView
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.PlainSheet
import com.plainbrowser.ui.designsystem.SheetContent
import com.plainbrowser.ui.designsystem.SheetStop
import com.plainbrowser.ui.designsystem.Toast
import com.plainbrowser.ui.designsystem.opensMenusIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The menu and the large label with a real display, real text and touches. */
@RunWith(AndroidJUnit4::class)
class MenuOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()
    @get:Rule val motion = PhoneInMotion()

    private class Page(val frame: FrameLayout, val behind: View, val button: View, val menu: PlainMenu) { var taps = 0; val said = mutableListOf<String>() }

    private fun withMenu(isLarge: Boolean = false, isMirrored: Boolean = false, isAtBottom: Boolean = false, test: (Page) -> Unit) =
        inWindow { withMenuIn(it, isLarge, isMirrored, isAtBottom, test) }

    private fun withMenuIn(activity: ComponentActivity, isLarge: Boolean = false, isMirrored: Boolean = false, isAtBottom: Boolean = false, test: (Page) -> Unit) {
        val page = onMain {
            val context = if (!isLarge) activity else large(activity)
            val density = activity.resources.displayMetrics.density
            val frame = FrameLayout(activity).apply { setBackgroundColor(Color.WHITE); layoutDirection = if (isMirrored) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR }
            val button = View(activity).apply { contentDescription = "More"; isFocusable = true }
            val behind = FrameLayout(activity).apply { addView(button, FrameLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt()).apply {
                leftMargin = (100 * density).toInt()
                gravity = android.view.Gravity.LEFT or if (isAtBottom) android.view.Gravity.BOTTOM else android.view.Gravity.TOP
                topMargin = (120 * density).toInt(); bottomMargin = (80 * density).toInt()
            }) }
            val menu = PlainMenu(context)
            Page(frame, behind, button, menu).also { page ->
                behind.setOnClickListener { page.taps++ }
                frame.addView(behind, FrameLayout.LayoutParams(-1, -1))
                frame.addView(menu, FrameLayout.LayoutParams(-1, -1))
                activity.setContentView(frame)
            }
        }
        eventually("laid out", true) { page.frame.isShown && page.button.width > 0 && page.frame.windowVisibility == View.VISIBLE }
        test(page)
    }

    private fun large(context: Context): Context = context.createConfigurationContext(Configuration(context.resources.configuration).apply { fontScale = 2f })
        .let { android.view.ContextThemeWrapper(it, android.R.style.Theme_DeviceDefault_NoActionBar) }

    private fun Page.does(title: String, subtitle: String? = null, glyph: Glyph? = null, id: String? = null, isOn: Boolean? = null, stays: Boolean = false, isEnabled: Boolean = true) =
        MenuItem.Action(title, subtitle, glyph, id, isOn = isOn, keepsOpen = stays, isEnabled = isEnabled) { said += title }

    private fun Page.open(vararg sections: MenuSection, title: String? = null) = onMain { menu.open(Menu(sections.toList(), title), button) { said += "closed" } }
    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { group.getChildAt(it).all() } } ?: emptyList())
    private fun PlainMenu.words(text: String) = all().filterIsInstance<TextView>().last { it.text.toString() == text }
    private fun PlainMenu.row(text: String) = words(text).parent as View
    private fun Page.seesWholeNow(text: String) = menu.row(text).run { val seen = android.graphics.Rect(); getGlobalVisibleRect(seen) && seen.height() == height }
    private fun Page.seesWhole(text: String) = onMain { seesWholeNow(text) }
    private fun Page.scrolledTo() = menu.all().filterIsInstance<android.widget.ScrollView>().single().scrollY
    private fun Page.scrolled() = onMain { menu.all().filterIsInstance<android.widget.ScrollView>().joinToString { "at ${it.scrollY}, ${it.height} of ${it.getChildAt(0).height}, focus ${it.findFocus() != null}" } }
    private fun View.place() = RectF().also { val at = IntArray(2); getLocationInWindow(at); it.set(at[0].toFloat(), at[1].toFloat(), at[0] + width * 1f, at[1] + height * 1f) }
    private fun Page.stands(text: String) = eventually("$text stands", true) { menu.isOpen && menu.getChildAt(0).run { alpha == 1f && scaleX == 1f } && menu.words(text).run { isShown && width > 0 && generateSequence(this as View) { it.parent as? View }.all { it.alpha == 1f } } }

    private fun Page.touch(action: Int, x: Float, y: Float, from: Long) = MotionEvent.obtain(from, SystemClock.uptimeMillis(), action, x, y, 0).run { frame.dispatchTouchEvent(this).also { recycle() } }
    private fun Page.tap(on: RectF) = onMain {
        val at = frame.place()
        val from = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, on.centerX() - at.left, on.centerY() - at.top, from)
        touch(MotionEvent.ACTION_UP, on.centerX() - at.left, on.centerY() - at.top, from)
    }.also { frames(2) }

    @Test fun aTapOnARowClosesItAndHappensOnce() = withMenu { page ->
        page.open(MenuSection(listOf(page.does("Copy Link", glyph = Glyph.CopyLink), page.does("Share", glyph = Glyph.Share))))
        page.stands("Share")
        assertTrue(MenuPresence.isOpen)
        val share = onMain { page.menu.row("Share").place() }
        val density = page.frame.resources.displayMetrics.density
        assertEquals("a row as high as the iPhone's", 42 * density, share.height(), 2f)
        page.tap(share)
        page.tap(share)
        eventually("gone", View.GONE) { page.menu.visibility }
        assertEquals(listOf("Share", "closed"), onMain { page.said.toList() })
        assertFalse(MenuPresence.isOpen)
        assertEquals("the page got none of it", 0, page.taps)
    }

    @Test fun aTouchBesideItClosesItAndNothingElse() = withMenu { page ->
        page.open(MenuSection(listOf(page.does("Copy Link"))))
        page.stands("Copy Link")
        page.tap(onMain { page.frame.place().apply { top = bottom - 40; bottom -= 20 } })
        eventually("gone", View.GONE) { page.menu.visibility }
        assertEquals(listOf("closed"), page.said)
        assertEquals(0, page.taps)
        page.tap(onMain { page.frame.place().apply { top = bottom - 40; bottom -= 20 } })
        assertEquals("the page is under the finger again", 1, onMain { page.taps })
    }

    /** A bar's menu lies over its button, on the side with room; a held row's stands beside it. */
    @Test fun itStandsAtItsButtonOnTheSideWithRoom() {
        for (isBeside in listOf(false, true)) for (isAtBottom in listOf(false, true)) withMenu(isAtBottom = isAtBottom) { page ->
            onMain { page.menu.open(Menu(listOf(MenuSection(listOf(page.does("One"), page.does("Two"))))), page.button, isBeside = isBeside) }
            page.stands("Two")
            onMain {
                val card = page.menu.row("One").place().apply { union(page.menu.row("Two").place()) }
                val button = page.button.place()
                assertTrue("the same order", page.menu.row("Two").place().top > page.menu.row("One").place().top)
                if (isBeside) assertTrue("$card at $button", if (isAtBottom) card.bottom < button.top else card.top > button.bottom)
                else assertTrue("$card at $button", if (isAtBottom) card.bottom < button.bottom && card.bottom > button.top else card.top > button.top && card.top < button.bottom)
            }
        }
    }

    /** As on the iPhone: everything but the row grows darker, the row stays as it is, and a button's menu leaves the window alone. */
    @Test fun aHeldRowsMenuDimsAllButTheRow() {
        for (isBeside in listOf(true, false)) inWindow { activity ->
            withMenuIn(activity) { page ->
                onMain { page.menu.open(Menu(listOf(MenuSection(listOf(page.does("One"))))), page.button, isBeside = isBeside) }
                page.stands("One")
                eventually("the dimming", if (isBeside) 1f else 0f) { page.menu.dimming }
                val (row, density) = onMain { page.button.place() to page.frame.resources.displayMetrics.density }
                fun grey(x: Float, y: Float) = Color.green(activity.onScreen(page.frame, x.toInt(), y.toInt()))
                assertEquals("far from the row", if (isBeside) 204 else 255, grey(8 * density, page.frame.height - 120 * density))
                if (isBeside) {
                    // No dimming, which would take 51. The menu's wide shadow falls on it, a step or two, as on the iPhone.
                    assertEquals("the row", 254f, grey(row.centerX(), row.centerY()).toFloat(), 1f)
                    assertEquals("as far from it as on the iPhone", 16 * density, onMain { page.menu.row("One").place().top } - 10 * density - row.bottom, 2f)
                }
                onMain { page.menu.close() }
                eventually("gone", listOf(View.GONE, 0f)) { listOf(page.menu.visibility, page.menu.dimming) }
                assertEquals(255, grey(8 * density, page.frame.height - 120 * density))
            }
        }
    }

    /** Back's list: the nearest page is its last row, at the finger, and the far ones are scrolled away. */
    @Test fun aListThatStartsAtItsFootShowsItsLastRow() = withMenu(isAtBottom = true) { page ->
        for (startsAtFoot in listOf(true, false)) {
            onMain { page.menu.open(Menu(listOf(MenuSection(List(40) { page.does("Page $it") })), startsAtFoot = startsAtFoot), page.button) }
            page.stands("Page 39")
            assertEquals("from its foot: $startsAtFoot, ${page.scrolled()}", !startsAtFoot to startsAtFoot, page.seesWhole("Page 0") to page.seesWhole("Page 39"))
            onMain { page.menu.close() }
            eventually("gone", View.GONE) { page.menu.visibility }
        }
    }

    private fun Page.openAtItsFoot() {
        onMain { menu.open(Menu(listOf(MenuSection(List(40) { does("Page $it") })), startsAtFoot = true), button) }
        stands("Page 39")
    }
    private fun Page.isLower(by: Int) {
        val high = frame.height - by
        onMain { menu.layoutParams = FrameLayout.LayoutParams(-1, high) }
        eventually("as high as asked", high) { menu.height }
    }

    /** Another row comes to an open list, which shows it, and stays where the person has moved it. */
    @Test fun aRowThatComesToAListAtItsFootIsSeen() {
        for (isMoved in listOf(false, true)) withMenu(isAtBottom = true) { page ->
            page.openAtItsFoot()
            if (isMoved) onMain { page.menu.all().filterIsInstance<android.widget.ScrollView>().single().scrollTo(0, 0) }
            onMain { page.menu.change(Menu(listOf(MenuSection(List(41) { page.does("Page $it") })), startsAtFoot = true)) }
            page.stands("Page 40")
            assertEquals("moved: $isMoved, ${page.scrolled()}", isMoved to !isMoved, page.seesWhole("Page 0") to page.seesWhole("Page 40"))
        }
    }

    /** The window gets lower and higher under an open list. */
    @Test fun aListAtItsFootStaysThereInAnotherHeight() = withMenu(isAtBottom = true) { page ->
        page.openAtItsFoot()
        for (less in listOf(page.frame.height / 4, 0)) {
            page.isLower(less)
            assertTrue("$less less, ${page.scrolled()}", page.seesWhole("Page 39"))
        }
    }

    @Test fun aListThatAFingerMovedStaysWhereItIsInAnotherHeight() = withMenu(isAtBottom = true) { page ->
        // With no row in the keyboard's focus: Android would keep that one in sight.
        instrumentation.setInTouchMode(true)
        eventually("a finger", true) { page.frame.isInTouchMode }
        page.openAtItsFoot()
        val row = onMain { page.menu.row("Page 30").place() }
        val from = SystemClock.uptimeMillis()
        onMain { page.touch(MotionEvent.ACTION_DOWN, row.centerX(), row.centerY(), from) }
        for (at in 1..5) onMain { page.touch(MotionEvent.ACTION_MOVE, row.centerX(), row.centerY() + at * row.height(), from) }
        // It rests before it lifts, so nothing is thrown.
        SystemClock.sleep(200)
        onMain { page.touch(MotionEvent.ACTION_MOVE, row.centerX(), row.centerY() + 5 * row.height(), from) }
        onMain { page.touch(MotionEvent.ACTION_UP, row.centerX(), row.centerY() + 5 * row.height(), from) }
        frames(2)
        val moved = onMain { page.scrolledTo() }
        assertFalse("moved, ${page.scrolled()}", page.seesWhole("Page 39"))
        page.isLower(page.frame.height / 4)
        assertEquals(page.scrolled(), moved, onMain { page.scrolledTo() })
    }

    /** The row that a key went to is seen whole; the list was not scrolled for it. */
    @Test fun aListInWhichAKeyWentOnKeepsThatRowInSight() = withMenu(isAtBottom = true) { page ->
        try {
            instrumentation.setInTouchMode(false)
            eventually("a key", false) { page.frame.isInTouchMode }
            page.openAtItsFoot()
            val high = onMain { (0..39).first { page.seesWholeNow("Page $it") } }
            onMain { assertTrue(page.menu.row("Page ${high + 1}").requestFocus()) }
            page.isLower(page.frame.height / 4)
            eventually("Page ${high + 1} is whole", true) { page.seesWholeNow("Page ${high + 1}") }
        } finally { instrumentation.setInTouchMode(true) }
    }

    @Test fun aPageOfItsOwnOpensInPlaceAndItsHeadLeadsBack() = withMenu { page ->
        page.open(MenuSection(listOf(page.does("Copy Link"), MenuItem.More("Speed", listOf(MenuSection(listOf(page.does("1×", isOn = true), page.does("2×", isOn = false), page.does("3×", isOn = false))))))))
        page.stands("Speed")
        page.tap(onMain { page.menu.row("Speed").place() })
        page.stands("3×")
        eventually("the first page is gone", 0) { page.menu.all().filterIsInstance<TextView>().count { it.text.toString() == "Copy Link" } }
        page.tap(onMain { page.menu.row("Speed").place() })
        page.stands("Copy Link")
        assertEquals(emptyList<String>(), page.said)
    }

    /** The finger whose long press opened the menu, by its place in the window; [second]: where another finger is, that came or goes. */
    private fun Page.held(action: Int, on: RectF, second: RectF? = null, isOther: Boolean = false, tool: Int = MotionEvent.TOOL_TYPE_FINGER) = onMain {
        val root = IntArray(2).also(frame.rootView::getLocationOnScreen)
        val places = listOfNotNull(on, second)
        val fingers = Array(places.size) { at -> MotionEvent.PointerProperties().apply { id = if (isOther) 1 else at; toolType = tool } }
        val at = Array(places.size) { n -> MotionEvent.PointerCoords().apply { x = places[n].centerX() + root[0]; y = places[n].centerY() + root[1]; pressure = 1f; size = 1f } }
        val event = MotionEvent.obtain(0, SystemClock.uptimeMillis(), action, places.size, fingers, at, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        menu.follow(event)
        event.recycle()
    }

    private fun Page.opensUnderAFinger(what: Page.() -> Menu = { Menu(listOf(MenuSection(listOf(does("One"), does("Two"), does("Dimmed", isEnabled = false))))) }) {
        held(MotionEvent.ACTION_DOWN, onMain { button.place() })
        onMain { menu.open(what(), button) { said += "closed" } }
    }

    @Test fun theFingerThatOpenedItGoesOnToARow() = withMenu { page ->
        val button = onMain { page.button.place() }
        page.opensUnderAFinger()
        page.stands("Two")
        page.held(MotionEvent.ACTION_UP, button)
        assertTrue("a finger that only lifts leaves it open", onMain { page.menu.isOpen })
        onMain { page.menu.close() }
        eventually("gone", View.GONE) { page.menu.visibility }
        page.said.clear()

        page.opensUnderAFinger()
        page.stands("Two")
        // The first that is heard of it since the press.
        page.held(MotionEvent.ACTION_MOVE, onMain { page.menu.row("One").place() })
        assertTrue(onMain { page.menu.row("One").isPressed })
        page.held(MotionEvent.ACTION_MOVE, onMain { page.menu.row("Two").place() })
        assertTrue(onMain { page.menu.row("Two").isPressed && !page.menu.row("One").isPressed })
        page.held(MotionEvent.ACTION_UP, onMain { page.menu.row("Two").place() })
        assertEquals(listOf("Two"), onMain { page.said.take(1) })
    }

    /** A mouse that goes on over the rows marks them, and nothing is felt: the hand is not on the phone. */
    @Test fun onlyAFingerFeelsTheRows() = withMenu { page ->
        val felt = mutableListOf<HapticKind>()
        onMain { page.menu.feel = { felt += it } }
        page.opensUnderAFinger()
        page.stands("Two")
        page.held(MotionEvent.ACTION_MOVE, onMain { page.menu.row("One").place() }, tool = MotionEvent.TOOL_TYPE_MOUSE)
        assertTrue(onMain { page.menu.row("One").isPressed })
        assertEquals(emptyList<HapticKind>(), onMain { felt.toList() })
        page.held(MotionEvent.ACTION_MOVE, onMain { page.menu.row("Two").place() })
        assertEquals(listOf(HapticKind.Selection), onMain { felt.toList() })
    }

    /** The lift counts where it is, not where the last move was. */
    @Test fun aHeldFingerChoosesWhereItLifts() = withMenu { page ->
        page.opensUnderAFinger()
        page.stands("Two")
        page.held(MotionEvent.ACTION_MOVE, onMain { page.menu.row("One").place() })
        page.held(MotionEvent.ACTION_UP, onMain { page.frame.place().apply { top = bottom - 40 } })
        assertEquals(listOf(true, emptyList<String>()), onMain { listOf(page.menu.isOpen, page.said.toList()) })
        assertFalse(onMain { page.menu.row("One").isPressed })
        onMain { page.menu.close() }
        eventually("gone", View.GONE) { page.menu.visibility }
        page.said.clear()

        page.opensUnderAFinger()
        page.stands("Two")
        page.held(MotionEvent.ACTION_MOVE, onMain { page.menu.row("One").place() })
        page.held(MotionEvent.ACTION_UP, onMain { page.menu.row("Two").place() })
        assertEquals(listOf("Two"), onMain { page.said.take(1) })
    }

    /** A second finger is no hold: neither of the two chooses. */
    @Test fun aSecondFingerEndsTheHold() = withMenu { page ->
        page.opensUnderAFinger()
        page.stands("Two")
        val (one, two) = onMain { page.menu.row("One").place() to page.menu.row("Two").place() }
        page.held(MotionEvent.ACTION_MOVE, one)
        page.held(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), one, two)
        assertFalse(onMain { page.menu.row("One").isPressed })
        page.held(MotionEvent.ACTION_POINTER_UP, one, two)
        page.held(MotionEvent.ACTION_MOVE, two, isOther = true)
        page.held(MotionEvent.ACTION_UP, two, isOther = true)
        assertEquals(listOf(true, emptyList<String>()), onMain { listOf(page.menu.isOpen, page.said.toList()) })
    }

    /** While the card still grows, the row under the finger is the one it sees there. */
    @Test fun aGrowingMenuIsWhereItIsSeen() = withMenu { page ->
        page.opensUnderAFinger()
        page.stands("Two")
        val (seen, row) = onMain {
            page.menu.getChildAt(0).apply { scaleX = 0.5f; scaleY = 0.5f }
            page.menu.row("Two").run { place().apply { right = left + width / 2; bottom = top + height / 2 } } to page.menu.row("One")
        }
        page.held(MotionEvent.ACTION_MOVE, seen)
        assertEquals(listOf(true, false), onMain { listOf(page.menu.row("Two").isPressed, row.isPressed) })
    }

    /** Laid out again and again while it goes to a page of another height, as under a keyboard on its way: the change goes on and ends in its time. */
    @Test fun aChangeOfPageGoesOnThroughLayouts() = withMenu { page ->
        page.open(MenuSection(listOf(page.does("Copy Link"), MenuItem.More("Speed", listOf(MenuSection((1..6).map { page.does("$it×") }))))))
        page.stands("Speed")
        val frame = onMain { (page.menu.getChildAt(0) as ViewGroup).getChildAt(0) }
        fun high() = onMain { android.graphics.Rect().also { rect -> android.graphics.Outline().also { frame.outlineProvider.getOutline(frame, it) }.getRect(rect) }.height() }
        val before = high()
        page.tap(onMain { page.menu.row("Speed").place() })
        repeat(45) { onMain { page.menu.requestLayout() }; frames(1) }
        assertTrue("it grew from $before", high() > before)
        assertEquals("all of it", onMain { frame.height }, high())
    }

    /** Its button goes while it is open, with the bar or the row it stood on: a menu of nothing goes too. */
    @Test fun aMenuGoesWithItsButton() = withMenu { page ->
        page.open(MenuSection(listOf(page.does("Copy Link"))))
        page.stands("Copy Link")
        onMain { (page.behind as ViewGroup).removeView(page.button) }
        eventually("gone", View.GONE) { page.menu.visibility }
        assertEquals(listOf("closed"), onMain { page.said.toList() })
    }

    /** What TalkBack and a keyboard find: the menu alone, by name, and the page again when it is gone. */
    @Test fun thePageBehindIsNotThereWhileItIsOpen() = withMenu { page ->
        page.open(MenuSection(listOf(page.does("Copy Link", id = "menu.copyLink"), page.does("Dark", isOn = true))))
        page.stands("Dark")
        onMain {
            assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, page.behind.importantForAccessibility)
            assertEquals("More", page.menu.getChildAt(0).accessibilityPaneTitle)
            val copy = page.menu.row("Copy Link").createAccessibilityNodeInfo()
            assertEquals("menu.copyLink", copy.viewIdResourceName)
            assertEquals("Copy Link", copy.text.toString())
            assertEquals("android.widget.Button", copy.className)
            @Suppress("DEPRECATION")
            assertTrue(page.menu.row("Dark").createAccessibilityNodeInfo().run { isCheckable && isChecked })
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) page.menu.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_ESCAPE))
        }
        eventually("gone", View.GONE) { page.menu.visibility }
        assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, onMain { page.behind.importantForAccessibility })
    }

    /** A sheet closes under an open menu: the page stays hidden until the menu is gone too, and is then as it was. */
    @Test fun aSheetThatGoesUnderItLeavesThePageCovered() = withMenu { page ->
        val sheet = onMain {
            val content = object : SheetContent { override val view = View(page.frame.context); override fun setFoot(pixels: Int) = Unit }
            PlainSheet(page.frame.context, content, listOf(SheetStop.Large), "Settings").also { page.frame.addView(it, 1, FrameLayout.LayoutParams(-1, -1)); it.open() }
        }
        eventually("the sheet", true) { sheet.getChildAt(1).height > 0 }
        page.open(MenuSection(listOf(page.does("Copy Link"))))
        page.stands("Copy Link")
        onMain { sheet.close() }
        eventually("gone", View.GONE) { sheet.visibility }
        fun behind() = onMain { listOf(page.behind.importantForAccessibility, (page.behind as ViewGroup).descendantFocusability) }
        assertEquals(listOf(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS, ViewGroup.FOCUS_BLOCK_DESCENDANTS), behind())
        onMain { page.menu.close() }
        eventually("gone", View.GONE) { page.menu.visibility }
        assertEquals(listOf(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO, ViewGroup.FOCUS_BEFORE_DESCENDANTS), behind())
    }

    /** With a keyboard: the first row has the focus, no key finds what lies under the menu, and the button has the focus again when it is gone. */
    @Test fun theKeysStayInItAndGoBackToItsButton() = withMenu { page ->
        val beside = onMain { View(page.frame.context).also { it.isFocusable = true; page.frame.addView(it, 0, FrameLayout.LayoutParams(100, 100)) } }
        try {
            instrumentation.setInTouchMode(false)
            eventually("a key", false) { page.frame.isInTouchMode }
            onMain { page.button.requestFocus() }
            eventually("the button has it", true) { page.button.isFocused }
            page.open(MenuSection(listOf(page.does("One"), page.does("Two"))))
            page.stands("Two")
            assertTrue("the first row", onMain { page.menu.row("One").isFocused })
            val found = onMain { page.frame.rootView.getFocusables(View.FOCUS_FORWARD) }
            assertTrue("$found", onMain { found.none { it === beside || it === page.button || it === page.behind } })
            val moves = page.focusMoves()
            onMain { page.menu.close() }
            eventually("gone", View.GONE) { page.menu.visibility }
            note("focus after a menu, with a view beside its button: $moves")
            assertTrue("the button again: $moves", onMain { page.button.isFocused })
            assertTrue("nobody has it in between: $moves", onMain { moves.none { it.startsWith("page") || it.startsWith("another") } })
            assertTrue(onMain { beside.isFocusable })
        } finally { instrumentation.setInTouchMode(true) }
    }

    /** At the largest text, read from either side, in a long menu: every line is whole, in the card, and the last row can be reached. */
    @Test fun nothingIsCutAtTheLargestText() {
        for (mirrored in listOf(false, true)) withMenu(isLarge = true, isMirrored = mirrored) { page ->
            page.open(MenuSection((1..12).map { page.does("Open in Background $it", "An example of a second line", Glyph.Translate, isOn = it == 1) }), title = "Menu")
            page.stands("Open in Background 1")
            onMain {
                val card = page.frame.place()
                for (number in 1..12) {
                    val words = page.menu.words("Open in Background $number")
                    val lines = words.layout
                    assertTrue("$mirrored ${words.text}: ${lines.height} in ${words.height}", lines.height <= words.height && (0 until lines.lineCount).all { lines.getEllipsisCount(it) == 0 })
                    words.place().run { assertTrue("$mirrored $this in $card", left >= card.left && right <= card.right) }
                }
                val first = page.menu.row("Open in Background 1")
                val room = if (mirrored) first.width - page.menu.words("Open in Background 1").right else page.menu.words("Open in Background 1").left
                assertTrue("the check stands before the words: $room", room > first.width / 10)
                assertTrue("it scrolls", generateSequence(first.parent) { it.parent }.filterIsInstance<android.widget.ScrollView>().first().canScrollVertically(1))
            }
        }
    }

    private fun Page.zoom(percent: String, isAtEnd: Boolean = false) = Menu(
        listOf(
            MenuSection(listOf(does("Much Smaller", glyph = Glyph.ZoomOut, id = "out", stays = true), does(percent, glyph = Glyph.TextSize, id = "now", stays = true), does("Larger", glyph = Glyph.ZoomIn, id = "in", stays = true, isEnabled = !isAtEnd)), isSideBySide = true),
            MenuSection(listOf(does("Desktop Site", glyph = Glyph.Files, isOn = true))),
        ),
    )

    /** The steps of a zoom: each has a third of one row, a finger's size, and is the one under the finger, read from either side and at the largest text. */
    @Test fun someStandSideBySide() {
        for ((isMirrored, isLarge) in listOf(false to false, true to false, false to true)) withMenu(isMirrored = isMirrored, isLarge = isLarge) { page ->
            page.opensUnderAFinger { zoom("100%") }
            page.stands("Desktop Site")
            val names = listOf("Much Smaller", "100%", "Larger")
            val places = onMain { names.map { page.menu.row(it).place() } }
            val inOrder = if (isMirrored) places.asReversed() else places
            assertTrue("$places", inOrder.zipWithNext().all { (one, next) -> one.right == next.left && one.top == next.top && one.bottom == next.bottom })
            assertTrue("$places", places.all { minOf(it.width(), it.height()) >= 48 * page.frame.resources.displayMetrics.density - 1 })
            onMain {
                for (name in names) page.menu.words(name).run { assertTrue("$name is whole", layout.height <= height && (0 until lineCount).all { layout.getEllipsisCount(it) == 0 }) }
                assertEquals("the names begin on one line, also beside one of two lines", 1, names.map { page.menu.words(it).top }.toSet().size)
                if (isLarge) assertEquals(2, page.menu.words("Much Smaller").lineCount)
                assertTrue("over the next section", page.menu.row("Desktop Site").place().top > places[0].bottom)
            }
            onMain { names.map { page.menu.row(it) }.let { rows -> assertEquals("from side to side", 0 to (rows[0].parent as View).width, rows.minOf { it.left } to rows.maxOf { it.right }) } }
            for ((name, place) in names.zip(places)) for (at in listOf(place.left, place.centerX(), place.right - 1)) {
                page.held(MotionEvent.ACTION_MOVE, RectF(at, place.top, at + 1, place.bottom))
                assertEquals("at $at of $places", listOf(name), onMain { names.filter { page.menu.row(it).isPressed } })
            }
            page.held(MotionEvent.ACTION_UP, places[0])
            assertEquals(listOf("Much Smaller"), page.said)
            page.tap(places[2])
            assertEquals(listOf("Much Smaller", "Larger"), page.said)
            assertTrue(onMain { page.menu.isOpen })
        }
    }

    /** The row that is pressed again and again stays the same one, for the keys and for TalkBack; what it says is new. */
    @Test fun otherValuesComeIntoTheSameRows() = withMenu { page ->
        onMain { page.menu.open(page.zoom("100%"), page.button) }
        page.stands("100%")
        val (larger, now) = onMain { page.menu.row("Larger") to page.menu.row("100%") }
        val before = onMain { now.place() }
        onMain {
            for (row in listOf(larger, now)) row.isFocusableInTouchMode = true
            assertTrue(larger.requestFocus())
            page.menu.change(page.zoom("300%", isAtEnd = true))
        }
        frames(2)
        onMain {
            assertEquals("300%", now.createAccessibilityNodeInfo().text.toString())
            assertEquals(before, now.place())
            assertTrue("no view is new", page.menu.row("300%") === now && page.menu.row("Larger") === larger)
            assertFalse(larger.isEnabled)
            assertTrue("a row at its end cannot have the keys: the one beside it has them", page.menu.findFocus() === now)
        }
        page.tap(onMain { larger.place() })
        page.tap(onMain { now.place() })
        assertEquals("what it does is new too", listOf("300%"), page.said)
        onMain { page.menu.change(Menu(listOf(MenuSection(listOf(page.does("Copy Link")))))) }
        page.stands("Copy Link")
        assertEquals("other rows are other views", 1, onMain { page.menu.all().filterIsInstance<TextView>().size })
    }

    /** A toast with a button and a menu of [choices], under the menu in the same host. */
    private fun Page.withToast(choices: List<String>, done: MutableList<String>): PaperToastView {
        val toast = onMain {
            PaperToastView(frame.context).also { toast ->
                frame.addView(toast, 1, FrameLayout.LayoutParams(-1, -1))
                toast.opensMenusIn { menu }
                toast.show(Toast("Tabs closed", button = Toast.Button("Reopen"), stay = Toast.Stay.UntilTouched, menu = choices.map { Toast.Choice(it) { done += it } }) { done += "one" })
            }
        }
        eventually("the toast stands", true) { toast.isShowing && toast.getChildAt(0).run { alpha == 1f && translationY == 0f } && toast.all().any { it is TextView && it.text.toString() == "Reopen" && it.width > 0 } }
        frames(20)
        return toast
    }

    /** Fingers on the host, by number and place in the window, as the phone gives them to it. The menu goes by the place on the screen, so the event starts with that. */
    private fun Page.fingers(action: Int, from: Long, vararg fingers: Pair<Int, RectF>) = onMain {
        val at = frame.place()
        val root = IntArray(2).also(frame.rootView::getLocationOnScreen)
        val ids = Array(fingers.size) { n -> MotionEvent.PointerProperties().apply { id = fingers[n].first; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val places = Array(fingers.size) { n -> MotionEvent.PointerCoords().apply { x = fingers[n].second.centerX() + root[0]; y = fingers[n].second.centerY() + root[1]; pressure = 1f; size = 1f } }
        val event = MotionEvent.obtain(from, SystemClock.uptimeMillis(), action, fingers.size, ids, places, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        event.offsetLocation(-at.left - root[0], -at.top - root[1])
        frame.dispatchTouchEvent(event)
        event.recycle()
    }

    /** Every move of the focus from now on, with how far the menu's end is at that moment: which views the phone gives it to by itself. */
    private fun Page.focusMoves(): List<String> = mutableListOf<String>().also { moves ->
        fun name(view: View?) = when { view == null -> "nobody"; view === button -> "button"; view === behind -> "page"; generateSequence(view) { it.parent as? View }.any { it === menu } -> "menu"; else -> "another" }
        onMain {
            frame.viewTreeObserver.addOnGlobalFocusChangeListener { _, new ->
                moves += name(new) + (if (menu.visibility == View.GONE) ", menu gone" else ", menu there") + if ((behind as ViewGroup).descendantFocusability == ViewGroup.FOCUS_BLOCK_DESCENDANTS) ", page covered" else ", page free"
            }
        }
    }

    private fun View.reopen() = onMain { all().last { it is TextView && it.text.toString() == "Reopen" }.place() }

    /** A long press on a toast's button, on to a row without lifting: the choice happens and the toast goes with it. */
    @Test fun aToastsMenuTakesTheSameFinger() = withMenu(isAtBottom = true) { page ->
        val done = mutableListOf<String>()
        val toast = page.withToast(listOf("Reopen all"), done)
        val from = SystemClock.uptimeMillis()
        page.fingers(MotionEvent.ACTION_DOWN, from, 0 to toast.reopen())
        page.stands("Reopen all")
        val row = onMain { page.menu.row("Reopen all").place() }
        page.fingers(MotionEvent.ACTION_MOVE, from, 0 to row)
        assertTrue(onMain { page.menu.row("Reopen all").isPressed })
        page.fingers(MotionEvent.ACTION_UP, from, 0 to row)
        eventually("the toast goes", false) { toast.isShowing }
        assertEquals(listOf("Reopen all"), done)
    }

    /** A second finger comes down on the menu. The host gives it to the menu alone, or both to the toast: either way the first one holds nothing any more. */
    @Test fun aSecondFingerOnTheMenuEndsTheHoldToo() {
        for (splits in listOf(true, false)) withMenu(isAtBottom = true) { page ->
            onMain { page.frame.isMotionEventSplittingEnabled = splits }
            val done = mutableListOf<String>()
            val toast = page.withToast(listOf("Reopen all", "Reopen here"), done)
            val from = SystemClock.uptimeMillis()
            page.fingers(MotionEvent.ACTION_DOWN, from, 0 to toast.reopen())
            page.stands("Reopen here")
            val (all, here) = onMain { page.menu.row("Reopen all").place() to page.menu.row("Reopen here").place() }
            page.fingers(MotionEvent.ACTION_MOVE, from, 0 to all)
            page.fingers(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), from, 0 to all, 1 to here)
            assertFalse("$splits", onMain { page.menu.row("Reopen all").isPressed })
            page.fingers(MotionEvent.ACTION_MOVE, from, 0 to all, 1 to here)
            page.fingers(MotionEvent.ACTION_POINTER_UP, from, 0 to all, 1 to here)
            frames(3)
            assertEquals("$splits", listOf(true, emptyList<String>()), onMain { listOf(page.menu.isOpen, done.toList()) })
            page.fingers(MotionEvent.ACTION_CANCEL, from, 1 to here)
        }
    }

    /** Another menu takes the place of the one that the finger opened: lifting on its row chooses nothing. */
    @Test fun aHoldEndsWithItsMenu() = withMenu { page ->
        page.opensUnderAFinger()
        page.stands("Two")
        page.held(MotionEvent.ACTION_MOVE, onMain { page.menu.row("One").place() })
        page.open(MenuSection(listOf(page.does("Three"), page.does("Four"))))
        page.stands("Four")
        page.said.clear()
        page.held(MotionEvent.ACTION_MOVE, onMain { page.menu.row("Four").place() })
        assertFalse(onMain { page.menu.row("Four").isPressed })
        page.held(MotionEvent.ACTION_UP, onMain { page.menu.row("Four").place() })
        assertEquals(listOf(true, emptyList<String>()), onMain { listOf(page.menu.isOpen, page.said.toList()) })
    }

    /** The focus comes back to a button that opens the next menu at once: the end of the first is over by then, and it is told of its own. */
    @Test fun theFocusThatComesBackMayOpenTheNext() = withMenu { page ->
        try {
            instrumentation.setInTouchMode(false)
            eventually("a key", false) { page.frame.isInTouchMode }
            onMain { page.button.requestFocus() }
            eventually("the button has it", true) { page.button.isFocused }
            page.open(MenuSection(listOf(page.does("One"))))
            page.stands("One")
            val moves = page.focusMoves()
            onMain {
                page.button.setOnFocusChangeListener { _, has -> if (has && page.said.isEmpty()) {
                    page.said += "focus"
                    page.menu.open(Menu(listOf(MenuSection(listOf(page.does("Next"))))), page.button) { page.said += "next closed" }
                } }
                page.menu.close()
            }
            eventually("the first is gone: $moves", true) { "closed" in page.said }
            note("focus after a menu, to a button that opens the next: $moves, ${onMain { page.said.toList() }}")
            page.stands("Next")
            assertEquals(listOf("focus", "closed"), onMain { page.said.toList() })
            assertEquals(listOf(View.VISIBLE, true, View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS), onMain { listOf(page.menu.visibility, MenuPresence.isOpen, page.behind.importantForAccessibility) })
        } finally { instrumentation.setInTouchMode(true) }
    }

    // --- The large label ---

    private class Control(override val label: String, val done: MutableList<String>) : LargeLabelled {
        override val glyph get() = Glyph.Share
        override val hasMenu get() = false
        override val isEnabled get() = true
        override fun press() { done += label }
    }

    @Test fun aHoldShowsTheControlLargeAndFollowsTheFinger() = inWindow { activity ->
        val done = mutableListOf<String>()
        val controls = listOf(Control("Share", done), Control("Done", done))
        val popup = onMain { LargeLabelPopup(large(activity)).also { activity.setContentView(it) } }
        eventually("laid out", true) { popup.isAttachedToWindow }
        fun touch(action: Int, x: Float) = onMain { MotionEvent.obtain(0, SystemClock.uptimeMillis(), action, x, 0f, 0).run { popup.touch(this) { at, _ -> controls.getOrNull((at / 100).toInt()) }.also { recycle() } } }
        touch(MotionEvent.ACTION_DOWN, 50f)
        assertFalse(onMain { popup.isShowing })
        eventually("it shows", true) { popup.isShowing && popup.getChildAt(0).alpha == 1f }
        assertEquals(listOf("Share"), onMain { popup.all().filterIsInstance<TextView>().map { it.text.toString() } })
        onMain { popup.getChildAt(0).run { assertEquals("in the middle", popup.width / 2f, (left + right) / 2f, 1f) } }
        assertTrue("the finger is the label's", touch(MotionEvent.ACTION_MOVE, 150f))
        assertEquals(listOf("Done"), onMain { popup.all().filterIsInstance<TextView>().map { it.text.toString() } })
        assertTrue(touch(MotionEvent.ACTION_UP, 150f))
        assertEquals(listOf("Done"), done)
        eventually("gone", View.GONE) { popup.visibility }
        // Lifted off the controls, with no move before it.
        touch(MotionEvent.ACTION_DOWN, 50f)
        eventually("it shows", true) { popup.isShowing }
        assertTrue(touch(MotionEvent.ACTION_UP, 950f))
        assertEquals(listOf("Done"), done)
    }
}
