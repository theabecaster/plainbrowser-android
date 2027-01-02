package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.uuidOrNull
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.storage.SealedFiles.Answer
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What each regular tab needs to come back, one sealed file for a tab (docs/plan/04, D8; docs/plan/02, 2.7; iOS: `TabStateStore`). A private tab has none:
 * [save] refuses it, and [PrivateTabsFiles] keeps what it may.
 *
 * It is there from the start of the process, whether the disk and the Keystore answer or not. What is saved waits here until it is on the disk, or something newer of
 * the same tab takes its place: this is the only place of a state that is not written yet, and whoever reads looks here first. One that could not be written is tried
 * again with the next save, at [flush], at [prepare], at [triesAgain], and when another file could be read or written. Nothing tries by itself after a while.
 *
 * A state carries the clear generation at which it was *captured*. Where that is not the present one, or nobody knows it, what websites kept in the tab counts no
 * more: it is neither written nor given back, also from what waits here.
 *
 * What [read] makes of a file:
 * ```
 * there is none                                        None
 * damaged, in its content or in the key that it holds   Unreadable, and None from the second start on that finds the same: then it is deleted
 * larger than any of Plain's                           as one that is damaged, and nobody reads more of it than its header
 * from a later Plain                                   Unreadable, however often
 * the disk or the folder fails                         Unreadable, however often
 * the phone is locked, the Keystore fails or is slow   Unreadable, however often
 * its key is gone or broken                            Unreadable, however often. It goes with its tab, or with a clear that finds the same at a second start
 * ```
 * Whether anything takes the place of one that is Unreadable is the tab's to say: [save] always replaces.
 */
class TabStateFiles(private val sealed: SealedFiles, private val generation: ClearGeneration, on: CoroutineDispatcher = Dispatchers.IO) {
    sealed interface Read {
        data class Found(val state: TabRestorationState) : Read {
            /** The clear number that it was checked against. */
            var at: Long? = null
                internal set
        }

        /** The tab has only its address: nothing was ever kept, or it is lost. */
        data object None : Read

        /** Something is there, and cannot be read now. */
        data object Unreadable : Read
    }

    /** @property capturedAt null: before anybody knew the number, so of [ClearGeneration.first] */
    private class Save(val state: TabRestorationState, val capturedAt: Long?)

    /** No caller owns a write, so none can cut it short. */
    private val scope = CoroutineScope(SupervisorJob() + on)

    /** One write, read or clear at a time. */
    private val turn = Mutex()

    /** Guards what follows. */
    private val lock = Any()
    private val waiting = LinkedHashMap<TabID, Save>()
    private var worker: Job? = null

    /** How often there was a reason to try: something new, or a sign that writing works. The [worker] ends only once it has seen the last one. */
    private var reasons = 0L

    /** The tabs saved in this process. They are nobody's leftovers, whatever the database says. */
    private val saved = HashSet<TabID>()

    /** Their files will not open in this process. Nobody asks the disk or the Keystore for them again. */
    private val shut = HashSet<TabID>()

    private suspend fun <T> inTurn(work: suspend () -> T): T = turn.withLock {
        if (generation.current == null) generation.load()
        work()
    }

    /** Returns at once. [capturedAt]: `ClearGeneration.current` as the engine gave the state. */
    fun save(tab: TabID, isPrivate: Boolean, state: TabRestorationState, capturedAt: Long?) = synchronized(lock) {
        if (isPrivate) return@synchronized
        val _ = waiting.remove(tab)
        waiting[tab] = Save(state.copied(), capturedAt)
        saved += tab
        triesAgain()
    }

    /** Nothing new to save, and a write that failed may work now. */
    fun triesAgain() { val _ = start() }

    /** Writes what waits, each once for every reason to. Null: nothing waits. */
    private fun start(): Job? = synchronized(lock) {
        reasons++
        if (worker == null && waiting.isNotEmpty()) worker = scope.launch(start = CoroutineStart.LAZY) { works() }
        worker?.also { val _ = it.start() }
    }

    private suspend fun works() {
        var seen = -1L
        val failed = HashSet<Save>()
        while (true) {
            val (tab, save) = synchronized(lock) {
                if (seen != reasons) failed.clear()
                seen = reasons
                waiting.entries.firstOrNull { it.value !in failed }?.toPair().also { if (it == null) worker = null }
            } ?: return
            if (!inTurn { write(tab) }) failed += save
        }
    }

    /** What the tab comes back with, the newest that was saved. What waits is given without a look at the disk. */
    suspend fun read(tab: TabID): Read = (if (generation.current == null) null else waits(tab)) ?: Read.Unreadable.takeIf { synchronized(lock) { tab in shut && tab !in waiting } } ?: scope.async {
        val read = inTurn {
            waits(tab) ?: try {
                when (val answer = sealed.read(tab.iosText, losesWithKey = false, decode = ::decode)) {
                    is Answer.Present -> answer.content.run { found(state, capturedAt) }
                    Answer.Absent, Answer.Lost -> Read.None
                    Answer.NotNow, Answer.Refused -> Read.Unreadable
                    Answer.Shut -> Read.Unreadable.also { synchronized(lock) { shut += tab } }
                }
            } catch (error: IOException) {
                note(error)
                Read.Unreadable
            }
        }
        if (read != Read.Unreadable) triesAgain()
        read
    }.await()

