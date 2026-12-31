package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.ArchiveAfter
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.sqlite.arguments
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

/** A tab's post and the chat it came from (docs/plan/04, D8), and what Sign Out does to them (05, 2.24). */
class TabPostTests {
    private val post = TabPost("""{"link":"https://post.example/1"}""", showsPost = true)
    private val opener = TabPostOpener("conversation", "message")

    /** What a new process reads: it has noted nothing. */
    private suspend fun AppDatabase.stored() = TabPosts(tabs).run { posts() to openers() }

    private suspend fun AppDatabase.tabsWithRows() = rows { db ->
        db.texts("SELECT tabID FROM androidPostFrame UNION SELECT tabID FROM androidPostOpener").toSet()
    }

    private fun AppDatabase.note(tab: TabID, post: TabPost? = this@TabPostTests.post, opener: TabPostOpener? = this@TabPostTests.opener) {
        tabPosts.note(tab, isPrivate = false, post)
        tabPosts.note(tab, isPrivate = false, opener) { true }
    }

    /** The post is the page, then waits behind the full site, then Back has used the chat and the post is gone: a death after each. */
    @Test fun eachWriteIsThereAtTheNextStart() = withTabFile { database, folder ->
        val store = database.store()
        val tab = store.open(page("post"))
        store.flush()
        val steps = listOf<Pair<() -> Unit, Pair<TabPost?, TabPostOpener?>>>(
            { database.note(tab) } to (post to opener),
            { database.tabPosts.note(tab, isPrivate = false, post.copy(showsPost = false)) } to (post.copy(showsPost = false) to opener),
            { database.tabPosts.note(tab, isPrivate = false, null as TabPostOpener?) { true } } to (post.copy(showsPost = false) to null),
            { database.tabPosts.note(tab, isPrivate = false, null as TabPost?) } to (null to null),
        )
        var before: Pair<TabPost?, TabPostOpener?> = null to null
        for ((step, after) in steps) {
            val seen = database.deaths(folder.resolve("${after.hashCode()}").also { it.mkdirs() }, folder.resolve("a"), {}) {
                step()
                database.tabs.flush()
            }.map { (file, _) ->
                val left = AppDatabase.open(file)
                val (posts, openers) = left.stored()
                left.end()
                posts[tab] to openers[tab]
            }
            assertEquals(setOf(before, after), seen.toSet())
            before = after
        }
    }

    @Test fun ofTwoHundredAndOnePostsTheOldestNotedGoes() = withTabs { database ->
        val store = database.store()
        val tabs = List(201) { store.open(page("t$it"), inBackground = true) }
        for (tab in tabs.take(200)) database.note(tab, opener = null)
        // Noted again: the second is the oldest now.
        database.note(tabs[0], opener = null)
        database.note(tabs[200], opener = null)
        store.flush()
        val posts = database.stored().first
        assertEquals(tabs.drop(2).dropLast(1) + tabs[0] + tabs[200], posts.keys.toList())
        assertEquals(posts, database.tabPosts.posts(), "the run that noted them says the same")
        assertEquals(200, database.tabsWithRows().size)
    }

    @Test fun openersOverTheLimitBeginAnew() = withTabs { database ->
        val store = database.store()
        val tabs = List(201) { store.open(page("t$it"), inBackground = true) }
        for (tab in tabs.take(200)) database.note(tab, post = null)
        store.flush()
        assertEquals(200, database.stored().second.size)
        database.note(tabs[200], post = null)
        store.flush()
        val next = TabPosts(database.tabs)
        next.note(tabs[5], isPrivate = false, TabPostOpener("new", "m")) { true }
        assertEquals(mapOf(tabs[5] to TabPostOpener("new", "m")), next.openers(), "what this run noted counts")
        database.tabs.flush()
        assertEquals(setOf(tabs[5].iosText), database.tabsWithRows())
    }

    @Test fun aPrivateTabHasNoRow() = withTabs { database ->
        val store = database.store()
        val tab = store.open(page("private"), isPrivate = true)
        database.tabPosts.note(tab, isPrivate = true, post)
        database.tabPosts.note(tab, isPrivate = true, opener) { true }
        database.tabs.flush()
        assertEquals(emptySet<String>(), database.tabsWithRows(), "not for a moment")
        assertTrue(database.tabPosts.posts().isEmpty() && database.tabPosts.openers().isEmpty())
    }

    enum class Leaving { Close, Archive, Profile, Window }

