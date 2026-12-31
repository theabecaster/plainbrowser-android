package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.EngineState
import com.plainbrowser.core.browsercore.PageEntry
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.ScrollPlace
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.iosText
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.TabStateFiles.Read
import java.util.UUID
import java.util.concurrent.CountDownLatch
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What a regular tab comes back with (docs/plan/04, D8). */
class TabStateFilesTests {
    private val tab: TabID = UUID.fromString("00000000-0000-4000-8000-0000000000aa")
    private val other: TabID = UUID.fromString("00000000-0000-4000-8000-0000000000bb")

    private fun state(name: String, siteData: Boolean = true) = TabRestorationState(
        page(name), name, ScrollPlace(0.0, 120.5, 4000.0),
        listOf(PageEntry(page("first"), null), PageEntry(page(name), name, PageEntry.Kind.Form), PageEntry("blob:x", "x", PageEntry.Kind.Local)), 1,
        PageStorage(page(name), "stored words").takeIf { siteData }, EngineState("1", byteArrayOf(1, 2, 3)).takeIf { siteData },
    )

    private class Process(val phone: Phone, rest: suspend () -> Unit = { CompletableDeferred<Unit>().await() }) {
        val start = phone.Start()
        val generation = start.generation
        val files = TabStateFiles(start.sealed, generation, rest)
        suspend fun save(tab: TabID, state: TabRestorationState, replacesUnread: Boolean = false) {
            files.save(tab, isPrivate = false, state, generation.current, replacesUnread)
            files.flush()
        }
    }

    private fun withPhone(body: suspend (Phone) -> Unit) = withFolder { body(Phone(it)) }
    private suspend fun Phone.process() = Process(this).also { it.generation.load() }
    private fun Phone.file(tab: TabID) = folder.resolve("TabState/${tab.iosText}")

