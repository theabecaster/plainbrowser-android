package com.plainbrowser.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The keyboard has "g", the field "gi": nothing that it sends may lose or double a letter. */
class WordApartTests {
    private val word = WordApart("g", "gi")

    private fun assertNext(sent: String, ours: String, from: WordApart = word) = assertEquals(sent, ours, from.next(sent)?.ours)

    @Test fun aLetterMoreGoesAfterOurs() = assertNext("gt", "git")

    @Test fun theSameWordChangesNothing() = assertNext("g", "gi")

    @Test fun aLetterLessTakesOneOfOurs() = assertNext("", "g")

    @Test fun lettersThatComeAndGoStayInStep() {
        var now = word
        for ((sent, ours) in listOf("gt" to "git", "gth" to "gith", "gt" to "git", "g" to "gi")) {
            assertNext(sent, ours, now)
            now = now.next(sent)!!
        }
    }

    @Test fun aCorrectedWordStandsForOurs() = assertNext("Gut", "Gut", WordApart("gt", "git"))

    @Test fun anotherWordIsNotOurs() = assertNull(word.next("t"))
}
