package com.plainbrowser.ui.shell

import com.plainbrowser.ui.shell.FocusRimMotion.Entrance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The search field's border comes out of the place the finger touched, in its own time, and leaves before the field lands. */
class FocusRimTests {
    private var entrance = Entrance.Bloom
    private val rim = FocusRimMotion { entrance }

    @Test fun itGrowsFromTheFingerInItsOwnTime() {
        for (origin in listOf(0.0, 0.25, 0.5, 1.0)) {
            val rim = FocusRimMotion { entrance }
            rim.comes()
            rim.setProgress(0.0, isMoving = true)
            rim.setProgress(1.0, isMoving = true)
            assertTrue(rim.takesGrowth())
            assertFalse("once", rim.takesGrowth())
            assertEquals(1.0, rim.ink, 0.0)
            val whole = FocusRimMotion.veil(origin, width = 360.0, share = 1.0)
            assertTrue("solid to the left end", whole.start + FocusRimMotion.SOFT_END <= 0)
            assertTrue("solid to the right end", whole.end - FocusRimMotion.SOFT_END >= 360)
            for (share in listOf(0.0, 0.3, 0.7, 1.0)) FocusRimMotion.veil(origin, 360.0, share).let {
                assertEquals("its middle stays under the finger", origin * 360, (it.start + it.end) / 2, 1e-9)
                assertTrue(it.soft <= (it.end - it.start) / 2 + 1e-9 && it.soft <= FocusRimMotion.SOFT_END)
            }
            // The field arrives first: that ends nothing.
            rim.setProgress(1.0, isMoving = false)
            assertTrue(rim.mayGrow)
            rim.leaves(1.0)
            rim.setProgress(0.0, isMoving = false)
            assertEquals(0.0, rim.ink, 0.0)
            assertFalse("closed: nothing is left", rim.mayGrow)
        }
    }

    @Test fun itFadesOnTheWayOutAndComesBackAsItWent() {
        rim.setProgress(1.0, isMoving = false)
        rim.leaves(1.0)
        rim.setProgress(1.0, isMoving = true)
        assertEquals(1.0, rim.ink, 0.0)
        rim.setProgress(0.7, isMoving = true)
        assertTrue(rim.ink > 0 && rim.ink < 1)
        // Turned around while it is still seen: no second growth.
        rim.comes()
        assertFalse(rim.takesGrowth())
        rim.setProgress(0.95, isMoving = true)
        assertEquals(1.0, rim.ink, 0.0)
        for (step in 0..4) {
            rim.setProgress(step / 20.0, isMoving = true)
            assertEquals("never on the pill as it lands", 0.0, rim.ink, 0.0)
        }
        // Turned around once it is gone: it runs again.
        rim.comes()
        rim.setProgress(0.6, isMoving = true)
        assertTrue(rim.takesGrowth())
        assertEquals(1.0, rim.ink, 0.0)
    }

    /** A finger takes the field all the way down and up again: the border is the way it was at every place, never whole on a pill that is almost closed. */
    @Test fun aFingerTakesItToAnEndAndBack() {
        rim.setProgress(1.0, isMoving = false)
        rim.leaves(1.0, isHeld = true)
        for (progress in listOf(0.5, 0.0, 0.1, 0.5, 1.0, 0.5)) {
            rim.setProgress(progress, isMoving = false)
            assertEquals("at $progress", FocusRimMotion.leaving(progress, from = 1.0), rim.ink, 0.001)
        }
        // Let go open: it stands whole, and the next time runs as ever.
        rim.comes()
        rim.setProgress(1.0, isMoving = false)
        assertEquals(1.0, rim.ink, 0.0)
    }

    @Test fun highContrastIsWholeAtOnceAndAPlainPhoneFades() {
        assertEquals(Entrance.AtOnce, FocusRimMotion.entrance(isHighContrast = true, isPlain = false))
        assertEquals(Entrance.AtOnce, FocusRimMotion.entrance(isHighContrast = true, isPlain = true))
        assertEquals(Entrance.Fade, FocusRimMotion.entrance(isHighContrast = false, isPlain = true))
        assertEquals(Entrance.Bloom, FocusRimMotion.entrance(isHighContrast = false, isPlain = false))
        entrance = Entrance.AtOnce
        rim.comes()
        rim.setProgress(0.12, isMoving = true)
        assertEquals(1.0, rim.ink, 0.0)
        assertFalse(rim.takesGrowth())
        // Asked again only as it leaves an end: a setting may change while it is open.
        entrance = Entrance.Fade
        rim.setProgress(0.5, isMoving = true)
        assertEquals(1.0, rim.ink, 0.0)
        rim.setProgress(0.0, isMoving = false)
        rim.setProgress(0.5, isMoving = true)
        assertEquals(0.5, rim.ink, 0.0)
    }
}
