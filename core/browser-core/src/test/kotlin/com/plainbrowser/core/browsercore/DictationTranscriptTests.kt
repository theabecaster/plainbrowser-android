package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The iPhone's DictationTranscriptTests. Android gives no times of the words: what it marks as over is told apart by the mark, and never replaced. */
class DictationTranscriptTests {
    private data class Heard(val text: String, val ends: Boolean = false, val afterPause: Boolean = false)

    private fun text(vararg results: Heard) = DictationTranscript().apply { for (it in results) hear(it.text, it.ends, it.afterPause) }.text

    @Test fun resultsReplaceEachOtherWhileSomeoneSpeaks() =
        assertEquals("weather in Lima", text(Heard("whether"), Heard("weather in"), Heard("weather in Lima")))

    @Test fun aRecogniserThatStartsOverAfterAMarkedPauseAdds() =
        assertEquals("Best ramen near the station", text(Heard("best ramen"), Heard("Best ramen", ends = true), Heard("near", afterPause = true), Heard("near the station")))

    @Test fun aRepeatedFirstWordKeepsTheUtteranceBefore() {
        assertEquals("hello hello world", text(Heard("hello", ends = true), Heard("hello", afterPause = true), Heard("hello world"), Heard("hello world", ends = true)))
        assertEquals("bora bora bora", text(Heard("bora", ends = true), Heard("bora bora")), "without a pause too")
    }

    /** Whether it is the same said again nobody can tell, so nothing goes. */
    @Test fun whatIsOverStaysWhateverComes() =
        assertEquals("best ramen best rahmen near me", text(Heard("best ramen", ends = true), Heard("best rahmen near me", afterPause = true)))

    @Test fun aRecogniserThatRunsOnWithNoMarkRepeatsNothing() =
        assertEquals("Best ramen, near the station", text(Heard("best ramen"), Heard("Best ramen, near the station", afterPause = true)))

    /** A segmented session marks each part, and the next one may follow at once. */
    @Test fun aMarkKeepsItsWordsWithoutAPause() = assertEquals("best ramen near the station", text(Heard("best ramen", ends = true), Heard("near the station")))

    @Test fun aRecogniserThatStartsOverWithNoMarkAdds() =
        assertEquals("best ramen near the station", text(Heard("best ramen near"), Heard("the", afterPause = true), Heard("the station")))

    @Test fun aLongerPhraseAfterAPauseTakesNothingAway() = assertEquals("weather in New York", text(Heard("weather"), Heard("in New York", afterPause = true)))

    @Test fun aCorrectionThatMovesEveryWordReplaces() {
        assertEquals("I'm looking for coffee near me", text(Heard("I am looking for coffee"), Heard("I'm looking for coffee near me", afterPause = true)))
        assertEquals("the weather in Boston tomorrow", text(Heard("weather in Boston"), Heard("the weather in Boston tomorrow", afterPause = true)))
        assertEquals("best ramen the best pizza", text(Heard("best ramen"), Heard("the best pizza", afterPause = true)))
    }

    @Test fun aLanguageWithNoSpacesKeepsItsWords() {
        for ((first, more, later) in listOf(Triple("今天", "今天天气", "上海"), Triple("東京の", "東京の天気", "ラーメン"), Triple("ร้าน", "ร้านอาหาร", "ใกล้ฉัน"))) {
            assertEquals(more, text(Heard(first), Heard(more, afterPause = true)), "it ran on")
            assertEquals(more + later, text(Heard(more), Heard(later, afterPause = true)), "it started over")
        }
    }

    @Test fun aToneBelongsToItsLetter() = assertEquals(listOf("ร้", "า", "น"), DictationTranscript().apply { hear("ร้าน") }.words)

    @Test fun punctuationIsNoNewWord() {
        val transcript = DictationTranscript().apply { hear("best ramen") }
        val words = transcript.words
        transcript.hear("Best ramen.")
        assertEquals(words, transcript.words)
    }

    @Test fun aLateCorrectionOfTheSameWordsReplacesThem() {
        assertEquals("best ramen near the station", text(Heard("best ramen"), Heard("best ramen near the station", afterPause = true)))
        assertEquals("best rahmen", text(Heard("best ramen"), Heard("best rahmen", afterPause = true)))
    }

    @Test fun aNewRecogniserAddsEvenTheSameWords() {
        val transcript = DictationTranscript().apply { hear("bora") }
        transcript.settle()
        transcript.hear("Bora Bora")
        assertEquals("bora Bora Bora", transcript.text)
    }

    @Test fun anEmptyResultTakesNothingAway() =
        assertEquals("trail shoes", text(Heard("trail shoes"), Heard("", ends = true, afterPause = true), Heard(" ", afterPause = true)))
}
