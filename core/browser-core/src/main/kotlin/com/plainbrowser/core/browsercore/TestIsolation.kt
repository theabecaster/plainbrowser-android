package com.plainbrowser.core.browsercore

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * Whether this process is an isolated test run, and where such a run keeps its state. An isolated run never reads or changes the person's
 * tabs, history, settings, cookies, icon, downloads or clipboard. Every piece of state outside the run goes through this type:
 *
 * - the database, tab state, thumbnails, downloads and the restore folder: [folder];
 * - what the system keeps by name (the web engine's data, Keystore entries): [storeName];
 * - shortcuts, widgets, notifications, Block Store, the restore key and the clipboard: not touched, or a stand-in.
 *
 * `gradle/isolation.tsv` lists the files that may reach such state. The iPhone reads the arguments itself, in every build. Here they come
 * with the first window, only builds with the source set `measure` have the code that hands them over (docs/plan/01, 2.11), and a release
 * build is always [Mode.Off].
 */
object TestIsolation {
    /** An empty store for each launch. */
    const val IN_MEMORY = "-PlainInMemoryStore"
    /** A store in a temporary folder that the next launch finds again. Takes precedence over [IN_MEMORY]. */
    const val TEST_STORE = "-PlainTestStore"
    /** With [TEST_STORE]: empty it first. */
    const val RESET = "-PlainResetStore"

    enum class Mode(val key: String) { Off("off"), InMemory("inMemory"), TestStore("testStore") }

    private val state = IsolationState()

    /** The first question settles it: a process that ran as an ordinary one never becomes an isolated one. */
    val mode get() = state.run.mode
    val isActive get() = mode != Mode.Off
    /** The folder for everything an isolated run writes, or null. */
    val directory get() = state.run.directory

    fun folder(name: String): File? = directory?.resolve(name)

    /** The name an isolated run gives to state that the system keeps outside [directory]. Each mode has its own. */
    val storeName get() = storeName(mode)

    /** Empties and makes [directory], once per process. Whoever opens the first store calls it before, and never on the main thread. */
    fun prepare() = state.run.prepare()

    /** Throws when an isolated run would reach [file] and it lies outside [directory], by its path or by a link on the way. Reads the disk. */
    fun requireInside(file: File) = state.run.requireInside(file)

    /**
     * Makes this process an isolated run, or throws: when [arguments] name no isolated store, ask to empty one they do not name, or when the
     * process already runs in another way. [restored] is true for a window that Android brings back: it carries the arguments of its first
     * launch again, and what the test did since must stay.
     */
    fun start(arguments: List<String>, temporary: File, restored: Boolean) = state.start(arguments, temporary, restored)

    /** A moment a UI test waits for ("pageLoaded", "postView"). Does nothing unless a debug build's marker listens. Main thread. */
    fun note(event: String) { noted?.invoke(event) }
    var noted: ((String) -> Unit)? = null

    fun mode(arguments: List<String>) = when {
        TEST_STORE in arguments -> Mode.TestStore
        IN_MEMORY in arguments -> Mode.InMemory
        else -> Mode.Off
    }

    fun storeName(mode: Mode) = "plain.isolated-tests.${mode.key}"
}

/** What one process decided. */
internal class IsolationState {
    private val decided = AtomicReference<IsolatedRun?>()

    val run: IsolatedRun get() = decided.get() ?: ordinary.let { if (decided.compareAndSet(null, it)) it else decided.get()!! }

    fun start(arguments: List<String>, temporary: File, restored: Boolean) {
        val mode = TestIsolation.mode(arguments)
        val reset = TestIsolation.RESET in arguments
        check(!reset || mode == TestIsolation.Mode.TestStore) { "${TestIsolation.RESET} empties the store of ${TestIsolation.TEST_STORE}, which is not asked for" }
        check(mode != TestIsolation.Mode.Off) { "a launch with arguments needs ${TestIsolation.IN_MEMORY} or ${TestIsolation.TEST_STORE}: $arguments" }
        val directory = temporary.resolve(if (mode == TestIsolation.Mode.TestStore) "PlainUITestStore" else "$IN_MEMORY_FOLDER/${UUID.randomUUID()}")
        if (decided.compareAndSet(null, IsolatedRun(mode, directory, arguments, reset && !restored))) return
        check(decided.get()!!.arguments == arguments) { "this process already runs with ${decided.get()!!.arguments ?: "its ordinary store"}, not with $arguments" }
        check(restored || !reset) { "${TestIsolation.RESET} came to a process that may have its store open: end the app first" }
    }

    private companion object {
        val ordinary = IsolatedRun(TestIsolation.Mode.Off, null, null, reset = false)
    }
}

/** Holds the stores of [TestIsolation.IN_MEMORY] and nothing else, each under a random UUID. */
private const val IN_MEMORY_FOLDER = "PlainInMemoryStores"

internal class IsolatedRun(val mode: TestIsolation.Mode, val directory: File?, val arguments: List<String>?, private val reset: Boolean) {
    private var prepared = false

    @Synchronized fun prepare() {
        if (directory == null || prepared) return
        // The run's place is its own. A link there leads to somebody else's: it goes, and what it leads to stays.
        for (place in listOfNotNull(directory.parentFile.takeIf { mode == TestIsolation.Mode.InMemory }, directory)) {
            if (Files.isSymbolicLink(place.toPath())) Files.delete(place.toPath())
        }
        // Android empties an app's temporary folder only when the phone is short of space.
        val old = if (mode == TestIsolation.Mode.InMemory) directory.parentFile.listFiles { it.name.length == directory.name.length && runCatching { UUID.fromString(it.name) }.isSuccess }.orEmpty().toList()
        else listOf(directory).filter { reset && it.exists() }
        for (folder in old) check(folder.deleteTree()) { "could not empty $folder" }
        check(directory.isDirectory || directory.mkdirs()) { "could not make $directory" }
        prepared = true
    }

    fun requireInside(file: File) {
        val root = directory ?: return
        check(realPath(file.toPath()).startsWith(realPath(root.toPath()))) { "an isolated run would reach a person's files" }
    }

    /** Where [path] leads, also when its end is not there yet. A link that leads nowhere has no answer. */
    private fun realPath(path: Path): Path = when {
        Files.exists(path, LinkOption.NOFOLLOW_LINKS) -> checkNotNull(runCatching { path.toRealPath() }.getOrNull()) { "a link leads nowhere" }
        else -> realPath(path.toAbsolutePath().normalize().parent).resolve(path.fileName)
    }
}
