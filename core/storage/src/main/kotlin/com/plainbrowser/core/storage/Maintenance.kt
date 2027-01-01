package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.sqlite.CheckpointMode
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.DatabaseWriter
import com.plainbrowser.core.sqlite.arguments
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one pass took out. */
data class MaintenanceReport(
    /** Visits older than `historyMaxAge`. */
    val expiredVisits: Int,
    /** Pages whose last visit is that old, and the least frecent beyond `historyMaxPlaces`. */
    val removedPlaces: Int,
    /** Site icons older than `faviconMaxAge`. */
    val removedFavicons: Int,
)

/**
 * Keeps a database small and fast (iOS: Storage/Maintenance.swift), one work after another:
 *
 * - **Compaction,** after a clear of all history: the file is written anew without what was deleted. The clear notes in its own transaction that
 *   it is due ([noteDue]). So one that failed, or was cut short, comes again with the next [runDailyMaintenanceIfDue].
 * - **Once a day** what is too old goes, and SQLite puts its indexes in order.
 */
internal class DatabaseMaintenance(private val writer: DatabaseWriter, private val pause: suspend (Duration) -> Unit = { delay(it) }) {
    /** No caller owns a work, so none can cut it short. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val turn = Mutex()

    /** A compaction waits, so whoever asks for one now has it. */
    private val isWaiting = AtomicBoolean()

    /** Compacts soon, once for all who ask before it begins. */
    fun scheduleCompaction() {
        if (!isWaiting.compareAndSet(false, true)) return
        later(FixedChoices.compactionDelay) {
            try {
                turn.withLock {
                    isWaiting.set(false)
                    // The daily pass may have come first.
                    if (isDue()) compact()
                }
            } catch (error: Exception) {
                if (!error.isClosedForGood) WriteFailures.note(WriteSites.storageCompact, error)
            }
        }
    }

    fun later(wait: Duration, work: suspend () -> Unit) {
        val _ = scope.launch {
            pause(wait)
            work()
        }
    }

    /** Runs [work] when it has its turn. */
    suspend fun <T> run(work: suspend () -> T): T = scope.async { turn.withLock { work() } }.await()

    suspend fun isDue(on: DatabaseWriter = writer) = on.read(SettingKey.CompactionDue::read) != null

    /** Inside [run] only, and only when it [isDue]. Reads and writes the whole file, and nothing else is written meanwhile. [proceed]: see [NoLongerWanted]. */
    suspend fun compact(on: DatabaseWriter = writer, proceed: () -> Unit = {}) = on.writeWithoutTransaction { db ->
        // SQLite here keeps temporary data in memory, and this is as large as the database.
        db.execute("PRAGMA temp_store = FILE")
        try {
            proceed()
            db.execute("VACUUM")
        } finally {
            db.execute("PRAGMA temp_store = DEFAULT")
        }
        // `tab` has a text key, and SQLite may give the rows of such a table new numbers. The index knows its rows by them.
        db.execute("INSERT INTO tabSearch(tabSearch) VALUES('rebuild')")
        SettingKey.CompactionDue.delete(db)
        try {
            // The new file went through the log.
            db.checkpoint(CheckpointMode.TRUNCATE)
        } catch (_: DatabaseException) {
            // Somebody reads. The next checkpoint does it.
        }
    }

    /** Returns when nothing runs or waits. For tests. */
    suspend fun idle() {
        while (true) {
            val works: List<Job> = scope.coroutineContext.job.children.toList()
            if (works.isEmpty()) return
            works.joinAll()
        }
    }

    companion object {
        fun noteDue(db: Database) = SettingKey.CompactionDue.write(db, "1")
    }
}

/**
 * The profile goes while its pass runs. Its deletion has the writer's next turn, so a pass asks before each statement that may be long (`proceed`), and ends
 * there with this.
 */
internal class NoLongerWanted : Exception()

/**
 * [runDailyMaintenanceIfDue] where nobody waits for it, on a file that is open: [Databases.maintainDaily]. [begin] is asked once the file is held open, and
 * says no for a pass that must not be. One that fails is due again at the next start.
 */
internal suspend fun AppDatabase.maintainInTheBackground(begin: () -> Boolean = { true }, isWanted: () -> Boolean = { true }) {
    try {
        whileOpen { open -> if (begin()) passIfDue(open, Clock.System::now) { if (!isWanted()) throw NoLongerWanted() } }
    } catch (_: NoLongerWanted) {
        // Nothing of it is left to keep small.
    } catch (error: Exception) {
        if (!error.isClosedForGood) WriteFailures.note(WriteSites.storageDailyMaintenance, error)
    }
}

/**
 * Compacts when that is due, which may fail without harm to the rest. Makes a pass when the last one was `maintenanceInterval` ago, or never, or in a time to
 * come because the clock was set back. Returns null without a pass. Of callers at the same time one makes it.
 */
