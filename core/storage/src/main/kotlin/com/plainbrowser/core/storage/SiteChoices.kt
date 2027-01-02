package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ContentMode
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HiddenItemsChoices
import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageZoom
import com.plainbrowser.core.sqlite.Database
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What a person chose for single sites, in memory over the main database (iOS: ShellUI/SiteChoiceStores.swift). The app has one of these.
 *
 * [loadFirst] and then [loadOthers] read them at launch, and the first page waits for the first ones (docs/plan/04, D15). From then on they answer at
 * once, on any thread. A change holds at once and is written behind it. It must not come from a private tab: those keep their choices themselves.
 */
class SiteChoices internal constructor(database: suspend () -> AppDatabase, scope: CoroutineScope, pauses: Pauses) {
    constructor(database: suspend () -> AppDatabase, scope: CoroutineScope) : this(database, scope, Pauses())

    /** The rests before a read and a write go again, and the clock. */
    internal class Pauses(
        val read: suspend () -> Unit = { delay(FixedChoices.storeReadRetryDelay) },
        val write: suspend (Duration) -> Unit = { delay(it) },
        val clock: () -> Instant = Clock.System::now,
    )

    val contentModes: SiteChoiceStore<Map<String, ContentMode>, ContentMode> = SiteChoiceStore(ChoiceKinds.contentModes, database, scope, pauses)

    /** Set it through [setPageZoom]. */
    val pageZooms: SiteChoiceStore<Map<String, Double>, Double> = SiteChoiceStore(ChoiceKinds.pageZooms, database, scope, pauses)

    /** Each site's own. The default for all others is a setting. */
    val pageAppearances: SiteChoiceStore<Map<String, PageAppearance>, PageAppearance> = SiteChoiceStore(ChoiceKinds.pageAppearances, database, scope, pauses)
    val hiddenItems: SiteChoiceStore<HiddenItemsChoices, List<String>> = SiteChoiceStore(HiddenItemsKind, database, scope, pauses)

    /** The sites where Plain leaves cookie banners alone. */
    val cookieBannersOff: SiteChoiceStore<Map<String, Unit>, Unit> = SiteChoiceStore(ChoiceKinds.cookieBannersOff, database, scope, pauses)

    /** The sites where nothing is blocked. */
    val blockingOff: SiteChoiceStore<Map<String, Unit>, Unit> = SiteChoiceStore(ChoiceKinds.blockingOff, database, scope, pauses)

    /** The sites whose blocked page the person opened anyway. */
    val openedPages: SiteChoiceStore<Map<String, Unit>, Unit> = SiteChoiceStore(ChoiceKinds.openedPages, database, scope, pauses)

    /** The sites that may open pop-ups by themselves. */
    val popups: SiteChoiceStore<Map<String, Unit>, Unit> = SiteChoiceStore(ChoiceKinds.popups, database, scope, pauses)

    private val all = listOf(contentModes, pageZooms, pageAppearances, hiddenItems, cookieBannersOff, blockingOff, openedPages, popups)

    /** Actual size forgets the site. */
    fun setPageZoom(site: String, zoom: Double) = pageZooms.set(site, zoom.takeIf { it != PageZoom.ACTUAL_SIZE })

    private val ofFirstPage = listOf(contentModes, blockingOff, cookieBannersOff, openedPages, popups, pageAppearances)

    /** Those that say how the first page is asked for, what it may load and open, and how it looks. Returns when each was read, or failed and goes again by itself. True when they are there. */
    @IgnorableReturnValue
    suspend fun loadFirst(): Boolean = load(ofFirstPage)

    /** The others. One of the first that failed keeps its rest before it goes again. */
    @IgnorableReturnValue
    suspend fun loadOthers(): Boolean = load(all - ofFirstPage.toSet())

    @IgnorableReturnValue
    internal suspend fun load(): Boolean = load(all)

    private suspend fun load(stores: List<SiteChoiceStore<*, *>>) = coroutineScope {
        for (store in stores) launch { store.load() }
        stores
    }.all { it.isLoaded }

    /** Writes what waits. Call it when the app leaves the screen. */
    suspend fun flush() = all.forEach { it.flush() }

