package com.plainbrowser.engine.systemsync

import com.plainbrowser.core.browsercore.DiskStep
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.browsercore.diskWatch
import com.plainbrowser.core.shared.SharedFavorite
import com.plainbrowser.core.shared.SharedFavoritesFile
import com.plainbrowser.core.signposts.WriteFailures
import com.plainbrowser.core.storage.AppDatabase
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.Favicon
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.addFavorite
import com.plainbrowser.core.storage.saveFavicon
import java.io.File
import java.util.UUID
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Assertions.assertTrue

/** A mutant run waits less, or each mutant that stops something takes that long. */
private val limit = (System.getProperty("plain.waitSeconds")?.toInt() ?: 20).seconds

/** Waits until it is so, without looking again and again. */
internal suspend fun <T> MutableStateFlow<T>.until(condition: (T) -> Boolean): T {
    val found = withTimeoutOrNull(limit) { first(condition) }
    assertTrue(found != null, "it never happened")
    return found!!
}

internal fun page(name: String) = "https://$name.example/"
internal fun picture(text: String) = "picture $text".encodeToByteArray()

/**
 * A stand-in for the loader of plan 02, 7.9: sites with an icon, and sites that keep it waiting until [release]. With [isStubborn] a load that is
 * ended goes on until it is released.
 */
internal class MadeUpSites(private val icons: Map<String, ByteArray>, held: Collection<String> = emptyList(), private val isStubborn: Boolean = false) : SiteIcons {
    data class State(val asked: List<String> = emptyList(), val open: Int = 0, val most: Int = 0, val ended: List<String> = emptyList())

    val state = MutableStateFlow(State())
    val asked get() = state.value.asked
    private val gates = held.associateWith { CompletableDeferred<Unit>() }

    fun release(site: String) { gates.getValue(site).complete(Unit) }

    override suspend fun icon(page: String): ByteArray? {
        val site = HostDisplay.host(page)!!
        state.update { it.copy(asked = it.asked + site, open = it.open + 1, most = maxOf(it.most, it.open + 1)) }
        var isEnded = true
        try {
            gates[site]?.let { gate -> if (isStubborn) withContext(NonCancellable) { gate.await() } else gate.await() }
            isEnded = false
            return icons[site]
        } finally {
            state.update { it.copy(open = it.open - 1, ended = if (isEnded) it.ended + site else it.ended) }
        }
    }
}

/** The databases of a phone, the widget's file, and one process that follows the favorites. */
internal class Stage(icons: SiteIcons? = null) {
    val folder = TestIsolation.folder("test-${UUID.randomUUID()}")!!
    val databases = Databases(RestoreGate.NothingToRestore) { folder.resolve("Plain") }

    /** The one place of the run, emptied for each test. */
    val file = SharedFavoritesFile.of { error("the folder of a person") }
    val widget: File = file.file.parentFile!!
    val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val redraws = MutableStateFlow(0)

    /** Every list that came into the file. */
    val lists = MutableStateFlow<List<List<SharedFavorite>>>(emptyList())
    val failures = MutableStateFlow(emptyList<String>())
    val sync = SystemSync(databases, work, { file }, { redraws.update { it + 1 } }, icons)

    init { widget.deleteTree() }

    fun follow(): Job = work.launch { sync.follow() }

    suspend fun favorite(vararg names: String, database: AppDatabase? = null) {
        for (name in names) (database ?: databases.main()).addFavorite(page(name), name)
    }

    suspend fun icon(name: String, text: String = name, second: Long = 0, database: AppDatabase? = null) =
        (database ?: databases.main()).saveFavicon(Favicon("$name.example", picture(text), Instant.fromEpochSeconds(1_000 + second)))

    /** What the file shows of each favorite: its title and its picture. */
    fun shown(): Map<String, String?> = file.read().orEmpty().associate { it.title to file.icon(it)?.decodeToString() }

    /** Waits for a list in the file. */
    suspend fun until(condition: (List<SharedFavorite>) -> Boolean) = lists.until { it.isNotEmpty() && condition(it.last()) }

    /** The loads that a clear ended have come to their end. */
    suspend fun endedLoads() = work.coroutineContext.job.children.filter { it.isCancelled }.toList().joinAll()
}

/** [test] on a phone of its own, with nothing left behind. */
internal fun stage(icons: SiteIcons? = null, test: suspend Stage.() -> Unit) = runBlocking {
    Isolated.prepared
    val stage = Stage(icons)
    diskWatch = { step, file -> if (step == DiskStep.Move && file == stage.file.file) stage.lists.update { it + listOf(stage.file.read()!!) } }
    WriteFailures.install { line, _ -> stage.failures.update { it + line } }
    try { stage.test() } finally {
        diskWatch = null
        WriteFailures.install { _, _ -> }
        stage.work.cancel()
        stage.folder.deleteTree()
        stage.widget.deleteTree()
    }
}

/** This process is an isolated run, as the app's is in a UI test. */
private object Isolated {
    val prepared: Unit

    init {
        val temporary = createTempDirectory("plain-system-sync-tests").toFile()
        Runtime.getRuntime().addShutdownHook(Thread { temporary.deleteRecursively() })
        TestIsolation.start(listOf(TestIsolation.IN_MEMORY), temporary, restored = false)
        prepared = TestIsolation.prepare()
    }
}
