package com.plainbrowser.core.browsercore

import java.time.YearMonth

/** Reads a payment card from the text that a camera recognized on it: the number and the expiry. The view of the camera feeds it lines. */
object CardScan {
    /** @property number digits only, valid for its brand (length and check digit). */
    data class Reading(val number: String, val expiryMonth: Int?, val expiryYear: Int?) {
        override fun toString() = "Reading"
    }

    /** Letters that a camera reads where a card has a digit. */
    private val lookalikes = mapOf(
        'O' to '0', 'o' to '0', 'D' to '0', 'Q' to '0', 'I' to '1', 'l' to '1', '|' to '1', 'i' to '1', 'Z' to '2', 'S' to '5', 's' to '5', 'B' to '8',
        'G' to '6', 'b' to '6',
    )

    /** No card is issued for longer. */
    private const val LONGEST_YEARS = 20

    /**
     * The card in [lines], one recognized text each; null until a whole valid number is there.
     *
     * @param today a date that is past is another one on the card ("member since").
     */
    fun read(lines: List<String>, today: YearMonth): Reading? {
        val number = number(lines) ?: return null
        val expiry = expiry(lines, today)
        return Reading(number, expiry?.monthValue, expiry?.year)
    }

    /** On one line ("4242 4242 4242 4242"), else in groups over several (some cards print four rows of four). */
    private fun number(lines: List<String>): String? =
        (lines + lines.joinToString(" ")).firstNotNullOfOrNull { line -> digitRuns(line).firstOrNull(CardNumber::isValid) }

    /**
     * The runs of digits in [line]. Spaces and dashes inside a run don't count, and a letter that looks like a digit is one only inside a run that is
     * mostly digits already.
     */
    private fun digitRuns(line: String): List<String> {
        val runs = ArrayList<String>()
        val run = StringBuilder()
        var letters = 0
        fun close() {
            // A run that is mostly letters is a word ("SOLIDOS"), not a number that was read wrong.
            if (run.length in 12..19 && letters * 4 <= run.length) runs += run.toString()
            run.clear()
            letters = 0
        }
        for (character in line.characters()) {
            val sign = character.singleOrNull()
            val digit = lookalikes[sign]
            when {
                sign != null && sign in '0'..'9' -> run.append(sign)
                sign == ' ' || sign == '-' -> continue
                digit != null && run.isNotEmpty() -> {
                    run.append(digit)
                    letters++
                }
                else -> close()
            }
        }
        close()
        // A longer run can hold the number with something after it ("4242 4242 4242 4242 03").
        return runs + runs.filter { it.length > 15 }.map { it.take(if (CardBrand.of(it) == CardBrand.Amex) 15 else 16) }
    }

    /** The latest date on the card that is neither past nor further off than any card goes. */
    private fun expiry(lines: List<String>, today: YearMonth): YearMonth? = lines.flatMap { line ->
        val characters = line.characters()
        characters.indices.filter { characters[it] == "/" }.mapNotNull { date(characters, it) }
    }.filter { it >= today && it.year <= today.year + LONGEST_YEARS }.maxOrNull()

    /** Two digits, the slash, two or four digits, with spaces around the slash or not. */
    private fun date(characters: List<String>, slash: Int): YearMonth? {
        fun isSpace(character: String) = character.swiftSpacesTrimmed().isEmpty()
        val monthEnd = (slash - 1 downTo 0).firstOrNull { !isSpace(characters[it]) } ?: return null
        if (monthEnd == 0) return null
        val month = swiftInt(characters[monthEnd - 1] + characters[monthEnd]) ?: return null
        val yearStart = (slash + 1 until characters.size).firstOrNull { !isSpace(characters[it]) } ?: return null
        val year = StringBuilder()
        for (at in yearStart until characters.size) {
            val sign = characters[at].singleOrNull() ?: break
            // Five digits are too many already.
            if (sign !in '0'..'9' || year.length > 4) break
            year.append(sign)
        }
        return if (year.length == 2 || year.length == 4) yearMonthOf(month, year.toString().toInt()) else null
    }

    private fun yearMonthOf(month: Int, year: Int): YearMonth? =
        if (month in 1..12) YearMonth.of(if (year < 100) year + 2000 else year, month) else null
}
