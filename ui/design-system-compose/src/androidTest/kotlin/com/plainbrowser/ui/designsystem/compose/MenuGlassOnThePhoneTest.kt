package com.plainbrowser.ui.designsystem.compose

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Menu
import com.plainbrowser.ui.designsystem.MenuItem
import com.plainbrowser.ui.designsystem.MenuSection
import com.plainbrowser.ui.designsystem.PlainMenu
import com.plainbrowser.ui.designsystem.withPrivateLook
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** A menu's glass over a page of the engine. Its pictures go into the app's folder `parts`. Emulator only: it walks through the looks of the phone. */
@RunWith(AndroidJUnit4::class)
class MenuGlassOnThePhoneTest {
    @get:Rule val byDay = PhoneByDay()
    @get:Rule val motion = PhoneInMotion()
    @get:Rule val copies = WindowCopies()

    @Before fun glass() = onMain { GlassForTests.set(isOpaque = false) }
    @After fun asThePhoneHasIt() = onMain { GlassForTests.set(isOpaque = null) }

    private class Stage(val activity: ComponentActivity, val button: View, val menu: PlainMenu) {
        val card get() = menu.getChildAt(0)!!
        val behind get() = GlassForTests.behind(menu)
        fun stands() = eventually("it stands", true) { menu.isOpen && card.alpha == 1f && card.scaleX == 1f }
        fun open(isOverPage: Boolean = false, isBeside: Boolean = false, closed: (() -> Unit)? = null) = menu.open(Menu(listOf(
            MenuSection(listOf(MenuItem.Action("New Tab", glyph = Glyph.NewTab) {}, MenuItem.Action("Content Blocking", glyph = Glyph.Share, isOn = true) {})),
            MenuSection(listOf(MenuItem.Action("Show All Tabs", "Or swipe up on the bar", Glyph.Files) {}, MenuItem.Action("Next Tab", "Or swipe the bar left", Glyph.Translate, isEnabled = false) {}, MenuItem.More("Appearance", listOf(MenuSection(listOf(MenuItem.Action("Dark") {})))))),
            MenuSection(listOf(MenuItem.Action("Close Tab", glyph = Glyph.Close, isDestructive = true) {})),
        ), "Site Settings"), button, isBeside = isBeside, isOverPage = isOverPage, closed = closed)
    }

