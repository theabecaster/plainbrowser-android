package com.plainbrowser.core.browsercore

import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Modifier
import java.util.UUID
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** Where the store meets its callers: ids, lists and names they give, observers they add, threads they come from. */
class TabStoreBorderTests : TabStoreTesting() {
    private val saved get() = need(persistence.lastSession)

    // Ids

    /** Taken in, it would put a private address in the regular list, and so in the saved session. */
    @Test fun anIDThatIsOpenIsRefusedBeforeAnythingChanges() {
        val store = makeStore()
        val window = store.windows[0].id
        val a = store.open(url("a"))
        val p = store.open(url("p"), isPrivate = true)
        val heard = ArrayList<TabStoreChange>()
        store.observe { _, change -> heard += change }
        val windows = store.windows
        val tabs = store.tabs.toMap()
        val sent = persistence.recorded.size
        for (id in listOf(a, p)) for (isPrivate in listOf(false, true)) for (behind in listOf(false, true)) {
            assertThrows(IllegalArgumentException::class.java) {
                store.open(url("secret"), window = window, inBackground = behind, isPrivate = isPrivate, id = id)
            }
        }
        assertEquals(windows, store.windows)
        assertEquals(tabs, store.tabs)
        assertEquals(sent, persistence.recorded.size)
        assertEquals(emptyList<TabStoreChange>(), heard)
        store.close(a)
        assertEquals(a, store.open(url("a"), id = a), "a closed one is free again")
    }

    /** A damaged stack: brought back, its private tab would stand in the regular list. */
    @Test fun aPrivateTabInTheSavedStackNeverComesBack() {
        val window = newID()
        val secret = TabEntry(url = url("secret"), isPrivate = true, createdAt = clock.now)
        val page = TabEntry(url = url("page"), createdAt = clock.now)
        val batch = ClosedTabBatch(closedAt = clock.now, tabs = listOf(secret, page).map { ClosedTab(it, window, 0, null) })
        val store = makeStore(TabSession(listOf(WindowSession(window, emptyList(), listOf(null), 0)), recentlyClosed = listOf(batch)))
        store.save()
        assertEquals(listOf(page), saved.recentlyClosed.flatMap { it.tabs }.map { it.entry })
        assertEquals(listOf(page.id), store.reopenLastClosed())
        expect(saved.tabs.none { it.isPrivate } && secret.id !in saved.windows[0].tabIDs)
    }

    /** A damaged database: private entries among the saved tabs, in a list, a split and a pane, with a child that names one as its opener. */
    @Test fun aPrivateTabInASavedSessionIsNotRestored() {
        val window = newID()
        fun entry(name: String, isPrivate: Boolean = false, opener: TabID? = null) =
            TabEntry(url = url(name), title = name, openerID = opener, isPrivate = isPrivate, createdAt = clock.now)
        val listed = entry("secret", isPrivate = true)
        val loose = entry("loose", isPrivate = true)
        val page = entry("page")
        val child = entry("child", opener = listed.id)
        val session = TabSession(
            listOf(WindowSession(window, listOf(listed.id, page.id, child.id), listOf(listed.id), 0,
                splits = listOf(TabSplit(tabs = listOf(listed.id, page.id))))),
            listOf(listed, page, child, loose),
        )
        val store = makeStore(session)
        store.save()
        val read = store.windows.single()
        assertEquals(setOf(page.id, child.id), store.tabs.keys)
        assertEquals(emptyList<TabID>(), read.privateTabIDs)
        expect(setOf(listed.id, loose.id).none { it in read.tabIDs || it in read.panes || it in read.splits.flatMap { split -> split.tabs } })
        for (secret in listOf(listed, loose)) {
            expect(saved.tabs.none { it.id == secret.id } && saved.windows.none { secret.id in it.tabIDs || secret.id in it.panes })
            expect(secret.url.orEmpty() !in saved.toString() && store.windowID(secret.id) == null)
        }
        // Its child stays an ordinary tab, and closing it finds a neighbour, not the opener that is not there.
        store.select(child.id)
        store.close(child.id)
        assertEquals(page.id, store.selectedTabID(window))
    }

