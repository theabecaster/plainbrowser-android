package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.SharedPage
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.core.sqlite.DatabaseException
import com.plainbrowser.core.sqlite.ResultCode
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where a page from another app goes. */
enum class SharePlace { ReadingList, Favorites }

/** What became of a tap on one of the two. */
enum class ShareAnswer { Added, DiskFull, Failed }

/** What became of a tap on the row for a list. [favorites]: how many are new; null when none of it is stored. */
data class ShareListAnswer(val answer: ShareAnswer, val favorites: ImportedFavorites?)

/**
 * Read Later and Add to Favorites for pages from other apps' share sheets (iOS: SystemSync/ShareSaveImport.swift; docs/plan/04, D15). They always go to
 * Personal. The app has one of these: a share's screen may be made anew while its page is being saved.
 *
 * Storing a page and making it durable are two steps. Once stored only the second is tried again: a page that the person removed meanwhile stays away.
 */
class ShareSaves internal constructor(private val database: suspend () -> AppDatabase) {
    constructor(databases: Databases) : this(databases::main)

    private val saving = AtomicInteger()

    /** Nothing is being saved. It goes on when the screen is gone, so whoever ends the process asks here. */
    val isIdle: Boolean get() = saving.get() == 0

    /** One tap after another. */
    private val turn = Mutex()

    /** For each share whose screen is open, where its page was stored. */
    private val stored = ConcurrentHashMap<String, Set<SharePlace>>()

    /** The same for a list, with what its import said: the next try stores nothing, and would count none. */
    private val lists = ConcurrentHashMap<String, ImportedFavorites>()

    /** For the screen to keep, and to [restore] when it is made anew. */
    fun stored(share: String): Set<SharePlace> = stored[share].orEmpty()

    fun restore(share: String, stored: Set<SharePlace>) = note(share, stored)

    fun storedList(share: String): ImportedFavorites? = lists[share]

    fun restoreList(share: String, stored: ImportedFavorites) {
        val _ = lists.putIfAbsent(share, stored)
    }

    /** The person closed the screen of this share. */
    fun forget(share: String) {
        val _ = stored.remove(share)
        val _ = lists.remove(share)
    }

    private fun note(share: String, places: Set<SharePlace>) {
        if (places.isNotEmpty()) stored.merge(share, places, Set<SharePlace>::plus)
    }

    /** [ShareAnswer.Added] only once the page survives a loss of power. It is finished also when the screen goes. */
    @IgnorableReturnValue
    suspend fun save(page: SharedPage, place: SharePlace): ShareAnswer = durably(place) { database ->
        if (place !in stored(page.share)) {
            when (place) {
                SharePlace.ReadingList -> database.keepShared(page.url, page.title, page.at)
                SharePlace.Favorites -> database.addFavorite(page.url, page.title)
            }
            note(page.share, setOf(place))
        }
    }

    /** A list of addresses goes to the favorites, with the rules of an import (docs/plan/04, D10). */
    @IgnorableReturnValue
    suspend fun saveList(share: String, urls: List<String>): ShareListAnswer {
        val answer = durably(SharePlace.Favorites) { database ->
            if (!lists.containsKey(share)) lists[share] = database.importFavorites(urls.map { ImportedFavorite(it, title = null) })
        }
        return ShareListAnswer(answer, lists[share])
    }

    private suspend fun durably(place: SharePlace, store: suspend (AppDatabase) -> Unit): ShareAnswer {
        val _ = saving.incrementAndGet()
        return try { inTurn(place, store) } finally { val _ = saving.decrementAndGet() }
    }

    private suspend fun inTurn(place: SharePlace, store: suspend (AppDatabase) -> Unit): ShareAnswer = withContext(NonCancellable) {
        turn.withLock {
            Signposter.event(Signposts.shareSave, if (place == SharePlace.ReadingList) ShareMark.reading_list else ShareMark.favorites)
            try {
                val database = database()
                store(database)
                database.makeDurable()
                ShareAnswer.Added
            } catch (error: Exception) {
                if ((error as? DatabaseException)?.resultCode == ResultCode.FULL) ShareAnswer.DiskFull else ShareAnswer.Failed
            }
        }
    }
}

/** What the iPhone's signpost says beside `share.save`. */
@Suppress("EnumEntryName") private enum class ShareMark { reading_list, favorites }
