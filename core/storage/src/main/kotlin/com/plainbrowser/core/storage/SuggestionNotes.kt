package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.DarkPagesSuggestion
import com.plainbrowser.core.browsercore.DarkPagesSuggestionRecord
import com.plainbrowser.core.signposts.ReadSites
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.ColumnType
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The names in the table `androidHints`: what Plain showed or asked once. Clear History and Data leaves the table (docs/plan/04, D15). */
internal enum class HintKey(val text: String) {
    PageAppearanceSuggestion("pageAppearanceSuggestion");

    /** Null when there is none, or something else than a text. */
    fun read(db: Database): String? = db.cachedStatement("SELECT value FROM androidHints WHERE name = ?")
        .fetchOne(arguments(text)) { row -> if (row.type(0) == ColumnType.TEXT) row.text(0) else null }

    fun write(db: Database, value: String) =
        db.cachedStatement("INSERT INTO androidHints (name, value) VALUES (?, ?) ON CONFLICT(name) DO UPDATE SET value = excluded.value")
            .execute(arguments(text, value))

    fun remove(db: Database) = db.cachedStatement("DELETE FROM androidHints WHERE name = ?").execute(arguments(text))
}

/**
 * What became of the suggestion of a page appearance, in memory over the main database (iOS: `DarkPagesSuggestionStore`). The app has one. A change holds
 * at once and is written behind it.
 */
class SuggestionNotes internal constructor(private val database: suspend () -> AppDatabase, scope: CoroutineScope, pauses: SiteChoices.Pauses) {
    constructor(database: suspend () -> AppDatabase, scope: CoroutineScope) : this(database, scope, SiteChoices.Pauses())

    private val reads = LaunchRead(ReadSites.pageAppearanceSuggestion, scope, pauses.read)
    private val writes = KeptBatches<DarkPagesSuggestionRecord>(
        WriteSites.pageAppearanceSuggestion, Duration.ZERO, replaces = { true }, pause = pauses.write,
    ) { changes ->
        database().writer.write { db -> HintKey.PageAppearanceSuggestion.write(db, encode(changes.last())) }
    }
    private val state = MutableStateFlow<DarkPagesSuggestionRecord?>(null)

    /** Guards what follows, and every step of [state] with the place of its write. */
    private val lock = Any()

    /** Asked for before the stored one was read. */
    private val early = ArrayList<(DarkPagesSuggestionRecord) -> DarkPagesSuggestionRecord>()

    /** Null until it is read: till then nobody knows whether the person has answered, so nothing is suggested. */
    val record: StateFlow<DarkPagesSuggestionRecord?> = state.asStateFlow()

    /** Before the stored one is read, [change] waits for it. */
    fun update(change: (DarkPagesSuggestionRecord) -> DarkPagesSuggestionRecord) = synchronized(lock) {
        val before = state.value
        if (before == null) early += change else put(before, change(before))
    }

    suspend fun load() {
        reads.run {
            val stored = database().writer.read { db -> decode(HintKey.PageAppearanceSuggestion.read(db)) }
            synchronized(lock) {
                if (state.value != null) return@synchronized
                put(stored, early.fold(stored) { record, change -> change(record) })
                early.clear()
            }
        }
    }

    suspend fun flush() = writes.flush()

    /**
     * For Clear History and Data: the site goes, here and in the database, and the answer and the session stay. May run twice, and before [load]. Throws when it
     * could not be written. Nothing older is written behind it.
     */
    suspend fun forgetSite() = synchronized(lock) {
        val known = state.value?.withoutSite()
        if (known == null) early.add(DarkPagesSuggestionRecord::withoutSite) else state.value = known
        writes.startAfter({ true }) {
            database().writer.write { db ->
                // The texts are compared: one that cannot be read counts as never asked, but may hold a site.
                val stored = HintKey.PageAppearanceSuggestion.read(db)
                val next = known ?: decode(stored).withoutSite()
                if (stored == null && next == DarkPagesSuggestionRecord()) HintKey.PageAppearanceSuggestion.remove(db)
                else if (encode(next) != stored) HintKey.PageAppearanceSuggestion.write(db, encode(next))
            }
        }
    }.await()

    private fun put(before: DarkPagesSuggestionRecord, after: DarkPagesSuggestionRecord) {
        if (after != before) writes.add(after)
        state.value = after
    }

    internal companion object {
        private const val NEVER = "never"
        private const val DECLINED = "declined"
        private const val ACCEPTED = "accepted"

        /** The session, then the answer; for one that was ignored also its session and its site. A word on each line. */
        fun encode(record: DarkPagesSuggestionRecord): String = when (val state = record.state) {
            DarkPagesSuggestion.NeverAsked -> listOf(NEVER)
            DarkPagesSuggestion.Declined -> listOf(DECLINED)
            DarkPagesSuggestion.Accepted -> listOf(ACCEPTED)
            is DarkPagesSuggestion.Ignored -> listOf("ignored", "${state.session}", state.site)
        }.let { (listOf("${record.session}") + it).joinToString("\n") }

        /** What cannot be read was never asked, as on the iPhone; the session counts on where it can be read. */
        fun decode(text: String?): DarkPagesSuggestionRecord {
            val lines = text.orEmpty().split('\n')
            val state = when {
                lines.drop(1) == listOf(DECLINED) -> DarkPagesSuggestion.Declined
                lines.drop(1) == listOf(ACCEPTED) -> DarkPagesSuggestion.Accepted
                lines.size == 4 && lines[1] == "ignored" -> lines[2].toIntOrNull()?.let { DarkPagesSuggestion.Ignored(lines[3], it) }
                else -> null
            }
            return DarkPagesSuggestionRecord(state ?: DarkPagesSuggestion.NeverAsked, lines[0].toIntOrNull() ?: 0)
        }
    }
}
