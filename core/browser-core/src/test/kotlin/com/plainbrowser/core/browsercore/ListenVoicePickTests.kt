package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.ListenVoicePick.Voice
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Swift: `ListenVoicePickTests`. */
class ListenVoicePickTests {
    private val voices = listOf(
        Voice("us", "en-US", 1), Voice("us.premium", "en-US", 3), Voice("gb", "en-GB", 2), Voice("bells", "en-US", 3, isNovelty = true),
        Voice("fr", "fr-FR", 1), Voice("ptbr", "pt-BR", 1), Voice("ptpt", "pt-PT", 2), Voice("tw", "zh-TW", 1), Voice("cn", "zh-CN", 1),
    )

    private fun voice(language: String?, vararg preferred: String, systemDefault: String? = null) =
        ListenVoicePick.voice(language, voices, preferred.toList(), systemDefault)

    @Test fun thePagesLanguageInTheReadersAccent() {
        assertEquals("gb", voice("en", "en-GB"))
        assertEquals("us", voice("en", "es-MX", systemDefault = "us"), "no accent of the user's: the system's default voice for it")
        assertEquals("us.premium", voice("en", "es-MX"), "else the best")
        assertEquals("ptbr", voice("pt-BR", "pt-PT"), "the page's own region first")
        assertEquals("fr", voice("fr", "en-US"))
    }

    @Test fun noveltyVoicesAndOtherScriptsAreNeverPicked() {
        assertNull(ListenVoicePick.voice("en-US", listOf(Voice("bells", "en-US", 3, isNovelty = true)), emptyList()))
        assertEquals("tw", voice("zh-Hant"))
        assertEquals("cn", voice("zh-Hans"))
    }

    @Test fun unknownOrMissingLanguageFallsBackToTheSystem() {
        assertNull(voice(null, "en-US"))
        assertNull(voice("sw", "en-US"))
        assertEquals("de-AT", ListenVoicePick.language(recognized = null, page = "de-AT"))
        assertEquals("fr", ListenVoicePick.language(recognized = "fr", page = "en"), "the text wins over what the page says")
        assertNull(ListenVoicePick.language(recognized = null, page = "x-default"))
        assertEquals("TW", ListenVoicePick.region("zh-Hant-TW"))
        assertEquals("419", ListenVoicePick.region("es-419"))
        assertNull(ListenVoicePick.region("en"))
    }
}
