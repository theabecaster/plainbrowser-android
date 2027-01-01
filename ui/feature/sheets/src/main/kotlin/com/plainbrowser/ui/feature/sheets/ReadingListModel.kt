package com.plainbrowser.ui.feature.sheets

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.ReadingListItem
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the Reading List screen reads and changes: that of the window's profile. */
interface ReadingListStore {
    /** Unread pages first, the newest saved on top; then the read ones, the last read on top. An empty [text]: all of them. */
    suspend fun items(text: String, limit: Int): List<ReadingListItem>
    /** Its page was opened at [date]: that counts only for a page that is still unread. */
    suspend fun opened(url: String, date: Instant)
    /** Read at [date], or unread with null. */
    suspend fun setRead(id: Long, date: Instant?)
    suspend fun remove(id: Long)
    /** After each change of the list, whoever made it: another app shares a page into it while the screen is open. */
    fun changes(): Flow<Unit>
}

/**
 * @property site the page's host, or its address when it has none
 * @property minutes to read the saved copy; null without one
 */
data class ReadingListRow(val id: Long, val url: String, val title: String, val site: String, val minutes: Int?, val isRead: Boolean) {
    override fun toString() = "ReadingListRow"
}

/**
 * @property isLoaded false until the first read has ended
 * @property hasFailed the last read did, which is not an empty list
 * @property couldNotChange a change was not saved, and the person has not been told
 */
data class ReadingListState(
    val unread: List<ReadingListRow> = emptyList(), val read: List<ReadingListRow> = emptyList(), val isLoaded: Boolean = false, val hasFailed: Boolean = false, val couldNotChange: Boolean = false,
) {
    val isEmpty get() = isLoaded && !hasFailed && unread.isEmpty() && read.isEmpty()
}

/**
 * The pages saved to read later (ReadingListModel.swift): unread ones, then read ones, searched by title and address. A change shows at once, and the
 * store follows in the same order. On the main thread.
 *
 * @param scope outlives the screen: a change is saved also when the sheet has gone
 */
class ReadingListModel(private val store: ReadingListStore, private val scope: CoroutineScope, private val now: () -> Instant = Clock.System::now) {
    private val shown = MutableStateFlow(ReadingListState())
    val state: StateFlow<ReadingListState> = shown.asStateFlow()

    private var text = ""
    /** Fair: who asks first has it first. So a read waits for the changes made before it. */
    private val turns = Mutex()
    private var read: Job? = null
    private var follows: Job? = null

    /** As the trace names them. */
    @Suppress("EnumEntryName") private enum class Edit { read, unread, delete }

    fun load() {
        readAgain()
        if (follows?.isActive == true) return
        follows = scope.launch {
            if (tried { store.changes().collect { readAgain() } } != null) return@launch
            // Once more after a fault, with a read for what was missed. After a second one the next opening follows again.
            readAgain()
            val _ = tried { store.changes().collect { readAgain() } }
        }
    }

    fun search(typed: String) {
        val text = typed.trim()
        if (text == this.text) return
        this.text = text
        readAgain(FixedChoices.historySearchDelay)
    }

    /** Its page opens: from now on it is read. */
    fun opened(row: ReadingListRow) {
        Signposter.event(Signposts.readingListOpen)
        if (!FixedChoices.readingListMarksReadOnOpen || row.isRead) return
        val date = now()
        change({ it.marked(row.id, true) }) { store.opened(row.url, date) }
    }

    fun toggleRead(row: ReadingListRow) {
        Signposter.event(Signposts.readingListEdit, if (row.isRead) Edit.unread else Edit.read)
        val date = if (row.isRead) null else now()
        change({ it.marked(row.id, !row.isRead) }) { store.setRead(row.id, date) }
    }

    fun delete(row: ReadingListRow) {
        Signposter.event(Signposts.readingListEdit, Edit.delete)
        change({ it.without(row.id) }) { store.remove(row.id) }
    }

    fun told() = shown.update { it.copy(couldNotChange = false) }

    /** The screen has gone. What is being changed goes on. */
    fun close() {
        read?.cancel()
        follows?.cancel()
    }

    /**
     * On top of its part: the read after the change puts an unread page where its day has it. The row asked from may be older than the list, which no longer
     * has the page, or has another title for it.
     */
    private fun ReadingListState.marked(id: Long, isRead: Boolean): ReadingListState {
        val moved = (unread + read).find { it.id == id }?.copy(isRead = isRead) ?: return this
        return without(id).run { if (isRead) copy(read = listOf(moved) + read) else copy(unread = listOf(moved) + unread) }
    }

    private fun ReadingListState.without(id: Long) = copy(unread = unread.filter { it.id != id }, read = read.filter { it.id != id })

    private fun change(show: (ReadingListState) -> ReadingListState, save: suspend () -> Unit) {
        // It has the list as it was.
        read?.cancel()
        shown.update(show)
        scope.launch {
            if (turns.withLock { tried { save() } } == null) shown.update { it.copy(couldNotChange = true) }
        }
        readAgain()
    }

    private fun readAgain(after: Duration = Duration.ZERO) {
        read?.cancel()
        read = scope.launch {
            delay(after)
            Signposter.interval(Signposts.readingListLoad) {
                val found = turns.withLock { tried { store.items(text, FixedChoices.readingListLimit) } }
                // The store may answer, or fail, after a newer read or a change took this one's place.
                currentCoroutineContext().ensureActive()
                val (read, unread) = found.orEmpty().mapNotNull(::row).partition { it.isRead }
                shown.update { it.copy(unread = unread, read = read, isLoaded = true, hasFailed = found == null) }
            }
        }
    }

    private fun row(item: ReadingListItem): ReadingListRow? {
        val address = HostDisplay.page(item.url)
        return ReadingListRow(item.id ?: return null, item.url, item.title?.trim()?.ifEmpty { null } ?: address, HostDisplay.host(item.url)?.removePrefix("www.") ?: address, item.readingMinutes, item.isRead)
    }

    private suspend fun <T : Any> tried(what: suspend () -> T): T? = try { what() } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { null }
}