    private fun waits(tab: TabID) = synchronized(lock) { waiting[tab] }?.run { found(state, capturedAt ?: generation.first) }

    /** The number is asked for once: a clear may come at any moment. */
    private fun found(state: TabRestorationState, capturedAt: Long?): Read {
        val now = generation.current
        return Read.Found(if (now != null && capturedAt == now) state else state.withoutSiteData()).apply { at = now }
    }

    /** Writes everything saved so far. Returns when it is on the disk, or failed and waits. */
    suspend fun flush() { start()?.join() }

    /** Nothing waits, and nothing has failed. */
    val isAllWritten: Boolean get() = synchronized(lock) { waiting.isEmpty() }

    /**
     * Gets the key ready while the phone is unlocked. Then a write works as the phone locks. What could not be written before is tried again. The number of the clear is
     * known from here on: without it nothing that a page keeps would come back in another view.
     */
    suspend fun prepare() {
        try {
            inTurn { }
            sealed.prepare()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            note(error)
        }
        triesAgain()
    }

    /**
     * Clear History and Data, the part of the open, archived and recently closed tabs: every file is written anew without what websites kept in it before
     * the number was raised. What is of the present number came after the clear and stays. Throws when one could not be: then this runs again.
     */
    suspend fun clearSiteData() = scope.async {
        inTurn {
            // What a write that was cut short left holds the same.
            sealed.removeUnfinished()
            // Each is asked anew, and may be deleted, also if this breaks off at another one.
            synchronized(lock) { shut.clear() }
            val names = sealed.names().filter { uuidOrNull(it) != null }
            val answers = sealed.rewrite(names, ::decode) { _, save ->
                if (save.state.holdsSiteData && !isOfNow(save.capturedAt)) encode(Save(save.state.withoutSiteData(), save.capturedAt)) else null
            }
            if (answers.any { it == Answer.NotNow || it == Answer.Refused }) throw SealedFiles.UnreadException()
        }
    }.await()

    private fun isOfNow(at: Long?) = generation.current.let { it != null && it == (at ?: generation.first) }

    /** Deletes the files of tabs that are gone. [kept]: every tab the database names, and the open ones. Only once the session is read. */
    suspend fun removeOrphans(kept: Set<TabID>) = scope.async {
        try {
            sealed.tidy()
            for (name in sealed.names()) {
                val tab = uuidOrNull(name)
                if (tab != null && tab in kept) continue
                // A tab that is opened meanwhile gets its turn in between.
                inTurn { if (tab == null || synchronized(lock) { tab !in saved }) sealed.delete(name) }
            }
        } catch (error: Exception) {
            WriteFailures.note(WriteSites.orphanedTabStates, error)
        }
    }.await()

    /** With the turn. False when it failed: it waits again, unless something newer does. */
    private suspend fun write(tab: TabID): Boolean {
        val save = synchronized(lock) { waiting[tab] } ?: return true
        try {
            val number = generation.current
            val state = if (number != null && (save.capturedAt ?: generation.first) == number) save.state else save.state.withoutSiteData()
            sealed.write(tab.iosText, encode(Save(state.fitting(sealed.room), number)), replacesUnread = true)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            note(error)
            return false
        }
        synchronized(lock) {
            if (waiting[tab] === save) { val _ = waiting.remove(tab) }
            shut -= tab
            // Writing works: what failed before has another try.
            reasons++
        }
        return true
    }

    private fun note(error: Exception) = WriteFailures.note(WriteSites.tabRestorationState, error)

    private fun encode(save: Save) = ByteWriter(FORM).apply {
        optional(save.capturedAt, ::long)
        state(save.state)
    }.toByteArray()

    private fun decode(content: ByteArray): Save? = ByteReader.read(content, FORM) {
        val capturedAt = optional(::long)
        Save(state(), capturedAt)
    }

    private companion object {
        const val FORM = 1
    }
}

/**
 * With as much of the list as fits into [room] bytes, the pages nearest to the one that the tab is on. The engine gives no address over 2 MB and no title over 4096
 * characters, so that page, which stands in the state twice, always fits into a file of `tabStateFileLimit`.
 */
internal fun TabRestorationState.fitting(room: Long): TabRestorationState {
    val sizes = entries.map { sizeOf(it.address) + sizeOf(it.title) + NUMBERS }
    var size = sizeOf(address) + sizeOf(title) + sizeOf(storage?.address) + sizeOf(storage?.values) + sizeOf(engine?.version) + (engine?.bytes?.size ?: 0) + sizes.sum() + NUMBERS
    var from = 0
    var to = entries.size
    while (size > room && to - from > 1) size -= if (current - from >= to - 1 - current) sizes[from++] else sizes[--to]
    val near = if (to - from == entries.size) this else copy(entries = entries.subList(from, to), current = current - from)
    return if (size > room) near.withoutSiteData() else near
}

/** In UTF-8, or a little more. */
private fun sizeOf(text: String?): Long = text?.sumOf { (if (it.code < 0x80) 1 else if (it.code < 0x800) 2 else 3).toLong() } ?: 0

/** What stands beside the texts of a state or an entry: lengths, places, yes and no. */
private const val NUMBERS = 128L
