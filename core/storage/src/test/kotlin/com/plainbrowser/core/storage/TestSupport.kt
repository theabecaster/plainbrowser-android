package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.deleteTree
import com.plainbrowser.core.signposts.MainThreadGuard
import com.plainbrowser.core.sqlite.Database
import com.plainbrowser.core.sqlite.arguments
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows

/**
 * This process is an isolated run, as the app's is in a UI test: [Databases] then refuses every folder outside. So these tests cannot reach
 * a person's data even by mistake. One thread at a time plays the main thread ([onMainThread]).
 */
object Isolated {
    private val temporary = createTempDirectory("plain-storage-tests").toFile()
    private val isMain = ThreadLocal.withInitial { false }

    init {
        Runtime.getRuntime().addShutdownHook(Thread { temporary.deleteRecursively() })
        TestIsolation.start(listOf(TestIsolation.IN_MEMORY), temporary, restored = false)
        TestIsolation.prepare()
        MainThreadGuard.install(isMain::get)
    }

    /** Outside of the run's own folder, like the folder of a person. */
    fun outside(): File = temporary.resolve("person")

    fun folder(): File = TestIsolation.folder("test-${UUID.randomUUID()}")!!

    fun <T> onMainThread(body: () -> T): T {
        isMain.set(true)
        try {
            return body()
        } finally {
            isMain.set(false)
        }
    }
}

/** Runs [body] with a folder of its own, and deletes that. */
fun withFolder(body: suspend CoroutineScope.(File) -> Unit) {
    val folder = Isolated.folder()
    try {
        runBlocking(Dispatchers.Default) { supervisorScope { body(folder) } }
    } finally {
        folder.deleteTree()
    }
}

/** An open file with the schema, and its folder. */
internal fun withDatabase(body: suspend CoroutineScope.(AppDatabase) -> Unit) = withFolder { folder ->
    val database = AppDatabase.open(folder.resolve("plain.sqlite"))
    try {
        body(database)
    } finally {
        database.close()
    }
}

/** A signal from a block to the test, or back. Waiting ends after 30 s, so that a lost one fails and does not hang. */
class Signal {
    private val latch = CountDownLatch(1)
    val isFired get() = latch.count == 0L
    fun fire() = latch.countDown()
    fun await() = assertTrue(latch.await(30, TimeUnit.SECONDS), "the signal never came")
}

fun Database.long(sql: String, vararg values: Any?): Long = fetchOne(sql, arguments(*values)) { it.long(0) }!!

fun Database.texts(sql: String): List<String> = fetchAll(sql) { it.text(0).orEmpty() }

suspend inline fun <reified T : Throwable> assertThrowsSuspending(crossinline body: suspend () -> Unit): T {
    val result = runCatching { body() }
    return assertThrows<T> { result.getOrThrow() }
}
