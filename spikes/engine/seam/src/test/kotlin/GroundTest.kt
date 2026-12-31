package com.plainbrowser.spike.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GroundTest {
    private val ground = Ground()

    @Test fun `a new tab shows its ground`() = assertTrue(ground.isShown)

    @Test fun `the ground stays through the commit`() {
        ground.committed()
        assertTrue(ground.isShown)
    }

    @Test fun `the first drawing after the commit takes it away`() {
        ground.committed()
        ground.painted()
        assertFalse(ground.isShown)
    }

    @Test fun `a drawing of the empty start page does not`() {
        ground.painted()
        assertTrue(ground.isShown)
        ground.committed()
        assertTrue(ground.isShown)
    }

    @Test fun `the next page in the tab comes without a ground`() {
        ground.committed()
        ground.painted()
        ground.committed()
        assertFalse(ground.isShown)
    }

    @Test fun `a dead page gives the ground back until the next one is drawn`() {
        ground.committed()
        ground.painted()
        ground.gone()
        assertTrue(ground.isShown)
        ground.painted()
        assertTrue(ground.isShown)
        ground.committed()
        ground.painted()
        assertFalse(ground.isShown)
    }

    @Test fun `black in private tabs, paper in the others`() {
        assertEquals("ff000000", Integer.toHexString(Ground.color(isPrivate = true)))
        assertEquals("fffff6e6", Integer.toHexString(Ground.color(isPrivate = false)))
    }
}
