package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.signposts.Signpost
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.HistoryVisit
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the History screen reads and deletes: that of the window's profile. */
interface HistoryStore {
    /** The newest first. An empty [text]: every visit. */
    suspend fun visits(text: String, limit: Int): List<HistoryVisit>
    suspend fun delete(url: String)
    /** The visits from [start] on, or all of them. */
    suspend fun clear(start: Instant?)
    /** Once it listens, then after each change of the history, whoever made it: another window has the same one. */
    fun changes(): Flow<Unit>
}

enum class HistoryClearRange {
    LastHour, Today, All;

    /** The first moment that goes. Null: everything goes. */
    fun start(now: Instant, zone: ZoneId): Instant? = when (this) {
        LastHour -> now - 1.hours
        Today -> LocalDate.ofInstant(now.toJavaInstant(), zone).atStartOfDay(zone).toInstant().toKotlinInstant()
        All -> null
    }
}

/** @property address without the scheme and `www.`, under the title */
data class VisitRow(val id: Long, val url: String, val title: String, val address: String, val at: Instant) {
    override fun toString() = "VisitRow"
}

data class HistoryDay(val date: LocalDate, val rows: List<VisitRow>)

/**
 * @property today the day that "Today" means
 * @property zone that of the days, and so of the times too
 * @property isLoaded false until the first read has ended: until then the screen shows nothing, and not that there is nothing
 * @property hasFailed the last read did, which is not an empty history
 * @property hasHistory whether there is any at all, whatever the search shows
 * @property couldNotChange a delete or a clear failed, and the person has not been told
 */
data class HistoryState(
    val days: List<HistoryDay> = emptyList(), val today: LocalDate = LocalDate.EPOCH, val zone: ZoneId = ZoneId.systemDefault(), val isLoaded: Boolean = false,
    val hasFailed: Boolean = false, val hasHistory: Boolean = true, val couldNotChange: Boolean = false,
) {
    /** No history at all, and not a search that found nothing. */
    val isEmptyHistory get() = isLoaded && !hasHistory
}

/**
 * A delete or a clear failed that its own screen could not say any more: an open one of the profile does, or the next. It outlives the screens.
 * Two that wait are said as one, as the sentence names no number. On the main thread.
 */
class HistoryFailure {
    private val isUnread = MutableStateFlow(false)

    internal fun leave() { isUnread.value = true }

    /** Runs [take] for each that is left, now or later. One listener alone gets it. */
    internal suspend fun follow(take: () -> Unit) { isUnread.collect { if (isUnread.compareAndSet(true, false)) take() } }
}

/**
 * The visits by day, searched and read a page at a time (HistoryModel.swift). On the main thread.
 *
 * @param scope outlives the screen: a delete ends also when the sheet has gone
 * @param failure the one of the profile
 * @param cleared runs once a clear is done and the rows are gone
 */