    @Test fun aStateComesBackWhole() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        val next = phone.process()
        assertEquals(Read.Found(state("one")), next.files.read(tab))
        assertEquals(Read.None, next.files.read(other))
        assertEquals(TabRestorationState(null, null), TabRestorationState(null, null).also { next.save(other, it) }.let { (next.files.read(other) as Read.Found).state })
    }

    /** The file could not be read, and then it is known to be lost. From then on nothing is there that a save could hurt. */
    @Test fun afterALossTheTabIsSavedAgain() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.there.clear()
        assertEquals(Read.Unreadable, phone.process().files.read(tab))
        phone.keys.isPhoneUnlocked = false
        val next = phone.process()
        assertEquals(Read.Unreadable, next.files.read(tab))
        phone.keys.isPhoneUnlocked = true
        assertEquals(Read.None, next.files.read(tab))
        next.save(tab, state("two"))
        assertEquals(Read.Found(state("two")), phone.process().files.read(tab))
    }

    /** Whoever waited for the key is gone, and what he does next does not happen. */
    @Test fun aCancelledWaitForTheKeyEndsThere() = withPhone { phone ->
        val files = phone.process().files
        val (asked, answer) = List(2) { CountDownLatch(1) }
        phone.keys.before = { asked.countDown(); answer.await() }
        var wentOn = false
        coroutineScope {
            val job = launch(Dispatchers.IO) {
                files.prepare()
                wentOn = true
            }
            withContext(Dispatchers.IO) { asked.await() }
            job.cancel()
            answer.countDown()
            job.join()
        }
        assertFalse(wentOn)
    }

    @Test fun aPrivateTabHasNoFile() = withPhone { phone ->
        val process = phone.process()
        process.files.save(tab, isPrivate = true, state("one"), process.generation.current)
        process.files.flush()
        assertEquals(Read.None, process.files.read(tab))
        assertFalse(phone.folder.resolve("TabState").exists())
    }

    /** Whoever reads sees what was saved, written or not, and the newest is what stays. */
    @Test fun theNewestSaveWins() = withPhone { phone ->
        val process = phone.process()
        for (n in 1..20) process.files.save(tab, false, state("page$n"), process.generation.current)
        assertEquals(Read.Found(state("page20")), process.files.read(tab))
        process.files.flush()
        assertEquals(Read.Found(state("page20")), phone.process().files.read(tab))
    }

    /** Saved before the clear and written after it, or written before and read after: what the website kept is over, the list is not. */
    @Test fun whatWasCapturedBeforeAClearBringsNoSiteData() = withPhone { phone ->
        val process = phone.process()
        process.save(tab, state("one"))
        val captured = process.generation.current
        process.generation.raise()
        assertEquals(Read.Found(state("one", siteData = false)), process.files.read(tab))
        process.files.save(other, false, state("two"), captured)
        process.files.flush()
        assertEquals(Read.Found(state("two", siteData = false)), phone.process().files.read(other))
        process.save(other, state("three"))
        assertEquals(Read.Found(state("three")), phone.process().files.read(other))
    }

    /** With a number that nobody can read nothing captured counts. */
    @Test fun withoutTheGenerationNoSiteDataCounts() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        assertEquals(Read.Found(state("one", siteData = false)), Process(phone).files.read(tab))
        Process(phone).save(other, state("two"))
        assertEquals(Read.Found(state("two", siteData = false)), phone.process().files.read(other))
    }

    /** The part of the clear: no file holds site data any more, also those that nobody opens. */
    @Test fun aClearRewritesEveryFile() = withPhone { phone ->
        val process = phone.process()
        process.save(tab, state("one"))
        process.save(other, state("two", siteData = false))
        val left = phone.file(tab).copyTo(phone.folder.resolve("TabState/${UUID.randomUUID().iosText}.new"))
        val untouched = phone.file(other).readBytes()
        process.generation.raise()
        process.files.clearSiteData()
        assertFalse(left.exists())
        assertArrayEquals(untouched, phone.file(other).readBytes())
        // Even if the number were lost, nothing would come back.
        assertTrue(phone.folder.resolve(ClearGeneration.FILE).delete())
        assertEquals(Read.Found(state("one", siteData = false)), phone.process().files.read(tab))
    }

    /** One file cannot be read now: the others are done, and the part is still owed. */
    @Test fun aClearThatCannotReadAFileSaysSo() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        val process = phone.process()
        process.save(other, state("two"))
        process.generation.raise()
        val bytes = phone.file(tab).readBytes()
        assertTrue(runCatching { process.files.clearSiteData() }.isFailure)
        assertArrayEquals(bytes, phone.file(tab).readBytes())
        assertEquals(Read.Found(state("two", siteData = false)), process.files.read(other))
        phone.keys.refusals.clear()
        val next = phone.process()
        assertEquals(Read.Found(state("one", siteData = false)), next.files.read(tab))
        next.files.clearSiteData()
    }

    /** Dies before every look at the disk while the clear runs. Wherever that is, the next start gives no site data back, and the clear can be done again. */
    @Test fun aDeathDuringAClearBringsNoSiteDataBack() = withPhone { phone ->
        val process = phone.process()
        process.save(tab, state("one"))
        process.save(other, state("two"))
        process.generation.raise()
        val copies = phone.folder.resolveSibling(phone.folder.name + "-deaths")
        val deaths = ArrayList<Phone>()
        phone.beforeDisk = { deaths += phone.copy(copies.resolve("${deaths.size}")) }
        process.files.clearSiteData()
        phone.beforeDisk = {}
        assertTrue(deaths.size > 4)
        for (death in deaths) {
            val next = death.process()
            assertEquals(listOf(Read.Found(state("one", false)), Read.Found(state("two", false))), listOf(next.files.read(tab), next.files.read(other)))
            next.files.clearSiteData()
        }
        assertTrue(copies.deleteRecursively())
    }

    // A file that does not open

    /** Its tab opens at its address, and nothing is written over it until the person goes to another page there. */
    @Test fun anUnreadFileStaysUntilThePersonGoesOn() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        val bytes = phone.file(tab).readBytes()
        val process = phone.process()
        // Saved before anybody asked for it.
        process.save(tab, state("reload"))
        assertEquals(Read.Unreadable, process.files.read(tab))
        process.save(tab, state("reload"))
        assertArrayEquals(bytes, phone.file(tab).readBytes())
        process.save(tab, state("on"), replacesUnread = true)
        assertEquals(Read.Found(state("on")), phone.process().files.read(tab))
        // Once replaced it is an ordinary one.
        process.save(tab, state("further"))
        assertEquals(Read.Found(state("further")), phone.process().files.read(tab))
    }

    /** The key works again before the page that came by its address says something of itself: that is no successor of what the file has. */
    @Test fun aPageThatCameByItsAddressReplacesNoHistory() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        val process = phone.process()
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        assertEquals(Read.Unreadable, process.files.read(tab))
        phone.keys.refusals.clear()
        process.save(tab, state("reload"))
        assertEquals(Read.Found(state("one")), phone.process().files.read(tab))
        // The person goes to another page, and from then on all of it counts.
        process.save(tab, state("on"), replacesUnread = true)
        process.save(tab, state("further"))
        assertEquals(Read.Found(state("further")), phone.process().files.read(tab))
    }

    /** Read after all, it is the tab's own again. */
    @Test fun aFileThatWasReadAfterAllIsWrittenAgain() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.isDown = true
        val process = phone.process()
        assertEquals(Read.Unreadable, process.files.read(tab))
        phone.keys.isDown = false
        assertEquals(Read.Found(state("one")), process.files.read(tab))
        process.save(tab, state("two"))
        assertEquals(Read.Found(state("two")), phone.process().files.read(tab))
    }

    /** The wish to go on stands, also when a save without it comes after it before anything is written. */
    @Test fun goingOnIsRememberedWithTheNewestSave() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        val process = phone.process()
        process.files.save(tab, false, state("on"), process.generation.current, replacesUnread = true)
        process.files.save(tab, false, state("scrolled"), process.generation.current)
        process.files.flush()
        assertEquals(Read.Found(state("scrolled")), phone.process().files.read(tab))
    }

    /** The person goes on while the file is asked whether it opens. What comes after that is of the new page, and counts. */
    @Test fun goingOnWhileTheFileIsAskedCounts() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.refusals["plain.tab-state.1"] = Reason.NotNow
        val process = phone.process()
        phone.keys.before = {
            phone.keys.before = {}
            process.files.save(tab, false, state("on"), process.generation.current, replacesUnread = true)
        }
        process.save(tab, state("reload"))
        process.save(tab, state("further"))
        assertEquals(Read.Found(state("further")), phone.process().files.read(tab))
    }

    @Test fun lostAndAbsentAreNone() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        phone.keys.there.clear()
        assertEquals(Read.Unreadable, phone.process().files.read(tab))
        assertEquals(Read.None, phone.process().files.read(tab))
        assertFalse(phone.file(tab).exists())
    }

    // Writes

    /** A full disk or a locked phone: the newest state waits and is written later, and others are not held up. */
    @Test fun aFailedWriteWaitsAndIsTriedAgain() = withPhone { phone ->
        val rested = CompletableDeferred<Unit>()
        val process = Process(phone) { rested.await() }
        process.generation.load()
        val blocked = phone.folder.resolve("TabState/${tab.iosText}.new")
        assertTrue(blocked.mkdirs() && blocked.resolve("x").createNewFile())
        val lines = logged {
            process.save(tab, state("one"))
            process.save(other, state("two"))
        }
        assertTrue(lines.isNotEmpty() && lines.none { "example" in it || tab.iosText in it }, "$lines")
        assertEquals(Read.Found(state("two")), phone.process().files.read(other))
        assertEquals(Read.Found(state("one")), process.files.read(tab))
        assertEquals(Read.None, phone.process().files.read(tab))
        assertTrue(blocked.deleteRecursively())
        rested.complete(Unit)
        while (!phone.file(tab).exists()) kotlinx.coroutines.yield()
        process.files.flush()
        assertEquals(Read.Found(state("one")), phone.process().files.read(tab))
    }

    @Test fun orphansGoAndWhatThisProcessSavedStays() = withPhone { phone ->
        phone.process().run { save(tab, state("one")); save(other, state("two")) }
        val process = phone.process()
        val new = UUID.randomUUID()
        process.save(new, state("new"))
        process.files.removeOrphans(setOf(tab))
        assertEquals(setOf(tab.iosText, new.iosText), phone.folder.resolve("TabState").list()!!.toSet())
    }

    /** Whatever the bytes are, reading them gives a state or a loss, never a crash. */
    @Test fun randomDamageNeverCrashes() = withPhone { phone ->
        phone.process().save(tab, state("one"))
        val whole = phone.file(tab).readBytes()
        val random = Random(6)
        repeat(300) {
            phone.file(tab).writeBytes(whole.copyOf(random.nextInt(1, whole.size + 9)).also { bytes -> bytes[random.nextInt(bytes.size)] = random.nextInt().toByte() })
            val answer = phone.process().files.read(tab)
            assertTrue(answer is Read.Found && answer.state == state("one") || answer !is Read.Found)
            if (!phone.file(tab).exists()) assertEquals(Read.None, answer)
        }
    }
}
