package com.plainbrowser.app

import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.AddressBarSuggestions
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.storage.EmptyFieldContent
import com.plainbrowser.core.storage.KeptPage
import com.plainbrowser.ui.shell.SearchRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** Where a profile's pages for the empty field come from. Nothing of it runs on the main thread. */
internal interface EmptyFieldReads {
    /** With every visit that was told before, else it fails. Null: the profile was deleted. */
    suspend fun content(profile: ProfileID): EmptyFieldContent?
    /** Once at the start, then after each change of what [content] reads. */
    fun changes(profile: ProfileID): Flow<Unit>
    /** After each delete of visits. */
    fun deletes(profile: ProfileID): Flow<Unit>
}

/**
 * What the empty field offers of each profile, read ahead so that its first frame has it (iOS: `refreshFocusContent` and `noteVisit`). One for the app, on the main
 * thread: a visit in one window is there for the next one.
 */
internal class EmptyFieldPages(private val scope: CoroutineScope, private val reads: EmptyFieldReads) {
    private val all = HashMap<ProfileID, OfProfile>()

    /** Begins to read and to follow [profile], unless that runs already. */
    fun of(profile: ProfileID): OfProfile = all.getOrPut(profile) { OfProfile(profile) }.also { it.follow() }

    /** The page leads the recent ones at once, before it is written. Never for a page of a private tab. */
    fun visited(profile: ProfileID, address: String, title: String?) { all[profile]?.visited(address, title) }

    /** A title that came after its visit. It makes no page: that visit may have been deleted. */
    fun named(profile: ProfileID, address: String, title: String) { all[profile]?.named(address, title) }

    internal inner class OfProfile(private val profile: ProfileID) {
        /** Null until it has been read once: nothing is known. What cannot be read is empty. */
        var content: EmptyFieldContent? = null
            private set
        /** More may be there than [content] has: it could not be read, or visits were deleted and nobody knows yet which are left. */
        var isPart = false
            private set
        private var isFollowed = false
        /** Asks for a read, while it is followed. */
        private var asks: Channel<Unit>? = null
        private var hasFailed = false
        private val listeners = ArrayList<() -> Unit>()
        /** A read that began before the last one of these may lack a visit, or have what was deleted. */
        private var turns = 0

        /** @return ends it */
        fun observe(changed: () -> Unit): () -> Unit {
            listeners += changed
            return { val _ = listeners.remove(changed) }
        }

        fun follow() {
            if (isFollowed) {
                if (hasFailed) { val _ = asks?.trySend(Unit) }
                return
            }
            isFollowed = true
            val _ = scope.launch {
                try { followAll() } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { } finally { isFollowed = false }
                // The next opening tries again.
                if (content == null) put(EmptyFieldContent.Empty, isPart = true)
            }
        }

        private suspend fun followAll() = coroutineScope {
            val changed = Channel<Unit>(Channel.CONFLATED).also { asks = it }
            val deletes = launch {
                reads.deletes(profile).collect {
                    turns++
                    content?.let { put(it.copy(recent = emptyList()), isPart = true) }
                    val _ = changed.trySend(Unit)
                }
            }
            val reading = launch { for (change in changed) read() }
            reads.changes(profile).collect { val _ = changed.trySend(Unit) }
            // The database has closed, or the profile is gone.
            deletes.cancel()
            val _ = changed.close()
            reading.join()
        }

        private suspend fun read() {
            var found: EmptyFieldContent?
            do {
                val before = turns
                hasFailed = false
                val load = Signposter.begin(Signposts.focusContentLoad)
                found = try { reads.content(profile) } catch (stopped: CancellationException) { throw stopped } catch (_: Exception) { hasFailed = true; null } finally { Signposter.end(Signposts.focusContentLoad, load) }
            } while (before != turns)
            // What is there stays, and the next opening tries again.
            if (!hasFailed) put(found ?: EmptyFieldContent.Empty, isPart = false)
            else if (content == null) put(EmptyFieldContent.Empty, isPart = true)
        }

        private fun put(next: EmptyFieldContent, isPart: Boolean = this.isPart) {
            if (next == content && isPart == this.isPart) return
            content = next
            this.isPart = isPart
            for (listener in listeners.toList()) listener()
        }

        internal fun visited(address: String, title: String?) {
            turns++
            val content = content ?: return
            val key = AddressBarSuggestions.addressKey(address)
            fun KeptPage.isIt() = AddressBarSuggestions.addressKey(url) == key
            if (content.favorites.any { it.isIt() }) return
            val name = title?.ifEmpty { null } ?: content.recent.firstOrNull { it.isIt() }?.title
            put(content.copy(recent = (listOf(KeptPage(address, name)) + content.recent.filterNot { it.isIt() }).take(EmptyFieldContent.READ)))
        }

        internal fun named(address: String, title: String) {
            turns++
            val content = content ?: return
            val key = AddressBarSuggestions.addressKey(address)
            put(content.copy(recent = content.recent.map { if (AddressBarSuggestions.addressKey(it.url) == key) it.copy(title = title) else it }))
        }
    }
}

/**
 * The rows before anything is typed, nearest first (`focusItems`). A private field has nothing of what was visited or closed.
 *
 * @param page the address on the screen, which is never offered; null where there is none
 */
internal fun emptyFieldRows(content: EmptyFieldContent, page: String?, isPrivate: Boolean, closed: List<SearchRow.Closed>): List<SearchRow> {
    val taken = HashSet<String>()
    if (page != null) taken += AddressBarSuggestions.addressKey(page)
    val unread = content.unread.filter { taken.add(AddressBarSuggestions.addressKey(it.url)) }
        .map { SearchRow.Suggested(AddressBarSuggestion.Page(it.url, it.title, isFavorite = false, isSaved = true)) }
    if (isPrivate) return if (unread.isEmpty() && content.favorites.isEmpty()) listOf(SearchRow.Hint(isPrivate = true)) else unread
    // A closed tab comes back with its own history: its page is not listed again.
    closed.mapNotNullTo(taken) { row -> row.url?.let(AddressBarSuggestions::addressKey) }
    val recent = content.recent.take(EmptyFieldContent.RECENT).filter { AddressBarSuggestions.addressKey(it.url) !in taken }.take(FixedChoices.focusRecentPages)
        .map { SearchRow.Suggested(AddressBarSuggestion.Page(it.url, it.title, isFavorite = false)) }
    val keepsNothing = recent.isEmpty() && closed.isEmpty() && content.favorites.isEmpty() && content.unread.isEmpty()
    return if (keepsNothing) listOf(SearchRow.Hint(isPrivate = false)) else unread + recent + closed
}

/** The last closes of [profile], the newest first. One of a window that held other profiles too counts its own tabs alone. */
internal fun TabStore.closedRows(profile: ProfileID): List<SearchRow.Closed> =
    recentlyClosed.asReversed().asSequence().mapNotNull { batch ->
        val tabs = batch.tabs.map { it.entry }.filter { it.profileID == profile && !it.isPrivate }
        tabs.firstOrNull()?.let { SearchRow.Closed(batch.id, it.url, it.title, tabs.size) }
    }.take(FixedChoices.focusClosedTabs).toList()