@IgnorableReturnValue
suspend fun AppDatabase.runDailyMaintenanceIfDue(clock: () -> Instant = Clock.System::now): MaintenanceReport? = passIfDue(writer, clock) {}

/** Works on [on], which for a profile's pass is the file itself: through [AppDatabase.writer] each step would count as a use. */
@IgnorableReturnValue
private suspend fun AppDatabase.passIfDue(on: DatabaseWriter, clock: () -> Instant, proceed: () -> Unit): MaintenanceReport? = maintenance.run {
    if (maintenance.isDue(on)) {
        try {
            maintenance.compact(on, proceed)
        } catch (error: DatabaseException) {
            if (error.isClosedForGood) throw error
            WriteFailures.note(WriteSites.storageCompact, error)
        }
    }
    // In its turn, so that a caller who waited does not see the other's pass as one in a time to come.
    val now = clock()
    val last = lastMaintenance(on)
    if (last != null && last <= now && now - last < FixedChoices.maintenanceInterval) null else maintain(now, on = on, proceed = proceed)
}

internal suspend fun AppDatabase.lastMaintenance(on: DatabaseWriter = writer): Instant? = on.read { date(it, SettingKey.LastMaintenance) }

/** Null when there is none, or nobody can read it. */
private fun date(db: Database, key: SettingKey): Instant? =
    key.read(db)?.toDoubleOrNull()?.takeIf(Double::isFinite)?.let { Instant.fromEpochMilliseconds((it * 1000).roundToLong()) }

private fun note(db: Database, key: SettingKey, now: Instant) = key.write(db, now.toEpochMilliseconds().toBigDecimal().movePointLeft(3).toPlainString())

/** One pass, inside [DatabaseMaintenance.run]. The two limits are for tests. */
internal suspend fun AppDatabase.maintain(
    now: Instant, maxPlaces: Int = FixedChoices.historyMaxPlaces, maxAge: Duration = FixedChoices.historyMaxAge,
    on: DatabaseWriter = writer, proceed: () -> Unit = {},
): MaintenanceReport {
    val report = history.afterFlush { on.write { db -> prune(db, now, maxPlaces, maxAge, proceed) } }
    on.write { db ->
        // Merges the parts of the search indexes, so that a search reads fewer.
        for (index in listOf("historyRanked", "historyLead")) {
            proceed()
            db.execute("INSERT INTO $index($index) VALUES('optimize')")
        }
    }
    // What the planner knows of the tables, where that is out of date.
    on.writeWithoutTransaction { it.execute("PRAGMA optimize") }
    // Now all of it is done. Whatever failed before this comes again.
    on.write { note(it, SettingKey.LastMaintenance, now) }
    return report
}

/** Writes the rows that go, every pick, and when those aged. */
private fun prune(db: Database, now: Instant, maxPlaces: Int, maxAge: Duration, proceed: () -> Unit): MaintenanceReport {
    val cutoff = now - maxAge
    db.execute("DELETE FROM historyVisit WHERE visitedAt < ?", arguments(cutoff))
    val expiredVisits = db.changesCount

    fun pages(sql: String, vararg values: Any?): List<String> {
        proceed()
        return db.fetchAll(sql, arguments(*values)) { it.text(0).orEmpty() }
    }
    // Pages without a visit now.
    val expired = pages("SELECT url FROM historyPlace WHERE lastVisitedAt < ?", cutoff)
    proceed()
    val excess = db.fetchOne("SELECT count(*) FROM historyPlace") { it.long(0) }!! - expired.size - maxPlaces
    val faint = if (excess <= 0) emptyList() else pages("SELECT url FROM historyPlace WHERE lastVisitedAt >= ? ORDER BY frecency LIMIT ?", cutoff, excess)
    for (table in listOf("historyPlace", "historyVisit", "inputHistory")) {
        db.makeStatement("DELETE FROM $table WHERE url = ?").use { delete ->
            for (page in expired + faint) {
                proceed()
                delete.execute(arguments(page))
            }
        }
    }

    // The first pass ages the picks by one day. Noted here and not with the end of the pass: one that is cut short comes again, and must not age them twice.
    val aged = date(db, SettingKey.PicksAged) ?: date(db, SettingKey.LastMaintenance)
    InputHistory.decay(db, days = if (aged == null) 1.0 else ((now - aged) / 1.days).coerceAtLeast(0.0), proceed)
    note(db, SettingKey.PicksAged, now)

    proceed()
    db.execute("DELETE FROM favicon WHERE updatedAt < ?", arguments(now - FixedChoices.faviconMaxAge))
    val removedFavicons = db.changesCount
    proceed()
    PrivacyReportRows.prune(db, now)
    return MaintenanceReport(expiredVisits, expired.size + faint.size, removedFavicons)
}
