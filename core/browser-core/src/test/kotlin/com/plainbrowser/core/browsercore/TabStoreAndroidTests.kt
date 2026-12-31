package com.plainbrowser.core.browsercore

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import java.util.function.IntConsumer
import kotlin.time.Duration.Companion.days
import kotlin.time.measureTime
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** What Android's store adds to the iPhone's rules: precise changes, one thread, reads that make nothing. */
class TabStoreAndroidTests : TabStoreTesting() {
    private val changes = ArrayList<TabStoreChange>()

    private fun observed(count: Int): Pair<TabStore, List<TabID>> {
        val store = makeStore()
        val ids = List(count) { store.open(url("t$it"), window = store.windows[0].id, inBackground = it > 0) }
        store.observe { _, change -> changes += change }
        return store to ids
    }

    private fun only(): TabStoreChange = changes.single().also { changes.clear() }

    @Test fun anObserverHearsOnlyWhatChanged() {
        val (store, ids) = observed(500)
        val window = store.windows[0].id

        store.updatePage(ids[7], url("t7"), "Title")
        only().let { change ->
            val tab = change.tabs.single()
            assertEquals(ids[7], tab.id)
            expect(tab.pageChanged && !tab.opened && !tab.closed && !tab.thumbnailChanged && !tab.pinChanged)
            expect(change.windows.isEmpty() && !change.recentlyClosedChanged && !change.profilesChanged && !change.archiveChanged)
        }

        clock.advance(1)
        store.select(ids[3])
        only().let { change ->
            assertEquals(setOf(ids[0], ids[3]), change.tabs.mapTo(HashSet()) { it.id }, "the tab that left and the one that came")
            val shown = change.windows.single()
            expect(shown.shownChanged && !shown.tabsChanged && !shown.privateTabsChanged && !shown.splitsChanged && !shown.profileChanged)
        }

        store.close(ids[400])
        only().let { change ->
            assertEquals(listOf(ids[400]), change.tabs.map { it.id })
            expect(change.tabs[0].closed && change.windows.single().tabsChanged && !change.windows[0].shownChanged && change.recentlyClosedChanged)
        }

        val private = store.open(url("p"), window = window, inBackground = true, isPrivate = true)
        only().let { change ->
            assertEquals(private, change.tabs.single().id)
            expect(change.tabs[0].opened && change.windows.single().privateTabsChanged && !change.windows[0].tabsChanged)
        }
    }

    @Test fun aCallThatChangesNothingTellsNothing() {
        val (store, ids) = observed(3)
        store.updatePage(ids[1], url("t1"), null)
        store.setPinned(false, ids[1])
        store.close(newID())
        store.select(newID())
        store.renameProfile(Profile.defaultID, Profile.personal.name)
        assertEquals(emptyList<TabStoreChange>(), changes)
    }

    /** One call is one change, whatever it does inside: the reopen of a window's tabs, a merge. */
    @Test fun oneCallIsOneChange() {
        val (store, ids) = observed(20)
        store.closeOtherTabs(ids[0])
        assertEquals(19, only().tabs.count { it.closed })
        store.reopenLastClosed()
        assertEquals(19, only().tabs.count { it.opened })
    }

    /** A change made by an observer reaches everyone after the one it answers, and the store is whole each time. */
    @Test fun aChangeInsideAnObserverComesNext() {
        val store = makeStore()
        val heard = ArrayList<String>()
        store.observe { from, change ->
            if (change.tabs.any { it.opened && it.after?.title == "first" }) from.open(url("b"), title = "second")
            heard += "one:" + change.tabs.first { it.opened }.after?.title
        }
        val stop = store.observe { _, change -> heard += "two:" + change.tabs.first { it.opened }.after?.title }
        store.open(url("a"), title = "first")
        assertEquals(listOf("one:first", "two:first", "one:second", "two:second"), heard)
        stop()
        store.open(url("c"), title = "third")
        assertEquals("one:third", heard.last())
    }

    /** What a window listed stays as it was: another thread may hold it. */
    @Test fun aListHandedOutNeverChanges() {
        val (store, ids) = observed(5)
        val before = store.windows[0]
        val list = before.tabIDs
        val copy = list.toList()
        store.move(ids[0], to = 4)
        store.close(ids[2])
        store.open(url("x"))
        assertEquals(copy, list)
        assertSame(list, before.tabIDs)
    }

