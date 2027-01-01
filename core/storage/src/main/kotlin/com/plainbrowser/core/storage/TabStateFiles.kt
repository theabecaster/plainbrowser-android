package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.browsercore.uuidOrNull
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.storage.SealedFiles.Answer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What each regular tab needs to come back, one sealed file for a tab (docs/plan/04, D8; docs/plan/02, 2.7; iOS: `TabStateStore`). A private tab has none:
 * [save] refuses it, and [PrivateTabsFiles] keeps what it may.
 *
 * All writes go through here in their order, and of one tab only the newest is written. A state carries the clear generation at which it was
 * *captured*. Where that is not the present one, or nobody knows it, what websites kept in the tab counts no more: it is neither written nor given back.
 *
 * A file that does not open is kept. Its tab opens at its address, and what is saved for it is dropped until the person goes to another page there.
 */
class TabStateFiles(
    private val sealed: SealedFiles,
    private val generation: ClearGeneration,
    private val rest: suspend () -> Unit = { delay(FixedChoices.storeWriteRetryDelay) },
) {
    sealed interface Read {
        data class Found(val state: TabRestorationState) : Read

        /** The tab has only its address, for now or for good: nothing was ever kept, or it is lost. */
        data object None : Read

        /** Something is there, and cannot be read now. Until the person goes to another page nothing may take its place. */
        data object Unreadable : Read
    }

    private class Save(val state: TabRestorationState, val capturedAt: Long?, val replacesUnread: Boolean)

    /** No caller owns a write, so none can cut it short. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** One write, read or clear at a time. */
    private val turn = Mutex()

    /** Guards what follows. */
    private val lock = Any()
    private val waiting = LinkedHashMap<TabID, Save>()
    private var worker: Job? = null
    private var retry: Job? = null

    /**
     * The tabs whose file was there and did not open when they were asked for. Their page came by its address alone, so what it says by itself is no
     * successor of what the file has, also once the file opens again. It is dropped until the person goes to another page there, or the file was read after all.
     */
    private val unread = HashSet<TabID>()

    /** The tabs saved in this process. They are nobody's leftovers, whatever the database says. */
    private val saved = HashSet<TabID>()

    /**
     * Returns at once. [capturedAt]: `ClearGeneration.current` as the engine gave the state. [replacesUnread]: the person went to another page in the tab, so a
     * file that did not open holds nothing of it any more.
     */
    fun save(tab: TabID, isPrivate: Boolean, state: TabRestorationState, capturedAt: Long?, replacesUnread: Boolean = false) = synchronized(lock) {
        if (isPrivate) return@synchronized
        if (replacesUnread) unread -= tab else if (tab in unread) return@synchronized
        val before = waiting.remove(tab)
        waiting[tab] = Save(state.copied(), capturedAt, replacesUnread || before?.replacesUnread == true)
        saved += tab
        start()
    }

    /** With the lock. */
    private fun start() {
        if (worker == null) worker = scope.launch {
            // One that fails does not keep the others from their turn.
            val failed = HashSet<Save>()
            while (true) {
                val (tab, save) = synchronized(lock) {
                    waiting.entries.firstOrNull { it.value !in failed }?.toPair().also { if (it == null) worker = null }
                } ?: break
                if (!turn.withLock { write(tab) }) failed += save
            }
        }
    }

    /** What the tab comes back with, the newest that was saved. */
    suspend fun read(tab: TabID): Read = scope.async {
        turn.withLock {
            val next = synchronized(lock) { waiting[tab] }
            if (next != null) return@withLock Read.Found(next.counting())
            when (val answer = sealed.read(tab.iosText, ::decode)) {
                is Answer.Present -> {
                    synchronized(lock) { unread -= tab }
                    Read.Found(answer.content.counting())
                }
                Answer.Absent, Answer.Lost -> {
                    synchronized(lock) { unread -= tab }
                    Read.None
                }
                Answer.NotNow, Answer.Refused -> {
                    synchronized(lock) { unread += tab }
                    Read.Unreadable
                }
            }
        }
    }.await()

    /** Writes everything saved so far. Returns when it is on the disk, or failed and waits. */
    suspend fun flush() = scope.async {
        for (tab in synchronized(lock) { waiting.keys.toList() }) { val _ = turn.withLock { write(tab) } }
        // One that the worker has taken is being written.
        turn.withLock { }
    }.await()

    /** Nothing waits, and nothing has failed. */
    val isAllWritten: Boolean get() = synchronized(lock) { waiting.isEmpty() }

    /** Gets the key ready while the phone is unlocked. Then a write works as the phone locks. */
    suspend fun prepare() = try {
        sealed.prepare()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        note(error)
    }

    /**
     * Clear History and Data, the part of the open, archived and recently closed tabs: every file is written anew without what websites kept in it. The
     * generation was raised before, so nothing older comes after. Throws when one could not be: then this runs again.
     */
    suspend fun clearSiteData() = scope.async {
        turn.withLock {
            // What a write that was cut short left holds the same.
            sealed.removeUnfinished()
            val answers = sealed.rewrite(sealed.names().filter { uuidOrNull(it) != null }, ::decode) { _, save ->
                if (save.state.holdsSiteData) encode(Save(save.state.withoutSiteData(), save.capturedAt, false)) else null
            }
            if (answers.any { it == Answer.NotNow || it == Answer.Refused }) throw SealedFiles.UnreadException()
        }
    }.await()

    /** Deletes the files of tabs that are gone. [kept]: every tab the database names, and the open ones. Only once the session is read. */
    suspend fun removeOrphans(kept: Set<TabID>) = scope.async {
        try {
            turn.withLock {
                sealed.tidy()
                for (name in sealed.names()) {
                    val tab = uuidOrNull(name)
                    if (tab == null || (tab !in kept && synchronized(lock) { tab !in saved })) sealed.delete(name)
                }
            }
        } catch (error: Exception) {
            WriteFailures.note(WriteSites.orphanedTabStates, error)
        }
    }.await()

    /** With the turn. False when it failed: it waits again, unless something newer does. */
    private suspend fun write(tab: TabID): Boolean {
        val save = synchronized(lock) { waiting[tab] } ?: return true
        try {
            val content = encode(Save(save.counting(), save.capturedAt, false))
            try {
                sealed.write(tab.iosText, content, save.replacesUnread)
            } catch (_: SealedFiles.UnreadException) {
                // Nobody has asked for it in this process. What does not open keeps its place, and this is dropped.
                val answer = sealed.read(tab.iosText, ::decode)
                if (answer != Answer.NotNow && answer != Answer.Refused) sealed.write(tab.iosText, content) else synchronized(lock) {
                    // Something newer may have come, and that one goes over the file.
                    if (waiting[tab] === save) unread += tab
                }
            }
        } catch (error: Exception) {
            note(error)
            synchronized(lock) {
                if (retry?.isActive != true) retry = scope.launch {
                    rest()
                    synchronized(lock) {
                        retry = null
                        start()
                    }
                }
            }
            return false
        }
        synchronized(lock) { if (waiting[tab] === save) { val _ = waiting.remove(tab) } }
        return true
    }

    private fun Save.counting() = if (capturedAt != null && capturedAt == generation.current) state else state.withoutSiteData()

    private fun note(error: Exception) = WriteFailures.note(WriteSites.tabRestorationState, error)

    private fun encode(save: Save) = ByteWriter(FORM).apply {
        optional(save.capturedAt, ::long)
        state(save.state)
    }.toByteArray()

    private fun decode(content: ByteArray): Save? = ByteReader.read(content, FORM) {
        val capturedAt = optional(::long)
        Save(state(), capturedAt, replacesUnread = false)
    }

    private companion object {
        const val FORM = 1
    }
}