class HistoryModel(
    private val store: HistoryStore, private val scope: CoroutineScope, private val now: () -> Instant = Clock.System::now, private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val work: CoroutineDispatcher = Dispatchers.Default, private val failure: HistoryFailure = HistoryFailure(),
    private val cleared: () -> Unit = {},
) {
    private val shown = MutableStateFlow(HistoryState())
    val state: StateFlow<HistoryState> = shown.asStateFlow()

    private var text = ""
    private var limit = FixedChoices.historyPageSize
    private var mayHaveMore = false
    /** What [HistoryState.days] were made of. */
    private var visits = emptyList<HistoryVisit>()
    /** One that is over or replaced tells nothing more. */
    private var read: Job? = null
    private var follows: Job? = null
    private var hears: Job? = null
    /** How many deletes are under way. Each reads anew when it is done. */
    private var changing = 0
    /** Something changed since the last read began. */
    private var isOld = false
    private var isClosed = false

    fun load() {
        isClosed = false
        if (hears?.isActive != true) hears = scope.launch { failure.follow { shown.update { it.copy(couldNotChange = true) } } }
        readAgain()
        if (follows?.isActive == true) return
        follows = scope.launch {
            // What the store cannot tell the next read says by itself.
            val _ = tried { store.changes().collect { changed() } }
        }
    }

    /** No read is cut short for it, or a busy store would keep the list from coming. */
    private fun changed() {
        isOld = true
        if (changing == 0 && read?.isActive != true) readAgain()
    }

    /** The clock or its zone may be another one: the days go by them. */
    fun clockMoved() {
        val state = shown.value
        val zone = zone()
        if (state.isLoaded && (state.zone != zone || state.today != today(zone))) readAgain()
    }

    private fun today(zone: ZoneId) = LocalDate.ofInstant(now().toJavaInstant(), zone)

    fun search(typed: String) {
        val text = typed.trim()
        if (text == this.text) return
        this.text = text
        limit = FixedChoices.historyPageSize
        readAgain(FixedChoices.historySearchDelay)
    }

    /** The last one shown brings the next page. */
    fun appeared(row: VisitRow) {
        if (!mayHaveMore || row.id != shown.value.days.lastOrNull()?.rows?.last()?.id) return
        mayHaveMore = false
        limit += FixedChoices.historyPageSize
        readAgain()
    }

    /** Every visit to the row's page goes, from the screen at once. */
    fun delete(row: VisitRow) {
        read?.cancel()
        visits = visits.filter { it.url != row.url }
        shown.update { now -> now.copy(days = now.days.mapNotNull { day -> day.rows.filter { it.url != row.url }.takeIf { it.isNotEmpty() }?.let { day.copy(rows = it) } }) }
        change(Signposts.historyDelete) { store.delete(row.url) }
    }

    fun clear(range: HistoryClearRange) = change(Signposts.historyClear, cleared) { store.clear(range.start(now(), zone())) }

    fun told() = shown.update { it.copy(couldNotChange = false) }

    /** The screen has gone. What is being deleted goes on. */
    fun close() {
        isClosed = true
        // First, or it would take back what it leaves.
        hears?.cancel()
        if (shown.value.couldNotChange) {
            told()
            failure.leave()
        }
        read?.cancel()
        follows?.cancel()
    }

    private fun change(name: Signpost, done: () -> Unit = {}, delete: suspend () -> Unit) {
        changing++
        scope.launch {
            Signposter.interval(name) {
                val isDone = tried { delete() } != null
                changing--
                if (!isDone) { if (isClosed) failure.leave() else shown.update { it.copy(couldNotChange = true) } }
                // Another delete is under way: what it takes would come back for a moment.
                if (changing == 0 && !isClosed) readAgain()
                read?.join()
                if (isDone) done()
            }
        }
    }

    private fun readAgain(after: Duration = Duration.ZERO) {
        read?.cancel()
        read = scope.launch {
            delay(after)
            Signposter.interval(Signposts.historyLoad) {
                do {
                    isOld = false
                    read()
                } while (isOld && changing == 0)
            }
        }
    }

    private suspend fun read() {
        val (text, limit, before) = Triple(text, limit, visits)
        val zone = zone()
        val days = shown.value.days.takeIf { shown.value.zone == zone }.orEmpty()
        val next = tried {
            val found = store.visits(text, limit)
            // A search that finds nothing does not say whether there is any history.
            val hasAny = found.isNotEmpty() || text.isNotEmpty() && store.visits("", 1).isNotEmpty()
            withContext(work) { Triple(found, hasAny, HistoryDays.of(found, zone, before, days)) }
        }
        if (next == null) {
            // Rows of an earlier read would be old under the failure.
            visits = emptyList()
            mayHaveMore = false
            shown.update { it.copy(days = emptyList(), isLoaded = true, hasFailed = true) }
            return
        }
        visits = next.first
        mayHaveMore = next.first.size >= limit
        shown.update { it.copy(days = next.third, today = today(zone), zone = zone, isLoaded = true, hasFailed = false, hasHistory = next.second) }
    }
}

internal object HistoryDays {
    /**
     * [visits], the newest first, by the day they were on.
     *
     * @param before the visits that [days] were made of: when these begin with them, only the rest is grouped
     */
    fun of(visits: List<HistoryVisit>, zone: ZoneId, before: List<HistoryVisit> = emptyList(), days: List<HistoryDay> = emptyList()): List<HistoryDay> {
        val known = before.size
        if (known == 0 || days.isEmpty() || visits.size < known || visits.subList(0, known) != before) return group(visits, zone, 0)
        val more = group(visits.subList(known, visits.size), zone, known)
        val first = more.firstOrNull() ?: return days
        val last = days.last()
        return if (first.date == last.date) days.dropLast(1) + last.copy(rows = last.rows + first.rows) + more.drop(1) else days + more
    }

    private fun group(visits: List<HistoryVisit>, zone: ZoneId, from: Int): List<HistoryDay> {
        val days = ArrayList<HistoryDay>()
        var rows = ArrayList<VisitRow>()
        var date: LocalDate? = null
        visits.forEachIndexed { at, visit ->
            val day = LocalDate.ofInstant(visit.visitedAt.toJavaInstant(), zone)
            if (day != date) {
                date?.let { days += HistoryDay(it, rows) }
                date = day
                rows = ArrayList()
            }
            val address = HostDisplay.page(visit.url)
            rows += VisitRow(visit.id ?: -1L - from - at, visit.url, visit.title?.ifEmpty { null } ?: address, address, visit.visitedAt)
        }
        date?.let { days += HistoryDay(it, rows) }
        return days
    }
}
