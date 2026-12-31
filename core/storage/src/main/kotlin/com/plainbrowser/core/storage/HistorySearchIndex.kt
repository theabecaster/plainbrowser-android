package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.HistoryQuery

/**
 * The SQL expressions of history's search index, which is ordered by frecency. The triggers of [baseline] hold them, letter for letter as on
 * iOS, so they never change: a database keeps the text it was made with. What reads the index comes with history (docs/plan/04, E5).
 *
 * `searchOrder` is the row id in the index: it grows as the frecency falls, so a walk in the order of row ids finds the best pages first. It
 * is the frecency in steps of 2^-26, with 24 bits below that tell apart the pages of one step.
 */
internal object HistorySearchIndex {
    // As Swift writes these numbers into the SQL; Kotlin would write 6.7108864E7.
    private const val KEY_LIMIT = "4096.0"
    private const val STEPS_IN_ONE = "67108864.0"

    /** Places in one step. */
    private const val PLACES = 16_777_216L

    /** The first place of the step that [frecency] falls into. */
    private fun base(frecency: String) = "(-(CAST(max(-$KEY_LIMIT, min($KEY_LIMIT, $frecency)) * $STEPS_IN_ONE AS INTEGER) * $PLACES))"

    /** A free `searchOrder` for a page with [frecency]: behind the pages of its step, or behind all pages when the step is full. */
    fun order(frecency: String): String {
        val base = base(frecency)
        return """
            |(SELECT CASE
            |    WHEN max(searchOrder) IS NULL THEN $base
            |    WHEN max(searchOrder) < $base + ${PLACES - 1} THEN max(searchOrder) + 1
            |    ELSE (SELECT max(searchOrder) + 1 FROM historyPlace)
            | END FROM historyPlace
            | WHERE searchOrder BETWEEN $base AND $base + ${PLACES - 1})
        """.trimMargin()
    }

    /** The first word of [address] ("github" for "github.com/apple"), or all of it when that word has no ASCII letter or digit. */
    fun lead(address: String): String {
        val ends = HistoryQuery.LEAD_ENDS.map { quoted("$it") }.joinToString(", ") { "CASE instr(t, $it) WHEN 0 THEN length(t) + 1 ELSE instr(t, $it) END" }
        return """
            |(SELECT CASE WHEN word GLOB '*[A-Za-z0-9]*' THEN word ELSE a END FROM (
            |    SELECT a, substr(t, 1, min($ends) - 1) AS word FROM (
            |        SELECT $address AS a, ltrim($address, ${quoted(HistoryQuery.LEAD_ENDS)}) AS t)))
        """.trimMargin()
    }

    private fun quoted(text: String) = "'" + text.replace("'", "''") + "'"
}
