package com.plainbrowser.app

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.View
import android.view.WindowInsets
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.testing.phone.PhoneSettings
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A phone on its side gives the clock's height to the page. Turns the screen, so only on an emulator. */
@RunWith(AndroidJUnit4::class)
class TurnOnThePhoneTest : PagesTest(hasFieldSheet = false) {
    private val insets get() = first.window.decorView.rootWindowInsets
    private val hasClock get() = insets.isVisible(WindowInsets.Type.statusBars())
    private val camera get() = insets.getInsets(WindowInsets.Type.displayCutout())

    private fun place() = IntArray(2).also(first.area::getLocationInWindow).let { (x, y) -> Rect(x, y, x + first.area.width, y + first.area.height) }

    /** Half a second without a change: the turn's own movement and the bars' are over. */
    private fun rests(): Rect = rests({ onMain { place() } }, frames = 30)

    private fun turn(isWide: Boolean) {
        PhoneSettings.setRotation(isTurned = isWide, automation)
        eventually("the window is turned") { true.takeIf { first.window.decorView.run { width > height } == isWide } }
        val _ = rests()
    }

    private fun picture(name: String) {
        val folder = File(checkNotNull(first.getExternalFilesDir(null)), "bar").apply { mkdirs() }
        File(folder, "$name.png").outputStream().use { check(automation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun onItsSideThePageHasTheClocksHeight() {
        assumeTrue(PhoneSettings.isEmulator)
        HapticsOnThePhoneTest.Site("<!doctype html><meta name=viewport content='width=device-width'><title>heron</title><body style='background:#f6f1e4'><p>A heron.<div style='height:4000px'>").use { site ->
            val address = "http://127.0.0.1:${site.port}/"
            loads(onMain { windows.store.open(url = address, window = first.id) }, address)
            first.clearForPage()
            eventually("the page is drawn") { true.takeIf { covers(first) == 0 } }
            val upright = rests()
            assertTrue("upright it has its clock", onMain { hasClock })
            val sizes = ArrayList<String>()
            val hears = View.OnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ -> "${right - left} by ${bottom - top}".let { if (sizes.lastOrNull() != it) sizes += it } }
            onMain { first.area.addOnLayoutChangeListener(hears) }
            try {
                turn(isWide = true)
                picture("side")
                val side = rests()
                note("upright $upright, side $side, camera ${onMain { camera }}, sizes $sizes")
                assertTrue("the clock is away", !onMain { hasClock })
                assertEquals("the page begins at the upper edge", 0, side.top)
                onMain { assertEquals("beside the camera", camera.left to camera.right, side.left to first.window.decorView.width - side.right) }
                assertEquals("laid out once: $sizes", 1, sizes.size)

                // Pulled in, it lies over the page and goes by itself.
                val middle = onMain { first.window.decorView.width / 2 }
                shell("input swipe $middle 2 $middle 400 200")
                repeat(4) {
                    picture("side-pulled-$it")
                    repeat(30) {
                        frame()
                        assertEquals("the page stays where it is", side, onMain { place() })
                    }
                }

                turn(isWide = false)
                assertTrue("upright it is back", onMain { hasClock })
                assertEquals(upright, onMain { place() })
                assertEquals("once for each way: $sizes", 2, sizes.size)

                turn(isWide = true)
                shell("input keyevent KEYCODE_HOME")
                eventually("the first Home works") { true.takeIf { !first.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) } }
            } finally {
                PhoneSettings.putBack { setRotation(isTurned = false, automation) }
            }
        }
    }
}
