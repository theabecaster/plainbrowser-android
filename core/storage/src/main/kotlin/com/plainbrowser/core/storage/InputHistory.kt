package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HistoryQuery
import com.plainbrowser.core.browsercore.PageCandidate
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.doubleOrNull
import kotlin.time.Instant

/**
 * Which page the person picked in the address bar after typing what (iOS: Storage/InputHistory.swift). Text that begins the same way then has
 * that page as its top hit. Written by [HistoryRecorder] alone, so a pick and a clear keep their order.
 */
internal object InputHistory {
    /** Writes one row. */
    fun recordPick(db: Database, input: String, url: String, date: Instant) {
        val key = HistoryQuery(input).inputKey
        if (key.isEmpty()) return
        db.cachedStatement(
            """
            |INSERT INTO inputHistory (input, url, useCount, lastUsedAt) VALUES (?, ?, 1, ?)
            |ON CONFLICT(input, url) DO UPDATE SET
            |    useCount = useCount * ${FixedChoices.inputHistoryPickRetention} + 1,
            |    lastUsedAt = max(lastUsedAt, excluded.lastUsedAt)
            """.trimMargin(),
        ).execute(arguments(key, url, date))
    }

    fun delete(db: Database, url: String) = db.cachedStatement("DELETE FROM inputHistory WHERE url = ?").execute(arguments(url))

    /** Pages picked after text that begins with [key], the strongest first. Reads the rows of that range of the primary key. */
    fun matches(db: Database, key: String): List<PageCandidate> {
        if (key.isEmpty()) return emptyList()
        val statement = db.cachedStatement(
            """
            |SELECT i.url, max(i.useCount) AS use, p.title, p.frecency
            |FROM inputHistory i LEFT JOIN historyPlace p ON p.url = i.url
            |WHERE i.input >= ? AND i.input < ?
            |GROUP BY i.url ORDER BY use DESC LIMIT ?
            """.trimMargin(),
        )
        return statement.fetchAll(arguments(key, key + LAST_CODE_POINT, FixedChoices.inputHistoryMatches)) {
            PageCandidate(it.text(0).orEmpty(), it.text(2), it.doubleOrNull(3), isFavorite = false, adaptiveUse = it.double(1))
        }
    }

    /** Ages every pick by [days], and forgets the faint ones. Writes every row. [proceed]: see [NoLongerWanted]. */
    fun decay(db: Database, days: Double, proceed: () -> Unit) {
        if (days <= 0) return
        proceed()
        db.execute("UPDATE inputHistory SET useCount = useCount * ?", arguments(StrictMath.pow(FixedChoices.inputHistoryDailyDecay, days)))
        proceed()
        db.execute("DELETE FROM inputHistory WHERE useCount < ?", arguments(FixedChoices.inputHistoryMinimumUse))
    }
}

/** Every text that begins with some text sorts below that text and this. */
internal const val LAST_CODE_POINT = "\uDBFF\uDFFF"