    /** A damaged database: a tab stands once, where it was read first. */
    @Test fun aTabListedTwiceIsInOnePlace() {
        val (x, y, z) = List(3) { TabEntry(url = url("t$it"), createdAt = clock.now) }
        val (one, two) = List(2) { newID() }
        val store = makeStore(TabSession(
            listOf(WindowSession(one, listOf(x.id, y.id, x.id), listOf(x.id), 0), WindowSession(two, listOf(y.id, z.id), listOf(y.id), 0)), listOf(x, y, z),
        ))
        assertEquals(listOf(listOf(x.id, y.id), listOf(z.id)), store.windows.map { it.tabIDs })
        assertEquals(listOf(one, one, two), listOf(x, y, z).map { store.windowID(it.id) })
        assertEquals(listOf<TabID?>(null), store.windows[1].panes)
    }

    /** An opener of another profile (a damaged database) never takes the pane: its page is signed in as somebody else. */
    @Test fun anOpenerOfAnotherProfileTakesNoPane() {
        val work = Profile(name = "Work")
        val opener = TabEntry(url = url("work"), profileID = work.id, createdAt = clock.now)
        val stays = TabEntry(url = url("stays"), createdAt = clock.now)
        val child = TabEntry(url = url("child"), openerID = opener.id, createdAt = clock.now)
        val last = TabEntry(url = url("last"), createdAt = clock.now)
        val entries = listOf(opener, stays, child, last)
        val session = TabSession(listOf(WindowSession(newID(), entries.map { it.id }, listOf(child.id), 0)), entries, profiles = listOf(Profile.personal, work))
        for (closing in listOf(listOf(child.id), listOf(child.id, last.id))) {
            val store = makeStore(session)
            store.close(closing)
            assertEquals(if (closing.size == 1) last.id else stays.id, store.windows[0].selectedTabID)
            assertEquals(Profile.defaultID, store.windows[0].profileID)
        }
    }

    @Test fun aBatchLeavesTheNextTabOnScreenNotThePreviousOne() {
        val store = makeStore()
        val ids = List(4) { store.open(url("t$it")) }
        store.select(ids[1])
        store.close(listOf(ids[1], ids[3]))
        assertEquals(ids[2], store.selectedTabID(store.windows[0].id))
    }

    @Test fun aPinnedTabsChildStandsAfterThePinnedOnes() {
        val store = makeStore()
        val ids = List(3) { store.open(url("t$it")) }
        store.setPinned(true, ids[0])
        store.setPinned(true, ids[1])
        val child = store.open(url("child"), opener = ids[0], inBackground = true)
        assertEquals(listOf(ids[0], ids[1], child, ids[2]), store.windows[0].tabIDs)
    }

    /** The one place that makes a session asks every tab, whatever list a private one stands in. */
    @Test fun aSessionLeavesOutWhatIsPrivateInAnyList() {
        val window = newID()
        val secret = TabEntry(url = url("secret"), isPrivate = true, createdAt = clock.now)
        val page = TabEntry(url = url("page"), createdAt = clock.now)
        val both = listOf(secret.id, page.id)
        val batches = listOf(listOf(secret), listOf(secret, page)).map { tabs ->
            ClosedTabBatch(closedAt = clock.now, tabs = tabs.map { ClosedTab(it, window, 0, null) })
        }
        val session = savedSession(
            listOf(TabWindow(window, tabIDs = both, panes = both, splits = listOf(TabSplit(tabs = both)))),
            listOf(secret, page).associateBy { it.id }, batches, emptyList(),
        )
        val on = session.windows.single()
        assertEquals(listOf(page), session.tabs)
        assertEquals(listOf(page.id), on.tabIDs)
        assertEquals(listOf(null, page.id), on.panes)
        assertEquals(emptyList<TabSplit>(), on.splits)
        assertEquals(listOf(listOf(page)), session.recentlyClosed.map { batch -> batch.tabs.map { it.entry } })
    }

    // Lists