    /** Clear History and Data: no site has a choice, here and in the database. */
    internal suspend fun clear() = eachInTurn(all.map { store -> store::clear })

    internal companion object {
        /** The rows of every kind that has a table, in the caller's transaction. Those that are a value in `setting` go by their [SettingKey]. */
        fun clear(db: Database) {
            val kinds = ChoiceKinds.run { listOf(contentModes, pageZooms, pageAppearances, HiddenItemsKind, cookieBannersOff, blockingOff) }
            for (kind in kinds) kind.clear(db)
        }
    }
}

/** The choices of one kind: [S] is all of them, [V] that of one site. */
class SiteChoiceStore<S : Any, V : Any> internal constructor(
    private val kind: ChoiceKind<S, V>,
    private val database: suspend () -> AppDatabase,
    scope: CoroutineScope,
    private val pauses: SiteChoices.Pauses,
) {
    private class Change<V>(val site: String, val value: V?, val date: Instant)

    private val reads = LaunchRead(kind.readSite, scope, pauses.read)
    private val writes = KeptBatches<Change<V>>(kind.writeSite, Duration.ZERO, pause = pauses.write, write = ::write)
    private val state = MutableStateFlow(kind.none)

    /** Guards what follows, and every step of [state] with the place of its write. */
    private val lock = Any()

    /** Chosen before the stored ones were read, the last one last: they win. */
    private val edits = LinkedHashMap<String, V?>()

    /** What this launch chose stands alone until this is true. */
    @Volatile var isLoaded = false
        private set

    /** All choices, now and after each change. */
    val choices: StateFlow<S> = state.asStateFlow()

    operator fun get(site: String): V? = kind.values(state.value)[site]
    operator fun contains(site: String): Boolean = get(site) != null

    /** Null forgets the site: it is as if nobody had ever chosen. */
    fun set(site: String, value: V?) = synchronized(lock) {
        val before = kind.values(state.value)
        val next = kind.with(state.value, site, value)
        val after = kind.values(next)
        if (!isLoaded) {
            edits.remove(site)
            edits[site] = value
        }
        val date = pauses.clock()
        // The site itself also when it looks the same: the stored one may be another.
        writes.add((setOf(site) + (before.keys - after.keys)).map { Change(it, after[it], date) })
        // Last: whoever hears of it may choose again at once, and that write has to come behind this one.
        state.value = next
    }

    internal suspend fun load() {
        reads.run {
            if (isLoaded) return@run
            val stored = database().writer.read(kind::read)
            synchronized(lock) {
                if (isLoaded) return@synchronized
                state.value = edits.entries.fold(stored) { all, (site, value) -> kind.with(all, site, value) }
                edits.clear()
                isLoaded = true
            }
        }
    }

    internal suspend fun flush() = writes.flush()

    /** Forgets all, and deletes the rows behind the write on its way. What is chosen from then on is written behind the delete. */
    internal suspend fun clear() = synchronized(lock) {
        edits.clear()
        isLoaded = true
        writes.startAfter({ true }) { database().writer.write(kind::clear) }.also { state.value = kind.none }
    }.await()

    /** Of each site the last choice counts. Where one cannot be written the others are, each by itself; then all of them wait for the next try. */
    private suspend fun write(changes: List<Change<V>>) {
        val writer = database().writer
        val last = changes.associateBy { it.site }.values
        try {
            writer.write { db -> for (change in last) kind.write(db, change.site, change.value, change.date) }
        } catch (failure: Exception) {
            if (failure.isClosedForGood || last.size == 1) throw failure
            for (change in last) { val _ = runCatching { writer.write { db -> kind.write(db, change.site, change.value, change.date) } } }
            throw failure
        }
    }
}

/** For the kinds that are a list of sites. */
fun <S : Any> SiteChoiceStore<S, Unit>.setIn(site: String, isIn: Boolean) = set(site, if (isIn) Unit else null)

/** Each gets its turn, also behind one that failed. Throws the first failure at the end. */
internal suspend fun eachInTurn(works: List<suspend () -> Unit>) {
    val failures = works.mapNotNull { work ->
        try {
            work()
            null
        } catch (error: Exception) {
            error
        }
    }
    failures.firstOrNull()?.let { throw it }
}