    /** Each way a tab goes, and a death before each statement: no row without its tab, and no tab that stays loses its row. */
    @ParameterizedTest @EnumSource(Leaving::class)
    fun aTabThatGoesTakesItsRowsAlong(leaving: Leaving) = withTabFile { database, folder ->
        val clock = Clock()
        val store = database.store(clock)
        val work = checkNotNull(store.addProfile("Work"))
        val second = store.addWindow()
        val gone = store.open(page("gone"), window = second, profile = work)
        val shown = store.open(page("shown"), window = second, profile = work)
        val stays = store.open(page("stays"), window = store.windows[0].id)
        for (tab in listOf(gone, shown, stays)) database.note(tab)
        store.flush()
        val deaths = database.deaths(folder, folder.resolve("a"), {}) {
            when (leaving) {
                Leaving.Close -> store.close(gone)
                Leaving.Archive -> {
                    clock.advance(2.days)
                    assertEquals(listOf(gone), store.archiveIdle(ArchiveAfter.OneDay))
                }
                Leaving.Profile -> store.deleteProfile(work)
                Leaving.Window -> store.closeWindow(second)
            }
            store.flush()
        }
        val seen = deaths.map { (file, _) ->
            val left = AppDatabase.open(file)
            val open = left.session().tabs.map { it.id.iosText }.toSet()
            assertEquals(open, left.tabsWithRows())
            left.end()
            open
        }.toSet()
        assertEquals(2, seen.size, "before and after")
        assertTrue(gone.iosText !in database.tabsWithRows() && stays.iosText in database.tabsWithRows())
    }

    /** When the writer runs between a close and Reopen Closed Tab: it does, it fails, or it does not run at all. */
    enum class Between { Write, FailedWrite, Nothing }

    /** A reopened tab opens at its address, and Back leads to no chat: in this run, and after the next start. What is noted from then on stays. */
    @ParameterizedTest @EnumSource(Between::class)
    fun aReopenedTabHasNoPost(between: Between) = withTabs { database ->
        val pauses = Pauses()
        val writer = TabSessionWriter(database.writer, pause = pauses::wait)
        val posts = TabPosts(writer).also { writer.endNotes = it::end }
        val store = TabStore(writer.load(THIS_START), writer)
        val (tab, stays) = List(2) { store.open(page("post$it")) }
        fun note(tab: TabID) {
            posts.note(tab, isPrivate = false, post)
            posts.note(tab, isPrivate = false, opener) { true }
        }
        listOf(tab, stays).forEach(::note)
        store.flush()
        if (between == Between.FailedWrite) database.refuse("INSERT ON closedTab")
        store.close(tab)
        when (between) {
            Between.Write -> store.flush()
            Between.FailedWrite -> {
                pauses.end(FixedChoices.tabSaveDelay)
                repeat(FixedChoices.tabWriteAttempts - 1) { pauses.end(FixedChoices.tabWriteRetryDelay) }
                until { FixedChoices.storeWriteRetryDelay in pauses.open }
                database.accept()
            }
            Between.Nothing -> Unit
        }
        assertEquals(listOf(tab), store.reopenLastClosed())
        assertEquals(setOf(stays) to setOf(stays), posts.posts().keys to posts.openers().keys, "this run knows it before it is written")
        store.flush()
        assertEquals(mapOf(stays to post) to mapOf(stays to opener), database.stored())
        note(tab)
        store.flush()
        assertEquals(mapOf(stays to post, tab to post) to mapOf(stays to opener, tab to opener), database.stored())
    }

    /** Also before the session is read, when nothing else of a close is written. */
    @Test fun aTabReopenedWhileUnreadHasNoPost() = withTabs { database ->
        savedTab(database)
        database.makeUnreadable()
        val process = AppProcess(this, database)
        val window = process.claim(9)
        process.app.load()
        val tab = process.store.open(page("post"), window = window)
        database.note(tab)
        process.store.close(tab)
        assertEquals(listOf(tab), process.store.reopenLastClosed())
        database.makeReadable()
        process.app.flush()
        assertEquals(emptyMap<TabID, TabPost>() to emptyMap<TabID, TabPostOpener>(), database.stored())
    }

    /** A death before each step of the disk: the chats are there or gone, the tabs and their posts stay, and Sign Out may be repeated. */
    @Test fun signOutTakesTheChatsAndLeavesTheTabsAndTheirPosts() = withTabFile { database, folder ->
        val store = database.store()
        val tabs = List(3) { store.open(page("t$it")) }
        for (tab in tabs) database.note(tab)
        store.flush()
        val chats = tabs.associateWith { opener }
        val seen = database.deaths(folder, folder.resolve("a"), {}) {
            database.tabPosts.forgetOpeners()
            assertEquals(emptyMap<TabID, TabPostOpener>(), database.tabPosts.openers())
        }.map { (file, _) ->
            val left = AppDatabase.open(file)
            val before = left.stored()
            left.tabPosts.forgetOpeners()
            assertEquals(before.first to emptyMap<TabID, TabPostOpener>(), left.stored())
            left.end()
            before
        }
        assertEquals(setOf(tabs.associateWith { post } to chats, tabs.associateWith { post } to emptyMap()), seen.toSet())
        assertEquals(tabs.associateWith { post } to emptyMap<TabID, TabPostOpener>(), database.stored(), "it is on the disk when it returns")
        assertEquals(tabs.toSet(), store.windows[0].tabIDs.toSet())
    }

