package com.plainbrowser.core.browsercore

import kotlin.math.max

/**
 * A page's text as Listen to Page reads it: the title, then the paragraphs, each cut into sentences. A sentence is what the voice speaks in one go
 * and a place it can go back to. It is the text of a page, so it is never written to a log.
 */
class ListenScript private constructor(
    val sentences: List<Sentence>,
    /** Where the first sentence of each paragraph is, in order. */
    val paragraphStarts: List<Int>,
    val characterCount: Int,
) {
    /**
     * @property paragraph the one it belongs to; the title is paragraph 0 when there is one.
     * @property offset how many characters stand before it in the whole script, for the progress on the lock screen.
     */
    data class Sentence(val text: String, val paragraph: Int, val offset: Int) {
        override fun toString() = "Sentence(${text.length} units, paragraph $paragraph, offset $offset)"
    }

    val isEmpty: Boolean get() = sentences.isEmpty()

    /** The first sentence of the paragraph after the one that [index] is in; null in the last one. */
    fun nextParagraph(index: Int): Int? = sentences.getOrNull(index)?.let { paragraphStarts.getOrNull(it.paragraph + 1) }

    /**
     * Back, as a player's Previous: to the start of the paragraph that [index] is in, or from its first sentence to the start of the one before. The
     * first stays the first.
     */
    fun previousParagraph(index: Int): Int {
        val paragraph = (sentences.getOrNull(index) ?: return 0).paragraph
        val start = paragraphStarts[paragraph]
        return if (index > start) start else paragraphStarts[max(0, paragraph - 1)]
    }

    /** How far into the script [index] begins, from 0 to 1. */
    fun progress(index: Int): Double {
        val sentence = sentences.getOrNull(index)
        return if (sentence == null || characterCount == 0) 0.0 else sentence.offset.toDouble() / characterCount
    }

    /** How long the script is likely to take at normal pace, and how much of that lies before the place, in seconds. */
    data class Times(val elapsed: Double, val duration: Double)

    fun estimatedTimes(index: Int) = Times(seconds(sentences.getOrNull(index)?.offset ?: 0, 1.0), seconds(characterCount, 1.0))

    override fun toString() = "ListenScript(${sentences.size} sentences, $characterCount characters)"

    companion object {
        /**
         * @param title read first, unless the text already begins with it.
         * @param text paragraphs with an empty line between them.
         * @param language the language that Plain speaks ("en", "es"), whose abbreviations end no sentence, whatever the page is in: as on the iPhone.
         * @param maxSentenceLength a longer sentence is cut at a space into parts.
         */
        fun of(title: String?, text: String, language: String = "en", maxSentenceLength: Int = FixedChoices.listenMaxSentenceLength): ListenScript {
            val paragraphs = text.split("\n\n").map(::inOneLine).filter { it.isNotEmpty() }.toMutableList()
            val head = title?.let(::inOneLine).orEmpty()
            if (head.isNotEmpty() && paragraphs.firstOrNull()?.let { isOneName(it, head) } != true) paragraphs.add(0, head)
            val breaks = SentenceBreaks.of(language)
            val sentences = ArrayList<Sentence>()
            val starts = ArrayList<Int>()
            var offset = 0
            for (paragraph in paragraphs) {
                starts += sentences.size
                for (part in sentences(paragraph, breaks).flatMap { split(it, maxSentenceLength) }) {
                    sentences += Sentence(part, starts.size - 1, offset)
                    offset += part.characterCount() + 1
                }
            }
            return ListenScript(sentences, starts, max(0, offset - 1))
        }

        /** How many seconds it takes to read so many characters, by estimate. */
        fun seconds(characters: Int, speed: Double): Double = characters / (FixedChoices.listenCharactersPerSecond * max(speed, 0.1))

        /** White space of any length, line breaks too, as one space. */
        internal fun inOneLine(text: String): String = text.splitToWords().joinToString(" ")

        internal fun sentences(paragraph: String, breaks: SentenceBreaks): List<String> =
            breaks.cut(paragraph).map { it.swiftTrimmed() }.filter { it.isNotEmpty() }.ifEmpty { listOf(paragraph) }

        /** [sentence] in parts of at most [limit] characters, each cut at its last space. A longer word is cut where it reaches the limit. */
        internal fun split(sentence: String, limit: Int): List<String> {
            if (limit <= 0 || sentence.length <= limit) return listOf(sentence)
            val characters = sentence.characters()
            if (characters.size <= limit) return listOf(sentence)
            val parts = ArrayList<String>()
            var start = 0
            while (characters.size - start > limit) {
                val end = start + limit
                val cut = (end - 1 downTo start).firstOrNull { characters[it] == " " } ?: end
                characters.subList(start, cut).joinToString("").swiftSpacesTrimmed().let { if (it.isNotEmpty()) parts += it }
                start = cut
                while (start < characters.size && characters[start] == " ") start++
            }
            if (start < characters.size) parts += characters.subList(start, characters.size).joinToString("")
            return parts
        }
    }
}
