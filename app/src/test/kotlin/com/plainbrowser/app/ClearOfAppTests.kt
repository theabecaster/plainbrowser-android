package com.plainbrowser.app

import com.plainbrowser.core.browsercore.Profile
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.ProfileID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.SealedFiles
import com.plainbrowser.core.storage.SiteChoices
import com.plainbrowser.core.storage.SuggestionNotes
import com.plainbrowser.core.storage.TabStateFiles
import java.util.UUID
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Clear History and Data as the app has it, over the real stores. What each part does is in `BrowsingDataClearerTests`. */
class ClearOfAppTests {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private val databases by lazy { Databases(RestoreGate.NothingToRestore) { folder.root.resolve("Plain") } }
    private val steps = ArrayList<String>()
    private val work = WorkUnseen()
    private var left = emptySet<ProfileID>()

    private val memory = object : ClearedInMemory {
        override suspend fun launchRecords() { steps += "launch, working ${!work.isDone}" }
        override suspend fun copies() { steps += "copies" }
        override suspend fun websites(profiles: Set<ProfileID>, end: Instant?, raise: suspend () -> Boolean): Set<ProfileID> {
            steps += "websites ${profiles.size} ${end != null}"
            return left
        }
    }

    private val keys = TestKeys()
    private fun files(generation: ClearGeneration) =
        TabStateFiles(SealedFiles("tab-state", keys, KeyLosses { folder.root.resolve("notes") }) { folder.root.resolve("TabState") }, generation)

    private fun clear(): ClearOfApp {
        val notes = folder.root.resolve("notes").also { it.mkdirs() }
        val generation = ClearGeneration { notes }
        val files = files(generation)
        return ClearOfApp(
            databases, SiteChoices(databases::main, scope), SuggestionNotes(databases::main, scope), generation, files, memory,
            { steps += "visits" }, { steps += "picture" }, work, Dispatchers.Default,
        ) { notes }
    }

    @After fun end() = scope.cancel()

    @Test fun everyPartIsAskedOnceAndPlainStaysMeanwhile() = runBlocking {
        assertTrue(clear().clear())
        assertEquals(listOf("visits", "launch, working true", "copies", "websites 1 false", "picture"), steps)
        assertTrue(work.isDone)
    }

    /** Out of the file itself, and not only out of sight by its number. */
    @Test fun whatASiteKeptInATabLeavesTheDisk() = runBlocking {
        val tab = UUID.randomUUID()
        suspend fun before() = files(ClearGeneration { folder.root.resolve("before") }.also { it.load() })
        before().run {
            save(tab, isPrivate = false, TabRestorationState("https://a.example/", "A", storage = PageStorage("https://a.example/", "words")), capturedAt = 0)
            flush()
        }
        suspend fun stored() = (before().read(tab) as TabStateFiles.Read.Found).state.run { title to storage?.values }
        assertEquals("A" to "words", stored())
        assertTrue(clear().clear())
        assertEquals("A" to null, stored())
    }

    /** Of a clear that failed, at a later start: somebody has browsed since. */
    @Test fun rowsSinceAFailedClearStay() = runBlocking {
        val notes = folder.root.resolve("notes").also { it.mkdirs() }
        for ((name, areCleared) in listOf("clear-failed" to false, "clear-in-progress" to true)) {
            notes.resolve(name).writeText("1\n5\nmain\nend")
            clear().finishAtStart()
            assertEquals(name, areCleared, "copies" in steps)
            assertFalse(notes.resolve(name).exists())
        }
    }

    @Test fun whatIsLeftIsDoneAtTheNextStart() = runBlocking {
        left = setOf(Profile.defaultID)
        assertFalse(clear().clear())
        assertTrue(work.isDone)
        steps.clear()
        left = emptySet()
        clear().finishAtStart()
        assertEquals(listOf("websites 1 true"), steps)
        steps.clear()
        clear().finishAtStart()
        assertEquals(emptyList<String>(), steps)
    }
}
