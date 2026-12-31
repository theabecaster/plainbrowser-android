package com.plainbrowser.ui.shell

import com.plainbrowser.ui.shell.FieldOption.Clear
import com.plainbrowser.ui.shell.FieldOption.Copy
import com.plainbrowser.ui.shell.FieldOption.Mic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The field's trailing options: a change moves in order. What leaves fades, what stays slides to its place, what is new arrives. */
class FieldOptionsMotionTests {
    private val motion = FieldOptionsMotion()
    private fun ink(option: FieldOption) = motion.ink(option)
    private fun at(milliseconds: Int) = motion.at(milliseconds / 1000.0)

    @Test fun withoutAMotionEachIsInItsPlaceAtOnce() {
        motion.show(listOf(Clear, Mic))
        assertEquals(listOf(1.0, 1.0, 0.0), listOf(ink(Clear), ink(Mic), ink(Copy)))
        assertEquals(listOf(0.0, 1.0), listOf(motion.place(Clear), motion.place(Mic)))
        motion.show(emptyList())
        assertEquals(listOf(0.0, 0.0), listOf(ink(Clear), ink(Mic)))
    }

    @Test fun whatIsNewArrivesOnceTheOldOneHasLeft() {
        motion.show(listOf(Copy))
        val whole = motion.change(listOf(Clear))
        assertEquals("80 ms out, 120 ms in", 0.2, whole, 1e-9)
        at(40)
        assertEquals("a straight fade", 0.5, ink(Copy), 1e-9)
        assertEquals("never both", 0.0, ink(Clear), 0.0)
        at(80)
        assertEquals(0.0, ink(Copy), 1e-9)
        at(140)
        assertTrue(ink(Clear) > 0.5 && ink(Clear) < 1)
        at(200)
        assertEquals(1.0, ink(Clear), 0.0)
    }

    @Test fun theFirstOneWaitsForNothing() {
        assertEquals(0.12, motion.change(listOf(Clear)), 1e-9)
        at(60)
        assertTrue(ink(Clear) > 0.5)
    }

    @Test fun whatStaysSlidesAndNeverPastItsPlace() {
        motion.show(listOf(Clear, Mic))
        val whole = motion.change(listOf(Mic))
        at(80)
        assertEquals(1.0, motion.place(Mic), 1e-9)
        val places = (80..(whole * 1000).toInt() step 8).map { at(it); motion.place(Mic) }
        assertTrue("$places", places.zipWithNext().all { (a, b) -> b <= a } && places.last() >= 0)
        motion.at(whole)
        assertEquals(0.0, motion.place(Mic), 0.0)
        assertEquals("it is whole all the way", 1.0, ink(Mic), 0.0)
    }

    /** Every part starts from what is on the screen, so a change in the middle of another turns it around. */
    @Test fun aChangeInTheMiddleOfAnotherTurnsItAround() {
        motion.show(listOf(Copy))
        motion.change(listOf(Clear))
        at(40)
        val seen = ink(Copy)
        motion.change(listOf(Copy))
        at(0)
        assertEquals("nothing jumps", seen, ink(Copy), 1e-9)
        val inks = (0..200 step 8).map { at(it); ink(Copy) }
        assertTrue("$inks", inks.zipWithNext().all { (a, b) -> b >= a })
        at(200)
        assertEquals(1.0, ink(Copy), 0.0)
        assertEquals(0.0, ink(Clear), 0.0)
    }

    /** One that turns off first holds back what leaves. */
    @Test fun whatLeavesWaitsForAButtonThatTurnsOff() {
        motion.show(listOf(Mic))
        motion.change(listOf(Clear), after = 0.1)
        at(100)
        assertEquals(1.0, ink(Mic), 0.0)
        at(180)
        assertEquals(0.0, ink(Mic), 1e-9)
    }

    /** By the size of text, never nearer to the field's edge than 4 dp, and with a gap to the disc in the next target. */
    @Test fun oneRuleSizesEveryDisc() {
        for (height in listOf(44.0, 48.0, 56.0)) for (scale in listOf(0.85, 1.0, 1.3, 2.0)) {
            val side = FieldOptionsMotion.side(scale, height)
            assertTrue("$height, $scale: $side", side in 28.0..40.0 && side <= height - 8)
        }
        assertEquals(40.0, FieldOptionsMotion.side(1.0, 48.0), 0.0)
        assertEquals(36.0, FieldOptionsMotion.side(1.0, 44.0), 0.0)
        assertEquals(34.0, FieldOptionsMotion.side(0.7, 48.0), 0.0)
    }

    @Test fun onlyWhatIsSeenTakesATouch() {
        motion.show(listOf(Clear))
        assertEquals(Clear, motion.touched(places = 0.5))
        assertEquals("the text's", null, motion.touched(places = 1.5))
        motion.change(listOf(Copy))
        at(20)
        assertEquals("what leaves takes none, what is still to come neither", null, motion.touched(places = 0.5))
        at(200)
        assertEquals(Copy, motion.touched(places = 0.5))
        motion.show(emptyList())
        assertEquals(null, motion.touched(places = 0.5))
    }
}
