package com.plainbrowser.app

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.ui.designsystem.GlassForTests
import com.plainbrowser.ui.shell.R as Shell
import java.util.Base64
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** A menu's glass is a copy of its window, and the engine's page is in it. What the glass does with the copy is `MenuGlassOnThePhoneTest`'s, over a stand-in. */
@RunWith(AndroidJUnit4::class)
class MenuOverAPageTest : PagesTest() {
    @Before fun glass() = onMain { GlassForTests.set(isOpaque = false) }
    @After fun asThePhoneHasIt() = onMain { GlassForTests.set(isOpaque = null) }

    /** Red on the left and blue on the right, at a quarter of its height. */
    private fun Bitmap.hasBothHalves(): Boolean {
        val (left, right) = listOf(width / 4, width * 3 / 4).map { getPixel(it, height / 4) }
        return Color.red(left) > Color.blue(left) + 60 && Color.blue(right) > Color.red(right) + 60
    }

    @Test fun theEnginesPageIsInTheGlass() {
        assumePagesOpen()
        val html = """<!doctype html><meta name=viewport content="width=device-width"><title>halves</title><body style="margin:0;height:100vh;background:linear-gradient(90deg,#c00000 50%,#0000c0 50%)">"""
        val id = onMain { windows.store.open(url = "data:text/html;base64," + Base64.getEncoder().encodeToString(html.toByteArray()), window = first.id) }
        eventually("the page is there", { "${tab(id).state.value}" }) { true.takeIf { tab(id).state.value.run { title == "halves" && !isLoading } && covers(first) == 0 } }
        first.clearForPage()
        checkNotNull(waitFor { true.takeIf { automation.takeScreenshot().copy(Bitmap.Config.ARGB_8888, false).hasBothHalves() } }) { "the page is not on the screen" }
        onMain { assertTrue(first.findViewById<View>(Shell.id.browserMore).performLongClick()) }
        val picture = eventually("the picture behind the menu") { first.menu()?.takeIf { it.isOpen }?.let(GlassForTests::behind)?.copy(Bitmap.Config.ARGB_8888, false) }
        assertTrue("left %08X, right %08X".format(picture.getPixel(picture.width / 4, picture.height / 4), picture.getPixel(picture.width * 3 / 4, picture.height / 4)), picture.hasBothHalves())
    }
}