    @Test fun whatACallerDoesWithItsListsLaterChangesNothing() {
        val window = newID()
        val entries = MutableList(6) { TabEntry(url = url("t$it"), createdAt = clock.now) }
        val halves = mutableListOf(entries[0].id, entries[1].id)
        val splits = mutableListOf(TabSplit(tabs = halves, focused = 1))
        val listed = entries.take(4).mapTo(ArrayList()) { it.id }
        val panes = mutableListOf<TabID?>(entries[3].id)
        val closed = mutableListOf(ClosedTab(entries[4], window, 0, null), ClosedTab(entries[5], window, 1, entries[4].id))
        val batches = mutableListOf(ClosedTabBatch(closedAt = clock.now, tabs = closed))
        val profiles = mutableListOf(Profile.personal)
        val windows = mutableListOf(WindowSession(window, listed, panes, 0, splits = splits))
        val open = entries.take(4).toMutableList()
        val store = makeStore(TabSession(windows, open, batches, profiles))
        store.save()
        fun seen() = listOf(store.windows, store.recentlyClosed, store.profiles, store.session, saved).map { it.toString() }
        val before = seen()
        val gone = arrayListOf(newID(), newID())
        val asked = gone.toList()
        store.deleteArchived(gone)

        for (list in listOf(open, halves, splits, listed, panes, closed, batches, profiles, windows, gone)) list.clear()
        assertEquals(before, seen())
        assertEquals(TabChange.DeleteArchived(asked), persistence.recorded.last())
        assertEquals(2, store.reopenLastClosed().size)
    }

    /** A set or list read once stays as it was, whatever the store does next. */
    @Test fun whatTheStoreHandedOutNeverChanges() {
        val store = makeStore()
        val window = store.windows[0].id
        val work = need(store.addProfile("Work"))
        store.openFallback(window, isPrivate = false)
        val idle = store.open(url("idle"))
        val a = store.open(url("a"))
        store.split(window, showing = null)
        clock.advance(100_000)
        store.select(a)
        store.archiveIdleTabs(ArchiveAfter.OneDay)
        val handed = listOf(
            store.windows, store.recentlyClosed, store.profiles, store.fallbackTabIDs, store.emptyHalfTabIDs, store.namedProfileIDs,
            store.deletedProfileIDs, store.unannouncedArchived, store.visibleTabIDs, store.session,
        )
        val then = handed.map { it.toString() }
        expect(store.emptyHalfTabIDs.isNotEmpty() && store.unannouncedArchived.isNotEmpty() && idle !in store.tabs)
        store.takeArchiveNotice(Profile.defaultID)
        store.deleteProfile(work)
        store.closeWindow(window)
        store.openFallback(window, isPrivate = true)
        store.addProfile("Play")
        assertEquals(then, handed.map { it.toString() })
    }

    // Names: one text in two spellings is one text, as in Swift.

    @Test fun twoSpellingsOfAProfileNameAreOneName() {
        val composed = "\uAC00"
        val apart = "\u1100\u1161"
        val store = makeStore()
        val id = need(store.addProfile(composed))
        expect(store.isProfileNameTaken(apart))
        assertEquals(null, store.addProfile(apart))
        val sent = persistence.recorded.size
        expect(store.renameProfile(id, apart), "it has that name already")
        expect(!store.applyRemoteProfiles(listOf(Profile(id, apart))))
        assertEquals(composed, store.profile(id)?.name)
        assertEquals(sent, persistence.recorded.size, "nothing to save")

        val other = Profile(UUID(-1, -1), apart)
        expect(store.applyRemoteProfiles(listOf(other)))
        assertEquals("$apart 2", store.profile(other.id)?.name)
    }

    /** Measured on the iPhone's Foundation (docs/reviews/tab-store-r1-codex.md): what goes depends on the letter before the mark. */
    @Test fun aMarkWrittenOnItsOwnCountsAsFoundationCountsIt() {
        val ka = "\u304B"
        val ga = "\u304C"
        val voiced = "$ka\u3099"
        assertEquals(nameKey(ga), nameKey(voiced))
        assertEquals("a", nameKey("A\u05B7"))
        assertEquals("\u05D0\u05B7", nameKey("\u05D0\u05B7"))
        assertEquals("\u05D0", nameKey("\u05D0\u0301"))
        expect(isOneName(voiced, ga) && isOneName(voiced, ka) && !isOneName(ga, ka))
    }

