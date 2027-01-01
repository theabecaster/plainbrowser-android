package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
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

    /** As on the iPhone: a sheet by day leaves white light, and at night too. */
    @Test fun aSheetOverWhiteLeavesTheSignsDark() {
        for (veil in listOf(0x33000000, 0x7A000000)) signs.run { over(white, veil, night); veiled(1f, 0f) }
        assertEquals(listOf(false), told)
    }

    /** By day the field's veil is as strong as a sheet's, and has a colour. */
    @Test fun eachHasItsOwnVeil() {
        val ground = 0xFFA0A0A0.toInt()
        signs.over(ground, sheetVeil = 0x10000000, fieldVeil = night)
        signs.veiled(1f, 0f)
        assertEquals(listOf(false), told)
        signs.veiled(0f, 1f)
        assertEquals(listOf(false, true), told)
        signs.over(ground, sheetVeil = night, fieldVeil = 0x10000000)
        assertEquals(listOf(false, true, false), told)
        signs.veiled(1f, 0f)
        assertEquals(listOf(false, true, false, true), told)
        // The same strength of white does not darken.
        signs.over(ground, sheetVeil = 0x66FFFFFF, fieldVeil = night)
        assertEquals(listOf(false, true, false, true, false), told)
    }

    /** White over the page and then black is dark, and black and then white is not. */
    @Test fun aSheetLiesOverTheField() {
        signs.over(gray, sheetVeil = 0xB3000000.toInt(), fieldVeil = 0xE6FFFFFF.toInt())
        signs.veiled(1f, 1f)
        assertEquals(listOf(false, true), told)
    }

    /** A sheet comes, a finger holds it almost out of the window, and it comes back. */
    @Test fun theyTurnOnTheWayOfASheet() {
        signs.over(gray, night, 0)
        for (sheet in listOf(0f, 0.2f, 0.6f, 1f, 0.7f, 0.1f, 0.05f, 0.9f)) signs.veiled(sheet, 0f)
        assertEquals(listOf(false, true, false, true), told)
    }

    @Test fun mostGroundsNeverTurn() {
        signs.over(white, night, 0)
        for (step in 0..10) signs.veiled(step / 10f, 0f)
        signs.over(0xFF101418.toInt(), night, 0)
        for (step in 0..10) signs.veiled(step / 10f, 0f)
        assertEquals(listOf(false, true), told)
    }

    /** One of the two alone leaves this ground light. */
    @Test fun aSheetOverTheOpenFieldIsDarkerThanEither() {
        signs.over(0xFFC0C0C0.toInt(), 0x40000000, 0x40000000)
        signs.veiled(1f, 0f)
        signs.veiled(0f, 1f)
        assertEquals(listOf(false), told)
        signs.veiled(1f, 1f)
        assertEquals(listOf(false, true), told)
    }

    /** A held row's menu over its sheet: this ground is light under either of them. */
    @Test fun aHeldRowsMenuDimsTheSheetsGroundOnceMore() {
        signs.over(0xFFC0C0C0.toInt(), 0x40000000, 0)
        signs.veiled(1f, 0f)
        signs.veiled(0f, 0f, menu = 1f)
        assertEquals(listOf(false), told)
        signs.veiled(1f, 0f, menu = 1f)
        signs.veiled(1f, 0f)
        assertEquals(listOf(false, true, false), told)
    }

    @Test fun anotherGroundOrAnotherVeilUnderAnOpenSheetIsAnotherMatter() {
        signs.over(white, night, 0)
        signs.veiled(1f, 0f)
        signs.over(gray, night, 0)
        assertEquals(listOf(false, true), told)
        signs.over(gray, 0x10000000, 0)
        assertEquals(listOf(false, true, false), told)
    }

    @Test fun whoeverBeginsToListenHearsHowItIs() {
        signs.over(gray, night, 0)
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