    /** One that waits to be written, one that the disk refused, and one that comes when the sign-in is over. */
    @Test fun noChatIsWrittenAfterSignOut() = withTabs { database ->
        val pauses = Pauses()
        val writer = TabSessionWriter(database.writer, pause = pauses::wait)
        val posts = TabPosts(writer)
        val store = TabStore(writer.load(THIS_START), writer)
        val tabs = List(3) { store.open(page("t$it")) }
        store.flush()
        var isOver = false
        database.refuse("INSERT ON androidPostOpener")
        posts.note(tabs[0], isPrivate = false, opener) { !isOver }
        pauses.end(FixedChoices.tabSaveDelay)
        repeat(FixedChoices.tabWriteAttempts - 1) { pauses.end(FixedChoices.tabWriteRetryDelay) }
        until { FixedChoices.storeWriteRetryDelay in pauses.open }
        database.accept()
        posts.note(tabs[1], isPrivate = false, opener) { !isOver }
        posts.note(tabs[1], isPrivate = false, post)
        isOver = true
        posts.forgetOpeners()
        posts.note(tabs[2], isPrivate = false, opener) { !isOver }
        assertEquals(emptyMap<TabID, TabPostOpener>(), posts.openers())
        store.flush()
        assertEquals(mapOf(tabs[1] to post) to emptyMap<TabID, TabPostOpener>(), database.stored())
        posts.note(tabs[2], isPrivate = false, opener) { true }
        store.flush()
        assertEquals(mapOf(tabs[2] to opener), posts.openers(), "the next one's own")
        assertEquals(mapOf(tabs[2] to opener), database.stored().second)
    }

    /** The rows are there still, and nobody gets them. */
    @Test fun aSignOutThatTheDiskRefusesShowsNoChat() = withTabs { database ->
        val store = database.store()
        val tab = store.open(page("t"))
        database.note(tab)
        store.flush()
        database.refuse("DELETE ON androidPostOpener")
        assertTrue(runCatching { database.tabPosts.forgetOpeners() }.isFailure)
        assertEquals(emptyMap<TabID, TabPostOpener>(), database.tabPosts.openers())
        assertEquals(setOf(tab), database.stored().second.keys)
        database.accept()
        database.tabPosts.forgetOpeners()
        assertEquals(emptyMap<TabID, TabPostOpener>(), database.stored().second)
        assertEquals(mapOf(tab to post), database.tabPosts.posts())
    }

    /** Whoever began to read before it gets none either. */
    @Test fun aReadThatMeetsASignOutShowsNoChat() = withTabs { database ->
        val store = database.store()
        val tab = store.open(page("t"))
        repeat(30) {
            database.note(tab)
            store.flush()
            val next = TabPosts(database.tabs)
            val read = async(Dispatchers.Default) { next.openers() }
            withContext(Dispatchers.Default) { next.forgetOpeners() }
            val _ = read.await()
            assertEquals(emptyMap<TabID, TabPostOpener>(), next.openers())
            assertEquals(emptyMap<TabID, TabPostOpener>(), database.stored().second)
        }
    }

    /** The sign-out takes its turn right between the last look at it and the answer, if there is a between. */
    @Test fun noSignOutFitsBetweenTheLastLookAndTheAnswer() = withTabs { database ->
        val store = database.store()
        val tab = store.open(page("t"))
        val threads = Executors.newSingleThreadExecutor()
        try {
            val reader = threads.submit<Thread> { Thread.currentThread() }.get()
            repeat(200) {
                database.note(tab)
                store.flush()
                val next = TabPosts(database.tabs)
                val read = async(threads.asCoroutineDispatcher()) { next.openers() }
                var forgets: Job? = null
                withContext(Dispatchers.Default) {
                    while (!read.isCompleted && forgets == null) synchronized(next) {
                        if (reader.state == Thread.State.BLOCKED && reader.stackTrace.any { it.methodName == "withNoted" }) forgets = launch(start = CoroutineStart.UNDISPATCHED) { next.forgetOpeners() }
                    }
                }
                if (forgets != null) assertEquals(emptyMap<TabID, TabPostOpener>(), read.await(), "round $it")
                next.forgetOpeners()
                val _ = read.await()
            }
        } finally { threads.shutdown() }
    }

