package com.plainbrowser.app

import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabEntry
import com.plainbrowser.core.browsercore.VisitKind
import com.plainbrowser.core.browsercore.isRecordable
import com.plainbrowser.core.storage.HistoryRecorder
import com.plainbrowser.core.storage.HistoryVisit
import com.plainbrowser.engine.web.StoppedTrackers
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * What the tabs' pages tell for the history (iOS: `LiveAddressBarData.pageVisited`). **Nothing of a private tab, neither its visits nor its titles.** Called on the main
 * thread, which never waits: [scope] opens the database and writes, in the order told.
 *
 * @param history the one of a profile, null when that was deleted
 */
class Visits(scope: CoroutineScope, private val now: () -> Instant = Clock.System::now, private val history: suspend (ProfileID) -> HistoryRecorder?) {
    /** Told at once of each visit that is kept, on the thread that tells. */
    var noted: ((profile: ProfileID, address: String, title: String) -> Unit)? = null
    /** As [noted], of each title that came after its visit. The visit may have been deleted since. */
    var renamed: ((profile: ProfileID, address: String, title: String) -> Unit)? = null

    private class Told(val profile: ProfileID, val write: (HistoryRecorder) -> Unit)

    private class Last(val address: String, val at: Instant, val profile: ProfileID)

    private var last: Last? = null
    private val told = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    /** Everyone that anything was told of. */
    private val all = LinkedHashSet<ProfileID>()
    private val recorders = ConcurrentHashMap<ProfileID, HistoryRecorder>()

    /** What was told and has not reached its recorder. */
    private val onItsWay = AtomicInteger()

    /** Of that, what the channel has given out: a database that does not open leaves it here, and it goes first the next time. As in the recorder, nothing but the end of the process drops it. */
    private val waiting = ArrayList<Told>()

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            for (next in told) try { next() } catch (_: Exception) {
                // What it was about stays: [waiting].
                ensureActive()
            }
        }
    }

    fun visited(tab: TabEntry, address: String, title: String, kind: VisitKind) {
        if (!isKept(tab, address)) return
        val visit = HistoryVisit(address, title.ifEmpty { null }, now(), kind)
        last = Last(address, visit.visitedAt, tab.profileID)
        tell(tab.profileID) { it.record(visit) }
        noted?.invoke(tab.profileID, address, title)
    }

    /** For the last visit alone, and only if it was to [address]: a title never lands on another one. */
    fun named(tab: TabEntry, address: String, title: String) {
        val last = last
        if (!isKept(tab, address) || title.isEmpty() || last?.address != address || last.profile != tab.profileID) return
        tell(tab.profileID) { it.recordTitle(title, address, last.at) }
        renamed?.invoke(tab.profileID, address, title)
    }

    /** A page row or a completion was taken for what was typed, and comes first for it from now on. A private tab teaches the address field nothing. */
    fun picked(tab: TabEntry, typed: String, address: String) {
        if (typed.isBlank() || !isKept(tab, address)) return
        val at = now()
        tell(tab.profileID) { it.recordPick(typed, address, at) }
    }

    /** For the Privacy Report, which a private tab is in no more than in the history. */
    fun stopped(tab: TabEntry, trackers: StoppedTrackers) {
        if (tab.isPrivate) return
        // One change for each time: a clear between two of them takes the older one alone.
        val byTime = trackers.trackers.entries.groupBy({ it.value }, { it.key })
        tell(tab.profileID) { for ((at, names) in byTime) it.recordTrackers(names, trackers.host, at) }
    }

    private fun isKept(tab: TabEntry, address: String) = !tab.isPrivate && isRecordable(address)

    private fun tell(profile: ProfileID, write: (HistoryRecorder) -> Unit) {
        all += profile
        val _ = onItsWay.incrementAndGet()
        val _ = told.trySend {
            waiting += Told(profile, write)
            deliver()
        }
    }

    /** In order for each profile. One that cannot be opened holds up no other. */
    private suspend fun deliver() {
        val closed = HashSet<ProfileID>()
        val all = waiting.iterator()
        for (next in all) {
            if (next.profile in closed) continue
            try { recorder(next.profile)?.let(next.write) } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                closed += next.profile
                continue
            }
            all.remove()
            val _ = onItsWay.decrementAndGet()
        }
    }

    private suspend fun recorder(profile: ProfileID) = history(profile).also { if (it == null) recorders -= profile else recorders[profile] = it }

    /** The database has everything that was told: nothing waits, is on its way or has failed. */
    val isAllWritten get() = onItsWay.get() == 0 && recorders.values.all { it.isAllWritten }

    /** False: something is not in the database. */
    suspend fun writeAll(): Boolean {
        val profiles = all.toList()
        if (profiles.isEmpty()) return true
        val done = CompletableDeferred<Boolean>()
        val _ = told.trySend {
            var isWhole = false
            try {
                deliver()
                for (profile in profiles) recorder(profile)?.flush()
                isWhole = true
            } finally { done.complete(isWhole) }
        }
        return done.await() && isAllWritten
    }

    /** Before a clear, which takes what has reached a recorder. What cannot reach one would come after it, so it goes here. */
    suspend fun forgetWaiting() {
        val done = CompletableDeferred<Unit>()
        val _ = told.trySend {
            try { deliver() } finally {
                val _ = onItsWay.addAndGet(-waiting.size)
                waiting.clear()
                done.complete(Unit)
            }
        }
        done.await()
    }

    /** False: something that was told of [profile] is not in its database. Another one that cannot be written does not count. */
    suspend fun settle(profile: ProfileID): Boolean {
        if (isAllWritten) return true
        val done = CompletableDeferred<Boolean>()
        val _ = told.trySend {
            var isWhole = false
            try {
                deliver()
                val recorder = recorder(profile)
                recorder?.flush()
                isWhole = waiting.none { it.profile == profile } && recorder?.isAllWritten != false
            } finally { done.complete(isWhole) }
        }
        return done.await()
    }

    /** For leaving: all that was told is in the database, or failed and is kept, also what another flush has begun to write. Opens none that nobody told anything. */
    suspend fun flush() { if (!isAllWritten) { val _ = writeAll() } }
}
