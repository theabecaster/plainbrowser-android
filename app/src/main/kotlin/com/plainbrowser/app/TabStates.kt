package com.plainbrowser.app

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.pagePlaceWait
import com.plainbrowser.core.browsercore.tabStateReadLimit
import com.plainbrowser.core.browsercore.tabStateSaveDelay
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.core.storage.TabStateFiles.Read
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.TabFile
import com.plainbrowser.engine.web.Tier
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * Brings each regular tab back with its list, its scroll place and its `sessionStorage`, and writes them down as they change.
 * **Nothing of a private tab.** Main thread, [scope]'s.
 *
 * What may be written, and when, is the tab's own to say ([com.plainbrowser.engine.web.TabFile]). What is saved is in [files] at once, and waits there.
 *
 * @param generation the one of the process
 * @param ask gives what [files] has of a tab
 */
class TabStates(private val scope: CoroutineScope, private val generation: ClearGeneration, private val files: TabStateFiles, private val wait: suspend (Duration) -> Unit = { delay(it) }, private val ask: suspend (TabID) -> Read = files::read) {
    private class Kept(val tab: EngineTab) {
        var due: Job? = null

        /** What its file holds, or will. */
        var written: TabRestorationState? = null
        var writtenAt: Long? = null

        /** Its file may open by now, and the answer that is under way may be from before. */
        var isToBeReadAgain = false
    }

    private val open = HashMap<TabID, Kept>()
    private val known = HashSet<TabID>()

    /** Writes that are under way, from the question to the page on. */
    private val saving = HashSet<Job>()

    /** Reads that are under way, also for a tab that was closed since. */
    private val reading = LinkedHashMap<Kept, Job>()

    private var hasSwept = false

    /**
     * The files of tabs that nobody has any more go, once in a process and late enough to be in nobody's way.
     *
     * @param store has the stored tabs in: without them every file would seem left
     * @param named the tabs that the database names. Where it cannot say, all files stay
     */
    fun sweep(store: TabStore, named: suspend () -> Set<TabID>) {
        if (hasSwept) return
        hasSwept = true
        scope.launch {
            wait(FixedChoices.systemSyncLaunchDelay)
            try {
                val kept = named()
                files.removeOrphans(kept + store.tabs.keys)
            } catch (error: CancellationException) { throw error } catch (_: Exception) { hasSwept = false }
        }
    }

    /** This process has written its file: when it is opened again it comes back from that. */
    fun has(tab: TabID) = tab in known

    /** @param comesBack it waits for its file ([com.plainbrowser.engine.web.EnginePool.makeTab]) */
    fun follow(tab: EngineTab, comesBack: Boolean) {
        if (tab.isPrivate) return
        val kept = Kept(tab)
        open[tab.id] = kept
        tab.clears = { generation.current }
        tab.isUncleared = { at -> generation.current.let { it != null && it == (at ?: generation.first) } }
        tab.changes = { plan(kept) }
        if (comesBack) read(kept)
    }

    /** One limit for all of it: the tab of the same id that was closed a moment ago may still wait for its own. */
    private fun read(kept: Kept) {
        if (kept in reading) {
            kept.isToBeReadAgain = true
            return
        }
        kept.isToBeReadAgain = false
        val (tab, id) = kept.tab to kept.tab.id
        val earlier = reading.entries.lastOrNull { it.key.tab.id == id }?.value
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val limit = launch {
                wait(FixedChoices.tabStateReadLimit)
                tab.waitsNoLonger()
            }
            earlier?.join()
            val read = ask(id)
            limit.cancel()
            reading -= kept
            hasRead(kept, read)
            if (kept.isToBeReadAgain && tab.file.state == TabFile.State.Unreadable && open[id] === kept) read(kept)
        }
        reading[kept] = job
        job.invokeOnCompletion { val _ = reading.remove(kept, job) }
        val _ = job.start()
    }

    private fun hasRead(kept: Kept, read: Read) {
        val tab = kept.tab
        // It was read once more, and the person has gone on since.
        if (tab.file.mayWrite) return
        val isNewer = if (read == Read.Unreadable) tab.cannotRead() else {
            val found = read as? Read.Found
            kept.written = found?.state
            kept.writtenAt = found?.at
            tab.comesBack(found?.state, found?.at)
        }
        if (!isNewer) return
        if (open[tab.id] === kept) plan(kept) else save(kept, tab.restoration(), tab.keptAt)
    }

    private fun plan(kept: Kept) {
        if (open[kept.tab.id] !== kept) return
        kept.due?.cancel()
        kept.due = scope.launch {
            // The address alone would ask for a form's page again: that it is one is written at once.
            if (!kept.tab.isAtForm || !kept.tab.file.mayWrite) wait(FixedChoices.tabStateSaveDelay)
            saveNow(kept)
        }
    }

    /** The page is asked before this returns. */
    private fun saveNow(kept: Kept) {
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val state = kept.tab.freshRestoration(FixedChoices.pagePlaceWait)
            // Closed meanwhile: what it had then is the newer one, and another tab may have its id by now.
            if (open[kept.tab.id] !== kept) return@launch
            // What kept its file from opening may be over.
            if (kept.tab.file.state == TabFile.State.Unreadable) read(kept) else save(kept, state, kept.tab.keptAt)
        }
        saving += job
        job.invokeOnCompletion { saving -= job }
    }

    private fun save(kept: Kept, state: TabRestorationState?, at: Long?) {
        if (state == null || !kept.tab.file.mayWrite) return
        // It may wait for a disk that has room again.
        if (state == kept.written && (state.storage == null || at == kept.writtenAt)) return files.triesAgain()
        kept.written = state
        kept.writtenAt = at
        known += kept.tab.id
        files.save(kept.tab.id, kept.tab.isPrivate, state, at)
    }

    /** Before its page goes. It may be opened again. One that still waits for its file is written once that is read. */
    fun closed(tab: TabID) {
        val kept = open.remove(tab) ?: return
        kept.due?.cancel()
        kept.tab.changes = null
        save(kept, kept.tab.restoration(), kept.tab.keptAt)
    }

    /** For leaving, while the pages still answer: they are asked before anything is waited for. Returns when it is on the disk, or failed and is kept. */
    suspend fun flush() {
        for (kept in open.values.filter { it.due?.isActive == true || it.tab.tier.value == Tier.Live }) {
            kept.due?.cancel()
            saveNow(kept)
        }
        saving.toList().joinAll()
        files.flush()
    }

    /** At the front: a key that is ready works also when the phone is locked just then, and what the phone kept from us may open now. */
    suspend fun prepare() {
        files.prepare()
        open.values.filter { !it.tab.file.mayWrite }.forEach(::read)
    }

    /** Of what is known now. */
    val isAllWritten get() = saving.isEmpty() && open.values.none { it.due?.isActive == true } && reading.keys.none { it.tab.file.isOwed } && files.isAllWritten
}