    /** Two hundred and one are too many, and one is noted anew just as that is found out: whichever comes first, the new one stays. */
    @Test fun aNoteWhileTheOpenersBeginAnewStays() = withTabs { database ->
        val store = database.store()
        val tabs = List(201) { store.open(page("t$it"), inBackground = true) }
        for (tab in tabs) database.note(tab, post = null)
        store.flush()
        val new = TabPostOpener("new", "m")
        repeat(20) {
            database.writer.write { db ->
                for (tab in tabs) db.execute("INSERT OR REPLACE INTO androidPostOpener VALUES (?, 'c', 'm')", arguments(tab.iosText))
            }
            val next = TabPosts(database.tabs)
            val read = async(Dispatchers.Default) { next.openers() }
            withContext(Dispatchers.Default) { next.note(tabs[5], isPrivate = false, new) { true } }
            val _ = read.await()
            database.tabs.flush()
            assertEquals(new, database.stored().second[tabs[5]])
        }
    }

    /** Storage does not read the post: whatever it is, the others are there, and it is given as it is. */
    @Test fun aDamagedPostDoesNotTakeTheOthersAlong() = withTabs { database ->
        val store = database.store()
        val tabs = List(3) { store.open(page("t$it")) }
        for (tab in tabs) database.note(tab)
        store.flush()
        database.sql("UPDATE androidPostFrame SET post = '{\"platform' WHERE tabID = '${tabs[1].iosText}'")
        assertEquals(listOf(post.post, "{\"platform", post.post), database.stored().first.values.map { it.post })
    }

    @Test fun afterAFailedReadANewPostIsWrittenAndNothingElseIsLost() = withTabs { database ->
        val store = database.store()
        val (old, new) = List(2) { store.open(page("t$it")) }
        database.note(old)
        store.flush()
        val next = TabPosts(database.tabs)
        database.sql("ALTER TABLE androidPostFrame RENAME TO away")
        assertTrue(runCatching { next.posts() }.isFailure)
        database.sql("ALTER TABLE away RENAME TO androidPostFrame")
        next.note(new, isPrivate = false, post)
        next.note(old, isPrivate = false, post.copy(showsPost = false))
        val expected = mapOf(new to post, old to post.copy(showsPost = false))
        assertEquals(expected, next.posts())
        database.tabs.flush()
        assertEquals(expected, database.stored().first)
    }

    /** What this run noted counts before what is stored, also what it took away. */
    @Test fun whatThisRunNotedWins() = withTabs { database ->
        val store = database.store()
        val (a, b) = List(2) { store.open(page("t$it")) }
        for (tab in listOf(a, b)) database.note(tab)
        store.flush()
        val next = TabPosts(database.tabs)
        next.note(a, isPrivate = false, null as TabPost?)
        next.note(a, isPrivate = false, null as TabPostOpener?) { true }
        assertEquals(listOf(b), next.posts().keys.toList())
        assertEquals(listOf(b), next.openers().keys.toList())
    }

    @Test fun rowsOfTabsNobodyHasGoAfterTheReadAndNotBefore() = withTabs { database ->
        val kept = savedTab(database)
        val lost = UUID.randomUUID()
        database.writer.write { db ->
            for (tab in listOf(kept, lost)) db.execute("INSERT INTO androidPostOpener VALUES (?, 'c', 'm')", arguments(tab.iosText))
        }
        database.makeUnreadable()
        val process = AppProcess(this, database)
        process.claim(1)
        process.app.flush()
        database.tabs.flush()
        assertEquals(setOf(kept.iosText, lost.iosText), database.tabsWithRows(), "all stay while the session is unread")
        database.makeReadable()
        process.app.flush()
        assertEquals(setOf(kept.iosText), database.tabsWithRows())
    }

    /** Noted for a tab whose session is still to be written. */
    @Test fun aRowWrittenBeforeItsTabStays() = withTabs { database ->
        val tab = UUID.randomUUID()
        database.note(tab)
        database.tabs.flush()
        assertEquals(setOf(tab.iosText), database.tabsWithRows())
    }

    /** A window without a task keeps its tabs, so it keeps their rows. */
    @Test fun aWindowWithoutATaskKeepsItsPosts() = withTabs { database ->
        val process = AppProcess(this, database)
        process.claim(1)
        val window = process.claim(2, isNewWindow = true)
        process.app.load()
        val tab = process.store.open(page("post"), window = window)
        database.note(tab)
        process.lose(2, window)
        process.app.flush()
        assertEquals(mapOf(tab to post) to mapOf(tab to opener), database.stored())
    }

    /** The first note of a tab may come before the tab's own row: both are in one batch, whichever came first. */
    @Test fun aNoteBeforeItsTabStays() = withTabs { database ->
        val store = TabStore(database.session(), database.tabs)
        val id = UUID.randomUUID()
        database.note(id)
        store.open(page("post"), id = id)
        store.flush()
        assertEquals(mapOf(id to post) to mapOf(id to opener), database.stored())
    }
}
