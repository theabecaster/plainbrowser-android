package com.plainbrowser.engine.systemsync

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.shared.SharedFavorite
import com.plainbrowser.core.storage.AppTabs
import com.plainbrowser.core.storage.HistoryVisit
import com.plainbrowser.core.storage.favicon
import com.plainbrowser.core.storage.favorites
import com.plainbrowser.core.storage.moveFavorite
import com.plainbrowser.core.storage.recentVisits
import com.plainbrowser.core.storage.removeFavicon
import com.plainbrowser.core.storage.removeFavorite
import com.plainbrowser.core.storage.renameFavorite
import java.io.IOException
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The favorites on their way into the widget's file, over a real database and a real disk (iOS: SystemSyncTests, without Spotlight). */
class SystemSyncTests {
    private val batch = FixedChoices.favoriteIconSaveBatchSize
    private val most = FixedChoices.favoriteIconFetchConcurrency

    private fun names(count: Int, start: String = "site") = List(count) { "$start$it" }
    private fun hosts(names: Collection<String>) = names.map { "$it.example" }
    private fun icons(names: Collection<String>) = names.associate { "$it.example" to picture(it) }
    private fun List<SharedFavorite>.titles() = map { it.title }

    @Test fun followsWhoeverChangesTheFavorites() = stage {
        follow()
        until { it.isEmpty() }
        favorite("a", "b", "c")
        until { it.titles() == listOf("a", "b", "c") }
        val database = databases.main()
        val stored = database.favorites()
        database.moveFavorite(stored[2].id!!, emptyList())
        until { it.titles() == listOf("c", "a", "b") }
        database.renameFavorite(stored[0].id!!, "Heron")
        until { it.titles() == listOf("c", "Heron", "b") }
        database.removeFavorite(page("b"))
        until { it.titles() == listOf("c", "Heron") }
        // Also behind the fourth, which the widget does not show.
        favorite("d", "e")
        until { it.size == 4 }
        favorite("f")
        until { it.size == 5 }
        redraws.until { it == lists.value.size }
    }

    @Test fun anUnchangedListWritesNothing() = stage {
        favorite("a")
        file.write(databases.main().favorites().map { SharedFavorite.of(it.url, it.title) })
        lists.value = emptyList()
        follow()
        favorite("b")
        until { it.titles() == listOf("a", "b") }
        assertEquals(1, lists.value.size, "the launch wrote the list again")
        redraws.until { it == 1 }
    }

    @Test fun aFileThatCannotBeReadIsWrittenAnew() = stage {
        widget.mkdirs()
        file.file.writeText("{damaged")
        follow()
        until { it.isEmpty() }
        redraws.until { it == 1 }
    }

    @Test fun aFailedWriteIsWrittenAgain() = stage {
        favorite("a")
        // A file where the folder should be.
        widget.writeText("")
        val first = follow()
        failures.until { it.size == 1 }
        assertEquals("write failed at systemSync.favorites: IO 0", failures.value.single())
        first.cancelAndJoin()
        assertEquals(0, redraws.value, "nothing new to read")
        assertTrue(widget.delete())
        // The same list.
        follow()
        until { it.titles() == listOf("a") }
        redraws.until { it == 1 }
    }

    @Test fun favoritesCarryTheIconsOfTheirSites() = stage {
        icon("a")
        favorite("www.a", "b")
        follow()
        until { it.size == 2 }
        assertEquals(mapOf("www.a" to "picture a", "b" to null), shown())
        // A visit gives the site another one, and one goes.
        icon("a", "new", second = 1)
        icon("b")
        favorite("c")
        until { it.size == 3 }
        assertEquals(mapOf("www.a" to "picture new", "b" to "picture b", "c" to null), shown())
        databases.main().removeFavicon("b.example")
        favorite("d")
        until { it.size == 4 }
        sync.stopIcons()
        assertEquals(mapOf("www.a" to "picture new", "b" to null, "c" to null, "d" to null), shown())
        assertEquals(1, file.icons.list()!!.size, "icons that nobody names")
        assertEquals(shown(), file.widget().run { favorites.associate { it.title to icons[it.url]?.decodeToString() } }, "what the widget reads")
    }

    @Test fun withoutALoaderASiteWithoutAnIconHasNone() = stage {
        favorite("a")
        follow()
        until { it.size == 1 }
        sync.stopIcons()
        sync.loadIconsAgain()
        assertEquals(mapOf("a" to null), shown())
        assertEquals(1, lists.value.size)
    }

    private val some = MadeUpSites(icons(listOf("a", "c")))

    @Test fun aSiteWithoutAnIconIsAskedOnce() = stage(some) {
        icon("b")
        favorite("a", "b", "none")
        follow()
        until { list -> list.count { it.icon != null } == 2 }
        assertEquals("picture a", databases.main().favicon("a.example")!!.data.decodeToString(), "the app's own lists have it too")
        // "none" gave nothing, and "a" may be a favorite twice.
        databases.main().removeFavorite(page("a"))
        favorite("www.a", "c")
        until { list -> list.titles() == listOf("b", "none", "www.a", "c") && list.last().icon != null }
        assertEquals(hosts(listOf("a", "c", "none")), some.asked.sorted())
        assertEquals(mapOf("b" to "picture b", "none" to null, "www.a" to "picture a", "c" to "picture c"), shown())
    }

