package com.plainbrowser.platform.android

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechLanguageTests {
    private fun of(wanted: String, vararg there: String) = SpeechLanguage.of(Locale.forLanguageTag(wanted), there.toList())

    @Test fun theRegionFirstThenTheLanguage() {
        assertEquals("es-MX", of("es-MX", "es-ES", "es-MX"))
        assertEquals("es-ES", of("es-MX", "en-US", "es-ES", "es-US"))
        assertNull(of("es-MX", "en-US", "pt-BR"))
    }

    @Test fun aLanguageWithoutARegionTakesAny() = assertEquals("en-GB", of("en", "en-GB"))

    @Test fun chineseKeepsItsWayOfWriting() {
        assertEquals("cmn-Hans-CN", of("zh-Hans-CN", "cmn-Hant-TW", "cmn-Hans-CN"))
        assertEquals("zh-TW", of("zh-Hant-HK", "zh-CN", "zh-TW"))
        assertNull(of("zh-Hant-TW", "zh-CN"))
    }

    @Test fun norwegianHasTwoNames() = assertEquals("no-NO", of("nb-NO", "no-NO"))
}