    @Test fun aSearchFindsATitleInAnotherSpelling() {
        val tab = OpenTabSearch.Candidate(newID(), url("q"), "\u1100\u1161\u1102\u1161", clock.now)
        for (typed in listOf("\uAC00\uB098", "\u1100\u1161\u1102\u1161")) assertEquals(1, OpenTabSearch.matches(typed, listOf(tab), 1).size)
    }

    @Test fun aTitleInAnotherSpellingIsNoChange() {
        val store = makeStore()
        val a = store.open(url("a"), title = "Caf\u00E9")
        val sent = persistence.recorded.size
        store.updatePage(a, url("a"), "Cafe\u0301")
        assertEquals("Caf\u00E9", store.tabs[a]?.title)
        assertEquals(sent, persistence.recorded.size)
        store.updatePage(a, url("a"), "Cafe")
        assertEquals("Cafe", store.tabs[a]?.title)
    }

    // The number of a split's half

    @Test fun aHalfIsAWholeNumberOfSixtyFourBits() {
        val id = newID().iosText
        fun read(focused: String) = SplitsJson.decode("""[{"id":"$id","tabs":[],"focused":$focused}]""").map { it.focused }
        for (left in listOf("0", "9", "-1", "9223372036854775807", "-9223372036854775808")) assertEquals(listOf(0), read(left), left)
        for (right in listOf("1", "1.0", "1e0")) assertEquals(listOf(1), read(right), right)
        for (none in listOf("1.5", "9223372036854775808", "-9223372036854775809", "1e19", "1e400")) assertEquals(emptyList<Int>(), read(none), none)
    }

    // Observers

