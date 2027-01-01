package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.pagePlaceWait
import com.plainbrowser.core.browsercore.tabStateReadLimit
import com.plainbrowser.core.browsercore.tabStateSaveDelay
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.core.storage.TabStateFiles.Read
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.Tier
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Brings each regular tab back with its list, its scroll place and its `sessionStorage`, and writes them down as they change.
 * **Nothing of a private tab.** Main thread, [scope]'s.
 *
 * @param generation the one of the process
 * @param files opens them, off the main thread, once [generation] is loaded
 */
class TabStates(private val scope: CoroutineScope, private val generation: ClearGeneration, private val wait: suspend (Duration) -> Unit = { delay(it) }, private val readLimit: Duration = FixedChoices.tabStateReadLimit, private val files: suspend () -> TabStateFiles) {
    private class Kept(val tab: EngineTab) {
        var due: Job? = null

        /** What its file holds, or will. */
        var written: TabRestorationState? = null
        var writtenAt: Long? = null

        /** Its file did not open: nothing takes its place until the person goes to another page. */
        var isUnread = false
        var wentOn = false
    }

    /** @property at [EngineTab.keptAt] of what the state has of its site */
    private class Owed(val kept: Kept, val state: TabRestorationState, val at: Long?)

    private val open = HashMap<TabID, Kept>()
    private val known = HashSet<TabID>()

    /** Writes that are under way, from the question to the page on. */
    private val saving = HashSet<Job>()

    /** The files did not open for these. */
    private val owed = LinkedHashMap<TabID, Owed>()
    private var opened: TabStateFiles? = null

    private suspend fun opened() = opened ?: files().also { opened = it }

    /** This process has written its file: when it is opened again it comes back from that. */
    fun has(tab: TabID) = tab in known

    /** @param comesBack it waits for its file ([com.plainbrowser.engine.web.EnginePool.makeTab]) */
    fun follow(tab: EngineTab, comesBack: Boolean) {
        if (tab.isPrivate) return
        val kept = Kept(tab)
        open[tab.id] = kept
        tab.clears = ::clears
        tab.isUncleared = { at -> generation.current.let { it != null && it == (at ?: generation.first) } }
        tab.changes = { plan(kept) }
        if (comesBack) scope.launch { read(kept) }
    }

    /** Null while the files are not open. */
    private fun clears() = opened?.let { generation.current ?: UNKNOWN }

    private suspend fun read(kept: Kept) {
        // It may have been closed a moment ago.
        saving.toList().joinAll()
        owed[kept.tab.id]?.let { save(it.kept, it.state, it.at) }
        var before: Long? = null
        val reading = scope.async {
            try {
                val files = opened()
                before = clears()
                files.read(kept.tab.id)
            } catch (error: CancellationException) { throw error } catch (_: Exception) { Read.Unreadable }
        }
        if (withTimeoutOrNull(readLimit) { reading.await() } == null) {
            // Until it is known what the file says, nothing takes its place.
            kept.isUnread = true
            kept.tab.waitsNoLonger()
        }
        val read = reading.await()
        // What it has of its site is as old as the read.
        kept.tab.clears = { before }
        val isInTime = kept.tab.comesBack((read as? Read.Found)?.state)
        kept.tab.clears = ::clears
        kept.isUnread = kept.isUnread && !isInTime && read != Read.None || read == Read.Unreadable
        if (isInTime && read is Read.Found) {
            kept.written = read.state
            kept.writtenAt = before
        }
    }

    /** The person came to another page in it. */
    fun visited(tab: TabID) { open[tab]?.wentOn = true }

    private fun plan(kept: Kept) {
        if (open[kept.tab.id] !== kept) return
        kept.due?.cancel()
        kept.due = scope.launch {
            // The address alone would ask for a form's page again: that it is one is written at once.
            if (!kept.tab.isAtForm) wait(FixedChoices.tabStateSaveDelay)
            saveNow(kept)
        }
    }

    /** The page is asked before this returns. */
    private fun saveNow(kept: Kept) = track { save(kept, kept.tab.freshRestoration(FixedChoices.pagePlaceWait), kept.tab.keptAt) }

    private fun track(work: suspend () -> Unit) {
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { work() }
        saving += job
        job.invokeOnCompletion { saving -= job }
    }

    private suspend fun save(kept: Kept, state: TabRestorationState?, at: Long?) {
        if (state == null || state == kept.written && (state.storage == null || at == kept.writtenAt) || kept.isUnread && !kept.wentOn) return
        val id = kept.tab.id
        val files = try { opened() } catch (error: CancellationException) { throw error } catch (_: Exception) {
            owed[id] = Owed(kept, state, at)
            return
        }
        val _ = owed.remove(id)
        kept.written = state
        kept.writtenAt = at
        known += id
        files.save(id, kept.tab.isPrivate, state, at ?: generation.first, replacesUnread = kept.isUnread)
        kept.isUnread = false
    }

    /** Before its page goes. It may be opened again. */
    fun closed(tab: TabID) {
        val kept = open.remove(tab) ?: return
        kept.due?.cancel()
        kept.tab.changes = null
        val state = kept.tab.restoration()
        val at = kept.tab.keptAt
        if (state != null) known += tab
        track { save(kept, state, at) }
    }

    /** For leaving, while the pages still answer: they are asked before anything is waited for. Returns when it is on the disk, or failed and is kept. */
    suspend fun flush() {
        for (kept in open.values.filter { it.due?.isActive == true || it.tab.tier.value == Tier.Live }) {
            kept.due?.cancel()
            saveNow(kept)
        }
        saving.toList().joinAll()
        for (one in owed.values.toList()) save(one.kept, one.state, one.at)
        opened?.flush()
    }

    /** At the front: a key that is ready works also when the phone is locked just then. */
    suspend fun prepare() {
        val files = try { opened() } catch (error: CancellationException) { throw error } catch (_: Exception) { return }
        files.prepare()
    }

    /** Of what is known now. */
    val isAllWritten get() = saving.isEmpty() && owed.isEmpty() && open.values.none { it.due?.isActive == true } && opened?.isAllWritten != false

    private companion object {
        /** No clear has this number: what stands beside it is not given back. */
        const val UNKNOWN = -1L
    }
}
