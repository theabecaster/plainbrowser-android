package com.plainbrowser.engine.systemsync

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.shared.SearchWidgetContent
import com.plainbrowser.core.shared.SharedFavorite
import com.plainbrowser.core.shared.SharedFavoritesFile
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.signposts.WriteSites
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.Favicon
import com.plainbrowser.core.storage.FaviconMetadata
import com.plainbrowser.core.storage.faviconMetadata
import com.plainbrowser.core.storage.favicons
import com.plainbrowser.core.storage.favoritesChanges
import com.plainbrowser.core.storage.insertMissingFavicons
import java.io.IOException
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** Loads the icon of a site that Plain has none of. */
fun interface SiteIcons {
    /** A small PNG, null when the site has none to give. [page] is a favorite's address. */
    suspend fun icon(page: String): ByteArray?
}

/**
 * Keeps the widget's file in step with the favorites, whoever changes them (iOS: SystemSync/SystemSync.swift). It opens no database but Personal's: the
 * favorites and the icons of another profile cannot get into the file.
 *
 * A favorite whose site has no stored icon has it loaded once in a process, and stored for the app's own lists too. The favorites are the only addresses
 * that are ever asked. No tab is, so no private one.
 *
 * @param file asked for once, off the main thread.
 * @param redraw the widget has something new to read.
 * @param icons null: a site without an icon has none.
 */
class SystemSync(
    private val databases: Databases,
    private val scope: CoroutineScope,
    file: () -> SharedFavoritesFile,
    private val redraw: () -> Unit,
    private val icons: SiteIcons? = null,
) {
    private class Written(val name: String, val icon: FaviconMetadata)

    private val file by lazy(file)

    /** One thing at a time, to its end: what an icon or a clear writes never undoes a later change of the favorites. It guards all that follows. */
    private val turn = Mutex()

    /** Null until they are followed. */
    private var favorites: List<SharedFavorite>? = null

    /** What the file holds. Null: not known. */
    private var inFile: List<SharedFavorite>? = null

    /** The icons that lie beside the file, by site. */
    private val written = HashMap<String, Written>()

    /** Each site is asked once, whatever it answers. */
    private val asked = HashSet<String>()

    /** What loads belongs to it. A clear ends it, and what comes back after that is stored nowhere. */
    private var round = newRound()
    private var isClearing = false

    /** Loads that have not answered, those that wait for a slot too. */
    private var open = 0
    private val loaded = ArrayList<Favicon>()

    /** Icons that are stored and not yet named in the file. */
    private var unnamed = 0

    /** Counts through a clear: what was ended and has not stopped yet still holds its slot. */
    private val slots = Semaphore(FixedChoices.favoriteIconFetchConcurrency)

    /** Writes the favorites now and after each change, until the caller ends. */
    suspend fun follow() {
        val database = databases.main()
        database.favoritesChanges().collect { rows ->
            turn.withLock {
                favorites = rows.map { SharedFavorite.of(it.url, it.title) }
                if (update(database, isNewList = true)) load(database)
            }
        }
    }

    /** Before the stored icons are cleared. When this returns, no icon that was loading is stored any more. */
    suspend fun stopIcons() = turn.withLock {
        isClearing = true
        round.cancel()
        round = newRound()
        open = 0
        loaded.clear()
        unnamed = 0
    }

    /** After a clear. The favorites stay, and each of their sites may be asked again. */
    suspend fun loadIconsAgain() = turn.withLock {
        isClearing = false
        asked.clear()
        if (favorites == null) return@withLock
        val database = databases.main()
        if (update(database, isNewList = false)) load(database)
    }

    private fun newRound() = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))

    /** False when it could not be written: the next change tries again. */
    private suspend fun update(database: AppDatabase, isNewList: Boolean): Boolean {
        try {
            // A file that cannot be read is not an empty list: it is written anew.
            val before = inFile ?: try { file.read() } catch (_: IOException) { null }
            val now = withIcons(favorites.orEmpty(), database)
            if (now != before) {
                file.write(now)
                val named = now.mapNotNullTo(HashSet()) { it.icon }
                file.removeIcons(named)
                written.values.retainAll { it.name in named }
                if (isNewList || before == null || shown(now) != shown(before)) redraw()
            }
            inFile = now
            return true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            inFile = null
            WriteFailures.note(WriteSites.widgetFavorites, error)
            return false
        }
    }

    private fun shown(favorites: List<SharedFavorite>) = favorites.take(SearchWidgetContent.SLOTS)

    /** Loads only the pictures that are not written yet, a few at a time: there may be thousands. */
    private suspend fun withIcons(favorites: List<SharedFavorite>, database: AppDatabase): List<SharedFavorite> {
        val stored = database.faviconMetadata(favorites.mapNotNullTo(HashSet()) { it.iconSite })
        for (sites in stored.keys.filter { written[it]?.icon != stored[it] }.chunked(FixedChoices.favoriteIconSaveBatchSize)) {
            for ((site, icon) in database.favicons(sites)) written[site] = Written(file.writeIcon(icon.data), FaviconMetadata(icon.updatedAt, icon.data.size))
        }
        return favorites.map { favorite -> favorite.copy(icon = favorite.iconSite?.takeIf { it in stored }?.let { written[it]?.name }) }
    }

    private fun load(database: AppDatabase) {
        val icons = icons ?: return
        if (isClearing) return
        val missing = favorites.orEmpty().mapNotNull { favorite -> favorite.iconSite?.takeIf { it !in written && asked.add(it) }?.let { it to favorite.url } }
        open += missing.size
        for ((site, page) in missing) round.launch {
            val picture = slots.withPermit { icons.iconOrNull(page) }
            turn.withLock {
                // The lock may be free and then does not look.
                currentCoroutineContext().ensureActive()
                answered(site, picture, database)
            }
        }
    }

    private suspend fun SiteIcons.iconOrNull(page: String): ByteArray? = try {
        icon(page)
    } catch (_: Exception) {
        // Its own time limit looks like a cancellation, and is an answer too.
        currentCoroutineContext().ensureActive()
        null
    }

    private suspend fun answered(site: String, picture: ByteArray?, database: AppDatabase) {
        open -= 1
        if (picture != null) loaded += Favicon(site, picture, Clock.System.now())
        val size = FixedChoices.favoriteIconSaveBatchSize
        if (open > 0 && loaded.size < size) return
        val sites = loaded.map { it.host }
        try {
            // An icon that a visit stored meanwhile stays, and is the one that the file gets.
            database.insertMissingFavicons(loaded)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            WriteFailures.note(WriteSites.faviconSave, error)
        }
        loaded.clear()
        unnamed += sites.size
        // The whole list is written each time, so a long one waits for more icons. The widget does not.
        val isDue = open == 0 || unnamed >= maxOf(size, favorites.orEmpty().size / 8) || shown(favorites.orEmpty()).any { it.iconSite in sites }
        if (unnamed == 0 || !isDue) return
        unnamed = 0
        val _ = update(database, isNewList = false)
    }
}