    /** Runs [body]; what observers threw goes to the thread's handler, which here keeps it. */
    private fun failures(body: () -> Unit): List<String?> {
        val thread = Thread.currentThread()
        val old = thread.uncaughtExceptionHandler
        val found = ArrayList<String?>()
        thread.uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, error -> found += error.message }
        try {
            body()
        } finally {
            thread.uncaughtExceptionHandler = old
        }
        return found
    }

    @Test fun anObserverRemovedDuringAChangeHearsNoMore() {
        val store = makeStore()
        val heard = ArrayList<String>()
        lateinit var stop: () -> Unit
        store.observe { _, _ -> stop() }
        stop = store.observe { _, _ -> heard += "removed" }
        store.observe { _, _ -> heard += "stays" }
        store.open(url("a"))
        assertEquals(listOf("stays"), heard)
    }

    @Test fun eachRegistrationIsItsOwn() {
        val store = makeStore()
        var heard = 0
        val observer = TabStoreObserver { _, _ -> heard++ }
        val first = store.observe(observer)
        store.observe(observer)
        store.open(url("a"))
        assertEquals(2, heard)
        first()
        first()
        store.open(url("b"))
        assertEquals(3, heard, "stopped twice, it stops one")
    }

    @Test fun anObserverAddedDuringAChangeHearsTheNextOne() {
        val store = makeStore()
        val heard = ArrayList<String?>()
        var added = false
        store.observe { from, change ->
            if (added) return@observe
            added = true
            from.open(url("b"), title = "second")
            from.observe { _, later -> heard += later.tabs.first { it.opened }.after?.title }
            expect(change.tabs.isNotEmpty())
        }
        store.open(url("a"), title = "first")
        assertEquals(emptyList<String?>(), heard, "both were made before it came")
        store.open(url("c"), title = "third")
        assertEquals(listOf<String?>("third"), heard)
    }

    @Test fun anObserverThatThrowsStopsNoOtherAndLosesNothing() {
        val store = makeStore()
        val heard = ArrayList<String?>()
        store.observe { from, change ->
            val title = change.tabs.first { it.opened }.after?.title
            if (title == "first") from.open(url("b"), title = "second")
            error("on $title")
        }
        store.observe { _, change -> heard += change.tabs.first { it.opened }.after?.title }
        var opened: TabID? = null
        val reported = failures {
            opened = store.open(url("a"), title = "first")
            assertEquals(listOf<String?>("first", "second"), heard)
        }
        assertEquals("first", store.tabs[need(opened)]?.title, "the call gave its answer")
        assertEquals(listOf<String?>("on first", "on second"), reported)
        assertEquals(1, failures { store.open(url("c"), title = "third") }.size)
        assertEquals(listOf<String?>("first", "second", "third"), heard)
    }

    // The first profile

    /** Its translated name, and always the id that tabs saved before profiles belong to. */
    @Test fun theFirstProfileHasItsNameInTheAppsLanguage() {
        val page = TabEntry(url = url("a"), createdAt = clock.now)
        val store = TabStore(TabSession(tabs = listOf(page)), persistence, personalName = "Personal (es)")
        assertEquals(listOf(Profile(Profile.defaultID, "Personal (es)")), store.profiles)
        assertEquals(setOf(page.id), store.tabs.keys)
        expect(store.deleteProfile(store.profiles[0].id).isEmpty() && store.profiles.size == 1)
        val named = TabSession(profiles = listOf(Profile(Profile.defaultID, "Mine")))
        assertEquals("Mine", TabStore(named, personalName = "Personal (es)").profiles.single().name, "a saved name stays")
    }

    // The thread

    /** Every public member there is, so a new one that forgets the check fails here. */
    @Test fun everyPublicMemberRefusesAnotherThread() {
        val store = makeStore()
        val a = store.open(url("a"))
        val some = mapOf<Class<*>, Any>(
            UUID::class.java to newID(), String::class.java to "x", Boolean::class.java to true, Int::class.java to 0, Int::class.javaObjectType to 0,
            Boolean::class.javaObjectType to true, List::class.java to emptyList<Any>(), Map::class.java to emptyMap<Any, Any>(), Set::class.java to emptySet<Any>(),
            Function1::class.java to { _: Any -> false }, TabStore::class.java to store, TabStoreObserver::class.java to TabStoreObserver { _, _ -> },
            ArchiveAfter::class.java to ArchiveAfter.Never, Instant::class.java to clock.now, TabThumbnail::class.java to TabThumbnail("x", 1),
            TabEntry::class.java to TabEntry(createdAt = clock.now), Continuation::class.java to Continuation<Any?>(EmptyCoroutineContext) {},
        )
        val members = TabStore::class.java.declaredMethods
            .filter { Modifier.isPublic(it.modifiers) && !Modifier.isStatic(it.modifiers) && !it.isSynthetic && '$' !in it.name }
        expect(members.size > 70, "${members.size}")
        val before = store.session.toString()
        val open = members.filter { member ->
            val arguments = member.parameterTypes.map { some[it] ?: error("give a $it for ${member.name}") }.toTypedArray()
            val failure = elsewhere {
                try {
                    member.invoke(store, *arguments)
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            }
            !isRefusal(failure)
        }
        assertEquals(emptyList<String>(), open.map { it.name }.sorted())
        assertEquals(before, store.session.toString())
        expect(a in store.tabs)
    }

    /** The one live view, and the function that ends an observer. */
    @Test fun whatTheStoreHandedOutRefusesAnotherThreadToo() {
        val store = makeStore()
        val a = store.open(url("a"))
        val tabs = store.tabs
        val stop = store.observe { _, _ -> }
        val uses = listOf<() -> Any?>({ tabs[a] }, { tabs.size }, { a in tabs }, { tabs.keys.size }, { tabs.values.toList() }, { tabs.entries.toList() }, { stop() })
        assertEquals(emptyList<Int>(), uses.indices.filter { !isRefusal(elsewhere { uses[it]() }) })
        assertEquals(listOf(a), tabs.keys.toList())
        store.open(url("b"))
        assertEquals(2, tabs.size, "it follows the store")
    }

    private fun isRefusal(failure: Throwable?) = failure is IllegalStateException && "belongs to" in failure.message.orEmpty()

    private fun elsewhere(body: () -> Any?): Throwable? {
        var failure: Throwable? = null
        Thread { failure = runCatching(body).exceptionOrNull() }.apply { start() }.join()
        return failure
    }
}