    private val slow = MadeUpSites(icons(listOf("a")), held = hosts(listOf("a")))

    @Test fun theIconOfAVisitWins() = stage(slow) {
        favorite("a")
        follow()
        slow.state.until { it.open == 1 }
        icon("a", "of the page")
        slow.release("a.example")
        until { it.single().icon != null }
        assertEquals(mapOf("a" to "picture of the page"), shown())
        assertEquals("picture of the page", databases.main().favicon("a.example")!!.data.decodeToString())
    }

    private val many = names(2 * batch + 8)
    private val all = MadeUpSites(icons(many), held = hosts(many))

    @Test fun aFewAtOnceAndWrittenInBatches() = stage(all) {
        favorite(*many.toTypedArray())
        follow()
        all.state.until { it.open == most }
        for (site in hosts(many)) all.release(site)
        until { list -> list.size == many.size && list.all { it.icon != null } }
        assertEquals(hosts(many).sorted(), all.asked.sorted())
        assertEquals(most, all.state.value.most, "loads at once")
        assertEquals(listOf(0, batch, 2 * batch, many.size), lists.value.map { list -> list.count { it.icon != null } })
        assertEquals(many.associateWith { "picture $it" }, shown())
    }

    /** The list of an import is written whole each time, so a long one waits for an eighth of its icons. */
    private val long = names(12 * batch)
    private val import = MadeUpSites(icons(long))

    @Test fun aLongListIsNotWrittenForEveryBatch() = stage(import) {
        for (name in names(4, "first")) icon(name)
        favorite(*names(4, "first").toTypedArray())
        favorite(*long.toTypedArray())
        follow()
        until { list -> list.size == long.size + 4 && list.all { it.icon != null } }
        // 196 favorites: 24 icons are due, which is after two batches.
        assertEquals(listOf(4) + List(6) { 4 + 2 * batch * (it + 1) }, lists.value.map { list -> list.count { it.icon != null } })
        sync.stopIcons()
        assertEquals(1, redraws.value, "the widget shows none of them")
    }

    private val quick = names(batch, "quick")
    private val oneSlow = MadeUpSites(icons(quick + "slow"), held = hosts(listOf("slow")))

    @Test fun aSlowSiteKeepsNobodyWaiting() = stage(oneSlow) {
        favorite("slow")
        follow()
        oneSlow.state.until { it.open == 1 }
        favorite(*quick.toTypedArray())
        until { list -> list.count { it.icon != null } == batch }
        assertEquals(1, oneSlow.state.value.open, "the slow one still loads")
        oneSlow.release("slow.example")
        until { list -> list.size == batch + 1 && list.all { it.icon != null } }
    }

    private val widgetFirst = MadeUpSites(icons(quick + "slow"), held = hosts(listOf("slow")))

    @Test fun theWidgetDoesNotWaitForALongList() = stage(widgetFirst) {
        for (name in long) icon(name)
        favorite(*quick.toTypedArray(), "slow", *long.toTypedArray())
        follow()
        until { list -> list.count { it.icon != null } == long.size + batch }
        assertEquals(1, widgetFirst.state.value.open, "the slow one still loads")
        redraws.until { it == 2 }
    }

    private val broken = SiteIcons { page ->
        when (page) {
            page("late") -> withTimeout(1.milliseconds) { awaitCancellation() }
            page("broken") -> throw IOException("no network")
            else -> picture("good")
        }
    }

    @Test fun aLoadThatFailsIsAnAnswer() = stage(broken) {
        favorite("late", "broken", "good")
        follow()
        until { list -> list.size == 3 && list.last().icon != null }
        assertEquals(mapOf("late" to null, "broken" to null, "good" to "picture good"), shown())
    }

    // --- Clear History and Data ---

    private val cleared = MadeUpSites(icons(listOf("a", "b")), held = hosts(listOf("a")))

    @Test fun aClearEndsTheLoadsAndTheyBeginAgain() = stage(cleared) {
        icon("c")
        favorite("a", "c")
        follow()
        cleared.state.until { it.open == 1 }
        assertEquals("picture c", shown()["c"])
        sync.stopIcons()
        cleared.state.until { it.ended == listOf("a.example") }
        databases.main().removeFavicon("c.example")
        // A change of the favorites while the rows go.
        favorite("b")
        until { it.size == 3 }
        sync.stopIcons()
        assertEquals(listOf("a.example"), cleared.asked, "nobody is asked during a clear")
        assertNull(shown()["c"])

        sync.loadIconsAgain()
        cleared.state.until { it.asked.size == 4 && it.open == 1 }
        cleared.release("a.example")
        until { list -> list.titles() == listOf("a", "c", "b") && list[0].icon != null && list[2].icon != null }
        assertEquals(mapOf("a" to "picture a", "c" to null, "b" to "picture b"), shown())
    }

