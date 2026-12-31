package com.plainbrowser.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which composing text counts as plain typing. Many Android keyboards compose every Latin word, so composing alone says nothing. */
class ComposingTests {
    private fun foreign(text: String, script: String?) = Composing.isForeign(text, script)

    @Test fun aWordInTheKeyboardsOwnAlphabetIsTyping() {
        for ((text, script) in listOf("git" to "Latn", "\u00E9co" to "Latn", "\u044F\u043D\u0434" to "Cyrl", "\u03B1\u03B8" to "Grek"))
            assertEquals("$text, $script", false, foreign(text, script))
    }

    @Test fun lettersOnTheirWayToAnotherScriptAreNot() {
        for (script in listOf("Jpan", "Hans", "Hant", "Kore", "Deva", "Arab", "Thai", "Cyrl")) assertEquals(script, true, foreign("gi", script))
    }

    @Test fun textOfAnotherScriptIsNotWhateverTheKeyboardSays() {
        for (text in listOf("\u304E", "\u30AE", "\u6280", "\u3131", "\uAE30", "\u0917", "g\u304E")) {
            for (script in listOf("Latn", "Jpan", "Kore", null)) assertEquals("$text, $script", true, foreign(text, script))
        }
    }

    @Test fun aKeyboardThatDoesNotSayItsLanguageIsJudgedByTheText() = assertEquals(false, foreign("git", null))

    @Test fun signsAndDigitsBelongToEveryScript() {
        assertEquals(false, foreign("news1.a-b", "Latn"))
        assertEquals(false, foreign("123", "Jpan"))
        assertEquals(false, foreign("", "Jpan"))
    }
}
