package com.plainbrowser.core.browsercore

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/** The first two are the iPhone's `TestIsolationTests`. The others are Android's own: here the arguments come after the process has begun. */
class TestIsolationTests {
    @TempDir lateinit var temporary: File
    private val inMemory = listOf("-PlainInMemoryStore")
    private val testStore = listOf("-PlainTestStore")

    /** Each stands for a process of its own. */
    private fun process() = IsolationState()

    @Test fun modeForArguments() {
        assertEquals(TestIsolation.Mode.Off, TestIsolation.mode(emptyList()))
        assertEquals(TestIsolation.Mode.Off, TestIsolation.mode(listOf("-PlainResetStore")))
        assertEquals(TestIsolation.Mode.InMemory, TestIsolation.mode(inMemory))
        assertEquals(TestIsolation.Mode.TestStore, TestIsolation.mode(testStore + "-PlainResetStore"))
        assertEquals(TestIsolation.Mode.TestStore, TestIsolation.mode(inMemory + testStore), "the test store takes precedence")
    }

    @Test fun eachModeKeepsNamesOfItsOwn() {
        val names = TestIsolation.Mode.entries.map(TestIsolation::storeName)
        assertEquals(3, names.toSet().size)
        assertTrue(names.all { it.startsWith("plain.isolated-tests.") })
    }

    @Test fun anOrdinaryLaunchIsOff() {
        val process = process()
        assertEquals(TestIsolation.Mode.Off, process.run.mode)
        assertNull(process.run.directory)
    }

    @Test fun aRunWithoutIsolationIsRefused() {
        for (arguments in listOf(emptyList(), listOf("-PlainOpen", "https://example.com"))) {
            val message = assertThrows(IllegalStateException::class.java) { process().start(arguments, temporary, restored = false) }.message!!
            assertTrue("-PlainInMemoryStore" in message && "-PlainTestStore" in message) { message }
        }
    }

    @Test fun aResetNeedsATestStore() {
        for (arguments in listOf(listOf("-PlainResetStore"), inMemory + "-PlainResetStore"))
            assertThrows(IllegalStateException::class.java) { process().start(arguments, temporary, restored = false) }
    }

    /** Whoever asked first may have opened the ordinary store already. */
    @Test fun aProcessThatRanOrdinarilyIsNeverIsolatedLater() {
        val process = process()
        process.run
        assertThrows(IllegalStateException::class.java) { process.start(inMemory, temporary, restored = false) }
        assertEquals(TestIsolation.Mode.Off, process.run.mode)
    }

    @Test fun anActivityMadeAgainKeepsItsRunAndAnotherLaunchIsRefused() {
        val process = process()
        process.start(inMemory, temporary, restored = false)
        val run = process.run
        process.start(inMemory, temporary, restored = true)
        assertSame(run, process.run)
        assertThrows(IllegalStateException::class.java) { process.start(testStore, temporary, restored = false) }
        assertSame(run, process.run)
    }

    /** A start that is measured warm comes to a process that runs already. One that asks for an empty store would not get it. */
    @Test fun aSecondLaunchKeepsTheRunUnlessItAsksForAnEmptyStore() {
        val process = process()
        val arguments = testStore + "-PlainResetStore"
        process.start(testStore, temporary, restored = false)
        process.start(testStore, temporary, restored = false)
        val other = process()
        other.start(arguments, temporary, restored = false)
        other.start(arguments, temporary, restored = true)
        assertThrows(IllegalStateException::class.java) { other.start(arguments, temporary, restored = false) }
    }

    @Test fun anInMemoryRunIsNewEachTimeAndRemovesTheOldOnes() {
        fun launch() = process().run {
            start(inMemory, temporary, restored = false)
            run.prepare()
            run.directory!!
        }
        val strangers = listOf("Other", "Plain-preview").map { temporary.resolve(it) }.onEach { it.mkdirs() }.map { it.resolve("file").apply { writeText("x") } }
        val first = launch()
        first.resolve("Plain.sqlite").writeText("x")
        // Even in the folder of these stores only a store goes.
        val note = first.resolveSibling("note").apply { writeText("x") }
        val second = launch()
        assertNotEquals(first, second)
        assertEquals(temporary, second.parentFile.parentFile)
        assertFalse(first.exists())
        assertTrue(second.isDirectory && note.exists() && strangers.all { it.exists() })
    }

