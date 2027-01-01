package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StatusSignsTests {
    private val white = 0xFFFFFFFF.toInt()
    private val gray = 0xFF999999.toInt()
    private val night = 0x66000000
    private val told = ArrayList<Boolean>()
    private val signs = StatusSigns().apply { changed = { told += it } }

    @Test fun aVeilIsSeenWithWhatItLiesOver() {
        assertEquals(white, PageGround.under(0x000000, 0.0, white))
        assertEquals(0xFF102030.toInt(), PageGround.under(0x102030, 1.0, white))
        assertEquals(0xFF804000.toInt(), PageGround.under(0xFF0000, 0.5, 0xFF008000.toInt()))
    }

    @Test fun eachGroundTurnsAtItsOwnStrength() {
        assertEquals(0.0, PageGround.turnsAt(night, 0xFF101418.toInt()))
        for (ground in listOf(white, gray, 0xFF808080.toInt(), 0xFFFFD000.toInt())) {
            val at = PageGround.turnsAt(night, ground)
            assertTrue(PageGround.isDark(PageGround.under(night, at, ground)), ground.toUInt().toString(16))
            assertFalse(PageGround.isDark(PageGround.under(night, at - 0.005, ground)), ground.toUInt().toString(16))
        }
    }

    /** A sheet comes, a finger holds it almost out of the window, and it comes back. */
    @Test fun theyTurnOnTheWayOfASheet() {
        signs.over(gray, night)
        for (sheet in listOf(0f, 0.2f, 0.6f, 1f, 0.7f, 0.1f, 0.05f, 0.9f)) signs.veiled(sheet, 0f)
        assertEquals(listOf(false, true, false, true), told)
    }

    @Test fun mostGroundsNeverTurn() {
        signs.over(white, night)
        for (step in 0..10) signs.veiled(step / 10f, 0f)
        signs.over(0xFF101418.toInt(), night)
        for (step in 0..10) signs.veiled(step / 10f, 0f)
        assertEquals(listOf(false, true), told)
    }

    /** One of the two alone leaves this ground light. */
    @Test fun aSheetOverTheOpenFieldIsDarkerThanEither() {
        signs.over(0xFFC0C0C0.toInt(), 0x40000000)
        signs.veiled(1f, 0f)
        signs.veiled(0f, 1f)
        assertEquals(listOf(false), told)
        signs.veiled(1f, 1f)
        assertEquals(listOf(false, true), told)
    }

    @Test fun anotherGroundOrAnotherVeilUnderAnOpenSheetIsAnotherMatter() {
        signs.over(white, night)
        signs.veiled(1f, 0f)
        signs.over(gray, night)
        assertEquals(listOf(false, true), told)
        signs.over(gray, 0x10000000)
        assertEquals(listOf(false, true, false), told)
    }

    @Test fun whoeverBeginsToListenHearsHowItIs() {
        signs.over(gray, night)
        signs.veiled(1f, 0f)
        val later = ArrayList<Boolean>()
        signs.changed = { later += it }
        assertEquals(listOf(true), later)
        signs.veiled(0f, 0f)
        assertEquals(listOf(true, false), later)
        StatusSigns().changed = { later += it }
        assertEquals(2, later.size)
    }
}