    /** The archive's check runs away from the store's thread: what changed meanwhile is checked again. */
    @Test fun aTabTouchedDuringTheArchiveCheckStays() {
        lateinit var store: TabStore
        lateinit var ids: List<TabID>
        val duringCheck = object : BackgroundWork {
            override suspend fun <T> run(work: () -> T): T = work().also {
                store.select(ids[1])
                store.setPinned(true, ids[2])
                store.close(ids[3])
            }
        }
        store = TabStore(TabSession.empty, persistence, { clock.now }, background = duringCheck)
        ids = List(5) { store.open(url("t$it"), inBackground = it > 0) }
        clock.advance(2.days)
        assertEquals(listOf(ids[4]), finished { store.archiveIdle(ArchiveAfter.OneDay) })
        assertEquals(setOf(ids[0], ids[1], ids[2]), store.tabs.keys.toSet())
    }

    /** With 500 tabs, reading by id, by window and counting make no object, and no change makes one for each tab. */
    @Test fun hotReadsAllocateNothing() {
        val store = TabStore(now = { clock.now })
        val window = store.windows[0].id
        val ids = List(500) { store.open(url("t$it"), window = window, inBackground = it > 0) }
        val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
        // Not a Kotlin function type: it would make an object of each number.
        fun bytes(rounds: Int, body: IntConsumer): Long {
            repeat(20_000) { body.accept(it % 500) }
            val before = threads.currentThreadAllocatedBytes
            repeat(rounds) { body.accept(it % 500) }
            return (threads.currentThreadAllocatedBytes - before) / rounds
        }
        var sink = 0
        val reads = bytes(10_000) {
            val id = ids[it]
            if (store.tabs[id]?.isPinned == true) sink++
            if (store.windowID(id) == window) sink++
            if (store.isOnScreen(id)) sink++
            if (store.selectedTabID(window) == id) sink++
            if (store.isFallback(id)) sink++
        }
        // A count walks the list: fewer rounds are enough.
        val counts = bytes(2_000) { sink += store.tabCount(window) + store.userTabCount(window, isPrivate = false) }
        assertEquals(0, reads, "bytes for each look up")
        assertEquals(0, counts, "bytes for each count")
        // 500 tabs at the 16 bytes of the smallest object are 8,000 bytes.
        val switch = bytes(10_000) { store.select(ids[it]) }
        expect(switch < 2_000, "$switch bytes for each switch")
        expect(sink > 0)
        println("COST tabStore.bytes500 lookUp=$reads count=$counts switch=$switch")
    }

    /** Not a limit: numbers of this machine's JVM for the report. */
    @Tag("timing")
    @Test fun timesWithFiveHundredTabs() {
        fun report(name: String, persistence: TabPersistence?) {
            val store = TabStore(persistence = persistence, now = { clock.now })
            val window = store.windows[0].id
            val ids = List(500) { store.open(url("t$it"), window = window, inBackground = it > 0) }
            var sink = 0
            fun middle(body: (Int) -> Unit): String {
                repeat(5_000) { body(it % 500) }
                return List(501) { measureTime { body(it % 500) } }.sorted()[250].toString()
            }
            // One look up is too short for the clock: a million of them.
            val rounds = 1_000_000
            val plain = HashMap(store.tabs)
            val pairs = List(9) {
                measureTime { repeat(rounds) { if (store.tabs[ids[it % 500]] != null) sink++ } } to
                    measureTime { repeat(rounds) { if (plain[ids[it % 500]] != null) sink++ } }
            }
            val nanoseconds = listOf(pairs.minOf { it.first }, pairs.minOf { it.second }).map { it.inWholeNanoseconds / rounds.toDouble() }
            println("COST tabStore.ownerCheck lookUp=${nanoseconds[0]} ns, a map without the check=${nanoseconds[1]} ns")
            println("COST tabStore.$name n=500 lookUp=" + middle { if (store.tabs[ids[it]] != null) sink++ } +
                " count=" + middle { sink += store.tabCount(window) } + " switch=" + middle { store.select(ids[it]) } +
                " openAndClose=" + middle { store.close(store.open(url("x"), window = window)) })
            expect(sink > 0)
        }
        report("times", null)
        report("timesWithSnapshots", persistence)
    }