    @Test fun theTestStoreStaysUntilItIsReset() {
        fun launch(arguments: List<String>, restored: Boolean = false) = process().run {
            start(arguments, temporary, restored)
            run.prepare()
            run.prepare()
            run.directory!!
        }
        val file = launch(testStore).resolve("Plain.sqlite").apply { writeText("x") }
        assertTrue(launch(testStore).resolve("Plain.sqlite").exists())
        process().start(testStore + "-PlainResetStore", temporary, restored = false)
        assertTrue(file.exists(), "nothing is removed before prepare(), which runs off the main thread")
        launch(testStore + "-PlainResetStore", restored = true)
        assertTrue(file.exists(), "Android gives a window that comes back after its process ended the first intent again")
        launch(testStore + "-PlainResetStore")
        assertFalse(file.exists())
    }

    @Test fun theStoreIsResetOncePerProcess() {
        val process = process()
        process.start(testStore + "-PlainResetStore", temporary, restored = false)
        process.run.prepare()
        val file = process.run.directory!!.resolve("Plain.sqlite").apply { writeText("x") }
        process.run.prepare()
        assertTrue(file.exists())
    }

    /** A link in the run's folder, or in its place, goes itself. What it leads to belongs to somebody else. */
    @Test fun aLinkIsNeverFollowed() {
        val theirs = temporary.resolve("person").apply { mkdirs() }
        val files = listOf(theirs.resolve("Plain.sqlite"), theirs.resolve("${UUID.randomUUID()}/Plain.sqlite")).onEach {
            it.parentFile.mkdirs()
            it.writeText("a person's")
        }
        fun link(at: String, to: File) = temporary.resolve(at).apply { parentFile.mkdirs() }.let { Files.createSymbolicLink(it.toPath(), to.toPath()) }
        fun launch(arguments: List<String>) = process().run {
            start(arguments, temporary, restored = false)
            run.prepare()
            assertTrue(run.directory!!.toPath().toRealPath().startsWith(temporary.toPath().toRealPath()))
            assertFalse(run.directory!!.toPath().toRealPath().startsWith(theirs.toPath().toRealPath()), "the run's folder is a person's")
            run.directory!!
        }
        val kept = { assertTrue(files.all { it.exists() && it.readText() == "a person's" }) }

        link("PlainInMemoryStores", theirs)
        launch(inMemory)
        kept()
        link("PlainInMemoryStores/${UUID.randomUUID()}", theirs)
        link("PlainInMemoryStores/${UUID.randomUUID()}/Plain", theirs)
        launch(inMemory)
        kept()
        link("PlainUITestStore", theirs)
        val store = launch(testStore)
        kept()
        Files.createSymbolicLink(store.resolve("Plain").toPath(), theirs.toPath())
        launch(testStore + "-PlainResetStore")
        assertFalse(Files.exists(store.resolve("Plain").toPath(), LinkOption.NOFOLLOW_LINKS))
        kept()
    }

    @Test fun whatLiesOutsideTheRunsFolderIsRefusedAlsoBehindALink() {
        val run = process().run {
            start(testStore, temporary, restored = false)
            run.prepare()
            run
        }
        val inside = run.directory!!
        val theirs = temporary.resolve("person").apply { mkdirs() }
        fun link(name: String, to: File) = inside.resolve(name).also { Files.createSymbolicLink(it.toPath(), to.toPath()) }
        for (file in listOf(inside, inside.resolve("Plain/plain.sqlite"), inside.resolve("Plain/../x"), link("own", inside).resolve("x"))) run.requireInside(file)
        val outside = listOf(
            theirs, temporary, inside.resolve("../person"), File("${inside.path}-2/x"),
            link("folder", theirs), link("deep", theirs).resolve("not/there"), link("nowhere", theirs.resolve("missing")),
        )
        for (file in outside) assertThrows(IllegalStateException::class.java, { run.requireInside(file) }, "$file")
        // An ordinary process has no such folder.
        process().run.requireInside(theirs)
    }
}