    /** A page of two halves, [left] and [right], with print on it. */
    private fun over(left: String, right: String = left, look: Look = Look.Day, test: (Stage) -> Unit) = inWindow { activity ->
        var isDrawn = false
        val stage = onMain {
            activity.window.setDecorFitsSystemWindows(false)
            val density = activity.resources.displayMetrics.density
            val page = WebView(activity).apply {
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) = view.postVisualStateCallback(1, object : WebView.VisualStateCallback() { override fun onComplete(id: Long) { isDrawn = true } })
                }
                // Not loadData: there a colour's # ends the page.
                loadDataWithBaseURL(null, "<meta name=viewport content='width=device-width'><body style='margin:0;height:100vh;background:linear-gradient(90deg,$left 50%,$right 50%);font:20px sans-serif;color:#888'>" + "<p>A page with some print on it.".repeat(20), "text/html", "utf-8", null)
            }
            val button = View(activity).apply { contentDescription = "More" }
            val menu = PlainMenu(activity.withPrivateLook(look.isPrivate))
            activity.setContentView(FrameLayout(activity).apply {
                addView(page)
                addView(button, FrameLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt(), android.view.Gravity.CENTER_HORIZONTAL or android.view.Gravity.TOP).apply { topMargin = (80 * density).toInt() })
                addView(menu)
            })
            Stage(activity, button, menu)
        }
        eventually("the page is drawn", true) { isDrawn && activity.hasWindowFocus() }
        frames(10)
        // Beside the print, in the first and the last pixels of the page's width.
        val sides = listOf(2, activity.window.decorView.width - 3).map { activity.onScreen(stage.button.parent as View, it, activity.window.decorView.height / 2) }
        assertEquals("the page is there", listOf(left, right).map(Color::parseColor), sides)
        test(stage)
    }

    private fun Stage.row(words: String): View {
        fun View.all(): List<View> = listOf(this) + ((this as? android.view.ViewGroup)?.let { group -> (0 until group.childCount).flatMap { group.getChildAt(it).all() } } ?: emptyList())
        return generateSequence(card.all().first { it is android.widget.TextView && it.text.toString() == words }) { it.parent as? View }.first { it.hasOnClickListeners() }
    }

    /** At [x] of the card's width, in its free foot. */
    private fun Stage.glassAt(x: Float): Int {
        val (left, top) = onMain {
            val frame = (card as android.view.ViewGroup).getChildAt(0)
            (frame.left + frame.width * x).toInt() to (frame.bottom - 5 * frame.resources.displayMetrics.density).toInt()
        }
        return activity.onScreen(menu, left, top)
    }

    @Test fun thePageShowsThroughWhereItLies() = over("#c00000", "#0000c0") { stage ->
        onMain { stage.open() }
        stage.stands()
        eventually("the picture", true) { stage.behind != null }
        frames(20)
        val (left, right) = stage.glassAt(0.2f) to stage.glassAt(0.8f)
        assertTrue("red: %08X".format(left), Color.red(left) > Color.blue(left) + 60)
        assertTrue("blue: %08X".format(right), Color.blue(right) > Color.red(right) + 60)
    }

    /** It stands and takes a choice while its picture is held back. A private page's picture that comes too late is not kept for a moment. */
    @Test fun itComesWithoutWaiting() {
        copies.hold()
        over("#ffffff", look = Look.Coal) { stage ->
            onMain { stage.open() }
            stage.stands()
            eventually("one copy for an opening", 1) { copies.count }
            assertEquals(null, onMain { stage.behind })
            onMain { assertTrue(stage.row("New Tab").performClick()) }
            eventually("gone", View.GONE) { stage.menu.visibility }
            copies.letGo()
            eventually("nothing is left of it", true) { copies.areGone() }
            assertEquals(null, onMain { stage.behind })
            // One that is not too late.
            onMain { stage.open() }
            stage.stands()
            eventually("the second copy", 2) { copies.count }
            copies.letGo()
            eventually("the picture", true) { stage.behind != null }
        }
    }

    /** As the window goes off the screen. */
    @Test fun withoutASurfaceItIsOpaque() = over("#ffffff", look = Look.Coal) { stage ->
        stage.activity.losesItsSurface()
        onMain {
            stage.open()
            assertTrue(stage.menu.isOpen)
            assertEquals(listOf(null, true), listOf(stage.behind, copies.areGone()))
        }
    }

    /** The menu itself is not in the picture that it stands on. */
    @Test fun itIsNotInItsPicture() = over("#ffffff") { stage ->
        val times = List(5) {
            val start = System.nanoTime()
            val inOpen = onMain { stage.open(); System.nanoTime() - start }
            var cameAt = 0L
            eventually("the picture", true) { if (stage.behind != null && cameAt == 0L) cameAt = System.nanoTime() - start; cameAt > 0 }
            stage.stands()
            val picture = onMain { stage.behind!!.copy(Bitmap.Config.ARGB_8888, false) }
            val greys = (0 until picture.width).map { Color.green(picture.getPixel(it, picture.height * 9 / 10)) }
            assertTrue("no card is in it: $greys", greys.max() - greys.min() <= 12)
            onMain { stage.menu.close() }
            eventually("gone", View.GONE) { stage.menu.visibility }
            inOpen / 1000 to cameAt / 1000
        }
        note("a menu's opening: microseconds of the call, and until its picture was there: $times")
    }

    /** One that takes the place of another: what went is not in its picture. */
    @Test fun theMenuBeforeItIsNotInItsPicture() = over("#ffffff") { stage ->
        for (isBeside in listOf(false, true)) {
            onMain { stage.open(isBeside = isBeside) }
            stage.stands()
            eventually("the first picture", true) { stage.behind != null }
            val old = onMain { stage.open(isBeside = isBeside); stage.behind }
            assertEquals("the old picture is gone", null, old)
            stage.stands()
            eventually("the picture", true) { stage.behind != null }
            val picture = onMain { stage.behind!!.copy(Bitmap.Config.ARGB_8888, false) }
            val greys = (0 until picture.width).map { Color.green(picture.getPixel(it, picture.height * 9 / 10)) } + (0 until picture.height).map { Color.green(picture.getPixel(picture.width / 2, it)) }
            note("a menu after another, beside $isBeside: ${greys.min()} to ${greys.max()}")
            assertTrue("no card is in it: $greys", greys.max() - greys.min() <= 30)
            onMain { stage.menu.close() }
            eventually("gone", View.GONE) { stage.menu.visibility }
        }
    }

    /** A choice closes its menu with its motion and opens the next card in the same turn: the last frame may still have the old one. */
    @Test fun theCopyAfterAMenuThatWentByItselfWaitsForAFrame() {
        copies.hold()
        over("#ffffff") { stage ->
            var begun = 0
            onMain { stage.open { stage.open(); begun = copies.begun } }
            stage.stands()
            assertEquals(1, copies.begun)
            onMain { stage.menu.close() }
            eventually("the next one", true) { begun > 0 }
            assertEquals("none in that turn", 1, begun)
            eventually("and then one", 2) { copies.begun }
            stage.stands()
        }
    }

    /** Android tells of no frame there: the next menu has its picture all the same. */
    @Test fun aWindowThatNoChipDrawsWaitsForNoFrame() = inWindow(SoftwareWindow::class.java) { activity ->
        val stage = onMain {
            val button = View(activity)
            val menu = PlainMenu(activity)
            activity.setContentView(FrameLayout(activity).apply { addView(button, 100, 100); addView(menu) })
            Stage(activity, button, menu)
        }
        eventually("the window", true) { activity.hasWindowFocus() && stage.menu.rootView.height > 0 }
        assertFalse(onMain { stage.button.isHardwareAccelerated })
        for (wanted in 1..3) {
            onMain { stage.open() }
            eventually("picture $wanted", true) { copies.begun >= wanted }
        }
    }

    /** In a private window the phone goes dark under a held row's menu: what dims the window and the glass change together. */
    @Test fun aHeldRowsMenuFollowsThePhoneInPrivate() {
        copies.hold()
        over("#ffffff", look = Look.Coal) { stage ->
            onMain { stage.open(isBeside = true) }
            stage.stands()
            eventually("dimmed", 1f) { stage.menu.dimming }
            val page = { stage.activity.onScreen(stage.button.parent as View, 2, stage.activity.window.decorView.height / 2) }
            val (glass, dimmed) = stage.glassAt(0.5f) to page()
            setNight("yes")
            // A picture is asked for from here, not from the main thread.
            val end = System.nanoTime() + 10_000_000_000
            while (Color.green(page()) >= Color.green(dimmed) - 20) { assertTrue("the page is darker", System.nanoTime() < end); frames(2) }
            frames(5)
            assertTrue("%08X and then %08X".format(glass, stage.glassAt(0.5f)), Color.green(stage.glassAt(0.5f)) < Color.green(glass))
        }
    }

    /** No other glass is on the screen that would have asked the phone. */
    @Test fun thePhoneIsAskedAsAMenuOpens() {
        val shell = { command: String -> instrumentation.uiAutomation.executeShellCommand(command).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).use { said -> said.readBytes() } } }
        onMain { GlassForTests.set(isOpaque = null) }
        try {
            over("#ffffff") { stage ->
                shell("settings put global disable_window_blurs 1")
                eventually("no blurs", false) { stage.activity.windowManager.isCrossWindowBlurEnabled }
                copies.hold()
                onMain { stage.open() }
                stage.stands()
                assertEquals(0, copies.count)
            }
        } finally { shell("settings delete global disable_window_blurs") }
    }

    @Test fun thePictureGoesWithItsMenu() = over("#ffffff", look = Look.Coal) { stage ->
        onMain { stage.open() }
        stage.stands()
        eventually("the picture", true) { stage.behind != null }
        val picture = onMain { stage.behind }
        onMain { stage.menu.close() }
        eventually("gone", View.GONE) { stage.menu.visibility }
        assertEquals(listOf(null, true), onMain { listOf(stage.behind, picture!!.isRecycled) })
        // Gone before the copy came: nothing is kept for the next one.
        onMain { stage.open(); stage.menu.end() }
        frames(30)
        assertEquals(null, onMain { stage.behind })
    }

    /** In a private window by day: over the page as light as any other menu, over a private sheet dark. */
    @Test fun overAPrivatePageItHasThePhonesLook() = over("#ffffff", look = Look.Coal) { stage ->
        for (isOverPage in listOf(true, false)) {
            onMain { stage.open(isOverPage) }
            stage.stands()
            eventually("the picture", true) { stage.behind != null }
            frames(20)
            val grey = Color.green(stage.glassAt(0.5f))
            assertTrue("over the page $isOverPage: $grey", if (isOverPage) grey > 240 else grey < 130)
            onMain { stage.menu.close() }
            eventually("gone", View.GONE) { stage.menu.visibility }
        }
    }

    @Test fun whereThePhoneWantsNoBlurItIsOpaque() {
        onMain { GlassForTests.set(isOpaque = true) }
        over("#c00000", "#0000c0") { stage ->
            onMain { stage.open() }
            stage.stands()
            frames(30)
            assertEquals(null, onMain { stage.behind })
            assertEquals(stage.glassAt(0.2f), stage.glassAt(0.8f))
        }
    }

    /** Pictures for a person: light and dark pages in every look of the phone, whichever the page has. */
    @Test fun pictures() {
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "parts").apply { mkdirs() }
        val looks = listOf(
            "day" to Look.Day, "night" to Look.Night, "private" to Look.Coal, "private-over-page" to Look.Coal,
            "day-contrast" to Look(isDark = false, isHighContrast = true), "night-contrast" to Look(isDark = true, isHighContrast = true),
        )
        for ((name, look) in looks) {
            setNight(if (look.isDark && !name.endsWith("page")) "yes" else "no")
            setContrast(if (look.isHighContrast) "1.0" else "0.0")
            for ((page, colors) in listOf("white" to ("#ffffff" to "#ffffff"), "black" to ("#000000" to "#000000"), "red-blue" to ("#c01020" to "#1040c0"))) over(colors.first, colors.second, look) { stage ->
                eventually("the look", look) { Look.of(stage.menu.context) }
                onMain { stage.open(isOverPage = name.endsWith("page")) }
                stage.stands()
                eventually("the picture", true) { stage.behind != null }
                frames(20)
                val picture = stage.activity.picture()
                assertNotNull(picture)
                File(folder, "menu-$name-over-$page.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        }
    }
}