    @Test fun idsAreReadAndOrderedAsOnTheIPhone() {
        val low = need(uuidOrNull("7FFFFFFF-0000-0000-0000-000000000000"))
        val high = need(uuidOrNull("80000000-0000-0000-0000-000000000000"))
        expect(byIDText.compare(low, high) < 0, "by its text, not as signed numbers")
        assertEquals("7FFFFFFF-0000-0000-0000-000000000000", low.iosText)
        assertEquals(low, uuidOrNull("7fffffff-0000-0000-0000-000000000000"))
        for (bad in listOf("", "1-1-1-1-1", "7FFFFFFF00000000000000000000000000000", "7FFFFFFF-0000-0000-0000-00000000000G", "{7FFFFFFF-0000-0000-0000-0000000000}")) {
            assertEquals(null, uuidOrNull(bad), bad)
        }
    }

    @Test fun splitsAreWrittenInTheIPhonesForm() {
        val a = need(uuidOrNull("0A000000-0000-0000-0000-00000000000B"))
        val b = need(uuidOrNull("0C000000-0000-0000-0000-00000000000D"))
        val split = TabSplit(Profile.defaultID, listOf(a, b), 1)
        val text = """[{"id":"00000000-0000-0000-0000-000000000001","tabs":["0A000000-0000-0000-0000-00000000000B",""" +
            """"0C000000-0000-0000-0000-00000000000D"],"focused":1}]"""
        assertEquals(text, SplitsJson.encode(listOf(split)))
        assertEquals(listOf(split), SplitsJson.decode(text))
        assertEquals("", SplitsJson.encode(emptyList()))
        assertEquals(emptyList<TabSplit>(), SplitsJson.decode(""))
        // The iPhone writes the keys in any order.
        val turned = """[ {"focused":0,"tabs":["${b.iosText}","${a.iosText}"],"id":"${a.iosText}"} , {"tabs":[],"id":"${b.iosText}","focused":9,"new":{"x":[null,true]}} ]"""
        assertEquals(listOf(TabSplit(a, listOf(b, a), 0), TabSplit(b, emptyList(), 0)), SplitsJson.decode(turned))
        // One damaged part and nothing is read, as on the iPhone.
        for (bad in listOf("[", "{}", "[1]", "null", text + "x", text.replace("\"focused\":1", "\"focused\":\"1\""), text.replace("focused", "focus"),
            text.replace(":1}", ":1.5}"), text.replace(":1}", ":null}"), text.replace("0C000000", "0C00000"))) {
            assertEquals(emptyList<TabSplit>(), SplitsJson.decode(bad), bad)
        }
    }

    @Test fun profileNamesAreCleanedAndCompared() {
        assertEquals("Side project", Profile.cleanName("\n Side \u00A0\t project\u2003"))
        assertEquals(null, Profile.cleanName(" \u3000\n"))
        // A family of four is one character to a person.
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67\u200D\uD83D\uDC66"
        assertEquals(family.repeat(FixedChoices.profileNameLimit), Profile.cleanName(family.repeat(FixedChoices.profileNameLimit + 3)))
        val store = makeStore()
        need(store.addProfile("Café"))
        expect(store.isProfileNameTaken("CAFE"))
        expect(!store.isProfileNameTaken("Cafes"))
    }

    @Test fun anAddressKeyIsOnePage() {
        fun key(url: String) = AddressBarSuggestions.addressKey(url)
        assertEquals("example.com", key("https://www.Example.com/"))
        assertEquals("example.com/A?q=1", key("http://user:pw@example.com/A/?q=1#part"))
        assertEquals("example.com:8080/a", key("https://example.com:8080/a//"))
        assertEquals("[::1]:80", key("http://[::1]:80/"))
        assertEquals("[::1]/x", key("http://[::1]/x"))
        assertEquals("example.com?q=a/", key("https://example.com?q=a/"))
        assertEquals("about:blank", key("About:Blank"))
    }

    @Test fun addressesAreSearchedDecoded() {
        assertEquals("el.example/αθήνα", OpenTabSearch.searchableAddress("https://www.el.example/%CE%B1%CE%B8%CE%AE%CE%BD%CE%B1/#top"))
        assertEquals("a.example/%zz", OpenTabSearch.searchableAddress("https://a.example/%zz"))
        assertEquals("a.example/%FF", OpenTabSearch.searchableAddress("https://a.example/%FF"))
        assertThrows(IllegalArgumentException::class.java) { JsonText("[1").read() }
    }
}
