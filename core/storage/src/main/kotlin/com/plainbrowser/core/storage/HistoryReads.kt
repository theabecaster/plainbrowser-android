package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HistoryQuery
import com.plainbrowser.core.browsercore.HostCorrection
import com.plainbrowser.core.browsercore.PageCandidate
import com.plainbrowser.core.browsercore.correctionHistoryPages
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.StatementArguments
import com.plainbrowser.core.sqlite.arguments
import com.plainbrowser.core.sqlite.observe
import com.plainbrowser.core.sqlite.questionMarks
import kotlinx.coroutines.flow.Flow

// What is read of history, beside the address bar's search (iOS: Storage/History.swift). None of them waits for what is not written yet.

/** The newest visits first. Reads as many rows as it returns. */
suspend fun AppDatabase.recentVisits(limit: Int): List<HistoryVisit> = if (limit <= 0) emptyList() else writer.read { newestVisits(it, limit) }

private fun newestVisits(db: Database, limit: Int): List<HistoryVisit> =
    HistoryVisit.fetchAll(db, """SELECT ${HistoryVisit.table.projection} FROM "historyVisit" ORDER BY "visitedAt" DESC LIMIT ?""", arguments(limit))

/** Once as it begins, then after each change of the visits. */
fun AppDatabase.historyChanges(): Flow<Unit> = writer.observe(setOf("historyVisit")) {}

/**
 * For the History screen, the newest first: every visit for an empty text, else those to pages whose title or address has a word beginning with
 * each typed one, as in the address bar. Reads all visits of the pages found.
 */
suspend fun AppDatabase.visits(text: String, limit: Int): List<HistoryVisit> {
    // SQLite takes a limit below nothing for none.
    if (limit <= 0) return emptyList()
    if (text.isBlank()) return recentVisits(limit)
    val pattern = HistoryQuery(text).pattern ?: return emptyList()
    return writer.read { db ->
        HistoryVisit.fetchAll(
            db,
            """
            |SELECT ${HistoryVisit.table.projection("v")} FROM historyVisit v
            |WHERE v.url IN (
            |    SELECT p.url FROM historyRanked s JOIN historyPlace p ON p.searchOrder = s.rowid WHERE historyRanked MATCH ?
            |)
            |ORDER BY v.visitedAt DESC LIMIT ?
            """.trimMargin(),
            arguments(pattern, limit),
        )
    }
}

/**
 * The pages visited last, one for each address as the address bar counts them, for the open address bar before anything is typed. Reads the newest
 * `recentPagesScan` visits, however many there are, so a page seen many times in a row takes one place. A visit without a title has its page's.
 */
suspend fun AppDatabase.recentPages(limit: Int): List<PageCandidate> = if (limit <= 0) emptyList() else writer.read { recentPages(it, limit) }

internal fun recentPages(db: Database, limit: Int): List<PageCandidate> {
    val visits = newestVisits(db, FixedChoices.recentPagesScan).distinctBy { AddressBarSuggestions.addressKey(it.url) }.take(limit)
    val untitled = visits.filter { it.title.isNullOrEmpty() }.map { it.url }
    val titles = if (untitled.isEmpty()) emptyMap() else db.fetchAll(
        "SELECT url, title FROM historyPlace WHERE url IN (${questionMarks(untitled.size)})", StatementArguments.of(untitled),
    ) { it.text(0) to it.text(1) }.toMap()
    return visits.map { PageCandidate(it.url, it.title?.ifEmpty { null } ?: titles[it.url], frecency = null, isFavorite = false) }
}

/**
 * The hosts of the favorites and of the [limit] most used pages, in small letters and with their `www.`: what an address that cannot be found is compared with
 * (`HostCorrection`). Taken from the pages' addresses and never from the searchable ones, whose escapes are decoded: `a.com%2F@b.com` would read
 * as `a.com`.
 */
suspend fun AppDatabase.knownHosts(limit: Int = FixedChoices.correctionHistoryPages): Set<String> = if (limit <= 0) emptySet() else writer.read { db ->
    val pages = db.fetchAll("SELECT url FROM historyPlace ORDER BY frecency DESC LIMIT ?", arguments(limit)) { it.text(0).orEmpty() }
    (pages + Favorite.inOrder(db).map { it.url }).mapNotNullTo(HashSet(), HostCorrection::knownHost)
}
