package com.plainbrowser.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.testing.phone.PhoneSettings
import com.plainbrowser.ui.designsystem.MotionPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A page that was scrolled leaves its tab's picture by a copy of the window, as one under the whole bar does: canvas, map and film are only in that. */
@RunWith(AndroidJUnit4::class)
class BarAndTabPicturesOnThePhoneTest : BarAndPageTest() {
    private val html = """<!doctype html><meta name=viewport content="width=device-width"><title>heron</title><body style="margin:0;height:9000px;background:linear-gradient(#f00 50%,#00f 50%) fixed">"""

    /** Scrolled by [scroll], the page leaves for another tab. Its picture is the window's, red above and blue below to its last row. */
    private fun isCopied(at: Rest, scroll: Finger.() -> Unit) = onPage(html = html) { id, _ -> isCopied(id, at, scroll) }

    private fun isCopied(id: TabID, at: Rest, scroll: Finger.() -> Unit) {
        onMain { first.web!!.run { isVerticalScrollBarEnabled = false; invalidate() } }
        Finger().scroll()
        assertEquals(at, rest())
        val camera = onMain { services.browser().camera }
        val before = onMain { camera.copied to camera.drawn }
        val shape = onMain { first.web!!.run { width to height } }
        val _ = onMain { windows.store.open(url = page("ibis"), window = first.id) }
        isThePage(soft(id), shape)
        assertEquals("copies, and pages that drew themselves", 1 to 0, onMain { camera.copied - before.first to camera.drawn - before.second })
    }

    private fun isThePage(picture: Bitmap, shape: Pair<Int, Int>) {
        val (width, height) = shape
        assertEquals("its own shape", picture.width * height / width.toFloat(), picture.height.toFloat(), 2f)
        for ((y, colour) in listOf(2 to Color.RED, picture.height * 2 / 5 to Color.RED, picture.height * 3 / 5 to Color.BLUE, picture.height - 3 to Color.BLUE)) {
            val seen = picture.getPixel(picture.width / 2, y)
            assertTrue("row $y of ${picture.height}: ${Integer.toHexString(seen)}", Color.red(seen) > 230 == (colour == Color.RED) && Color.blue(seen) > 230 == (colour == Color.BLUE))
        }
    }

    private fun soft(id: TabID): Bitmap = eventually("its picture") { services.browser().pictures.cached(id) }.copy(Bitmap.Config.ARGB_8888, false)

    /** With less movement the old bar dissolves over a page that is there already. Whoever leaves in that time takes none of it along. */
    @Test fun aBarThatDissolvesIsInNoPicture() {
        assumeTrue(PhoneSettings.isEmulator)
        PhoneSettings.set("global", "animator_duration_scale", "0")
        try {
            eventually("less movement") { true.takeIf { MotionPolicy.reduces } }
            for (frames in listOf(3, 6, 60)) onPage(html = html) { id, _ ->
                onMain { first.web!!.run { isVerticalScrollBarEnabled = false; invalidate() } }
                Finger().goes(down = -260.0, steps = 6).leaves()
                repeat(frames) { frame() }
                val shape = onMain { first.web!!.run { width to height } }
                val _ = onMain { windows.store.open(url = page("ibis"), window = first.id) }
                isThePage(soft(id), shape)
            }
        } finally {
            PhoneSettings.putBack { set("global", "animator_duration_scale", "1.0") }
            eventually("motion is on again") { true.takeIf { !MotionPolicy.reduces } }
        }
    }

    @Test fun withTheWholeBarItIsCopied() = isCopied(Rest.Whole) { leaves() }

    @Test fun withThePillItIsCopied() = isCopied(Rest.Small) { goes(down = -90.0, steps = 20).run { stands(); leaves() } }

    @Test fun withTheBarAwayItIsCopied() = isCopied(Rest.Away) { goes(down = -260.0, steps = 6).leaves() }
}
