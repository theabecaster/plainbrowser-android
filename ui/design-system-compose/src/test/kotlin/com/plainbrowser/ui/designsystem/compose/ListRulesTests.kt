package com.plainbrowser.ui.designsystem.compose

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of a sheet's rows (FeatureUI/Style.swift). */
class ListRulesTests {
    @Test fun aRowsTimeStandsBesideItsTitleOnlyWhereBothHaveRoom() {
        assertEquals(TimedRowShape.OneLine, TimedRowShape.of(width = 320f, isLargest = false))
        assertEquals(TimedRowShape.TimeBesideDetail, TimedRowShape.of(width = 319f, isLargest = false))
        assertEquals("large text has a line for each", TimedRowShape.Stacked, TimedRowShape.of(width = 600f, isLargest = true))
        assertEquals(TimedRowShape.Stacked, TimedRowShape.of(width = 200f, isLargest = true))
    }

    /** Body text by Android's own tables: 26.8 dp at 180 %, 29 at 200 %. */
    @Test fun aValueStandsUnderItsNameFromTheStepThatIsTheIPhonesFirstLargest() =
        assertEquals(listOf(false, false, false, true), listOf(1f, 1.5f, 1.8f, 2f).map { valueStandsUnder(Density(3f, it)) })

    @Test fun onlyAValueWithALongWordMayBreakInsideOne() {
        for (long in listOf("Contraseñas", "Notificaciones y sonidos", "Almacenamiento")) assertTrue(long, Hyphenation.mayBreak(long))
        for (whole in listOf("Sistema", "nytimes.example", "@someone_long", "1.0.1", "", "Descargas", "un nytimes.example almacenamiento")) assertFalse(whole, Hyphenation.mayBreak(whole))
    }
}