    @Test fun aClearTakesTheIconsOutOfTheFile() = stage {
        icon("a")
        favorite("a")
        follow()
        until { it.singleOrNull()?.icon != null }
        sync.stopIcons()
        databases.main().removeFavicon("a.example")
        sync.loadIconsAgain()
        assertEquals(mapOf("a" to null), shown())
        assertEquals(emptyList<String>(), file.icons.list()!!.toList())
        assertEquals(2, redraws.value)
    }

    private val stubborn = MadeUpSites(icons(listOf("a")), held = hosts(listOf("a")), isStubborn = true)

    @Test fun whatComesBackAfterAClearIsStoredNowhere() = stage(stubborn) {
        favorite("a")
        follow()
        stubborn.state.until { it.open == 1 }
        sync.stopIcons()
        stubborn.release("a.example")
        endedLoads()
        sync.stopIcons()
        assertNull(databases.main().favicon("a.example"))
        assertEquals(mapOf("a" to null), shown())
    }

    private val six = names(most)
    private val full = MadeUpSites(icons(six), held = hosts(six), isStubborn = true)

    @Test fun loadsThatAClearEndedStillCount() = stage(full) {
        favorite(*six.toTypedArray())
        follow()
        full.state.until { it.open == most }
        repeat(2) {
            sync.stopIcons()
            sync.loadIconsAgain()
        }
        assertEquals(most, full.asked.size, "somebody was asked beside those that still load")
        for (site in hosts(six)) full.release(site)
        until { list -> list.all { it.icon != null } }
        assertEquals(most, full.state.value.most)
        assertEquals(six.associateWith { "picture $it" }, shown())
    }

    @Test fun aClearBeforeTheFavoritesAreFollowedWritesNothing() = stage {
        favorite("a")
        sync.stopIcons()
        sync.loadIconsAgain()
        assertNull(file.read())
    }

    // --- What must never get out ---

    private val asked = MadeUpSites(icons(listOf("favorite", "private", "ordinary", "visited")))

    /** Open tabs and visits are in the same database, and a private tab is open: no site hears of any of it. */
    @Test fun noTabMakesTheQueueAskASite() = stage(asked) {
        val database = databases.main()
        follow()
        until { it.isEmpty() }
        coroutineScope {
            val turns = CoroutineScope(coroutineContext + Job())
            val tabs = AppTabs(turns, databases::main, { "start 1" }, { emptyList() }, { Duration.ZERO }, UUID::randomUUID) { session, writer -> TabStore(session, writer) }
            val window = tabs.claim(null, isNewWindow = false, task = 1)
            tabs.load()
            tabs.store.open(page("private"), window = window, isPrivate = true)
            tabs.store.open(page("ordinary"), window = window)
            tabs.flush()
            turns.cancel()
        }
        database.history.record(HistoryVisit(page("visited"), "visited", Clock.System.now()))
        database.history.flush()
        assertEquals(1, database.recentVisits(10).size)
        favorite("favorite")
        until { it.singleOrNull()?.icon != null }
        // After a clear all are asked again that ever are.
        sync.stopIcons()
        database.removeFavicon("favorite.example")
        sync.loadIconsAgain()
        until { it.single().icon == null }
        until { it.single().icon != null }
        assertEquals(hosts(listOf("favorite", "favorite")), asked.asked)
        assertEquals(mapOf("favorite" to "picture favorite"), shown())
    }

    /** scripts/widget-file-mutants.py names it too. */
    private val profile = UUID.fromString("00000000-0000-4000-8000-00000000000b")

    /** The other profile has favorites of its own, an icon for a site that both have, and the same picture under another site. */
    @Test fun nothingOfAnotherProfileGetsIntoTheFile() = stage {
        val other = databases.database(profile)!!
        favorite("mine", "both")
        icon("mine", "shared")
        favorite("both", "theirs", database = other)
        icon("both", "of the other profile", second = 5, database = other)
        icon("theirs", "shared", database = other)
        follow()
        until { it.size == 2 }
        assertEquals(mapOf("mine" to "picture shared", "both" to null), shown())
        favorite("later", database = other)
        favorite("next")
        until { it.size == 3 }
        assertEquals(mapOf("mine" to "picture shared", "both" to null, "next" to null), shown())
        // Personal's favorite goes, and the picture with it, whoever else has it.
        databases.main().removeFavorite(page("mine"))
        until { it.titles() == listOf("both", "next") }
        sync.stopIcons()
        assertEquals(emptyList<String>(), file.icons.list()!!.toList())
        assertNotNull(other.favicon("theirs.example"))
    }

    private val forPersonal = MadeUpSites(icons(listOf("both", "theirs")))

    @Test fun anotherProfileMakesTheQueueAskNobody() = stage(forPersonal) {
        val other = databases.database(profile)!!
        favorite("both", "theirs", database = other)
        icon("both", "of the other profile", database = other)
        favorite("both")
        follow()
        until { it.singleOrNull()?.icon != null }
        sync.stopIcons()
        assertEquals(hosts(listOf("both")), forPersonal.asked)
        assertEquals(mapOf("both" to "picture both"), shown(), "Personal has its own")
        assertEquals("picture of the other profile", other.favicon("both.example")!!.data.decodeToString())
    }
}
