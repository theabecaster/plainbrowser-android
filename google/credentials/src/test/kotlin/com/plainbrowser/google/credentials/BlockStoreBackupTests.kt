package com.plainbrowser.google.credentials

import com.google.android.gms.auth.blockstore.BlockstoreClient
import com.google.android.gms.auth.blockstore.StoreBytesData
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.plainbrowser.engine.messages.BackupUnavailable
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What Plain asks of Google's client, on a client that answers what a test says. What Google does with it, `BlockStoreOnAnEmulatorTests` shows. */
class BlockStoreBackupTests {
    private val threads: MutableList<Thread> = Collections.synchronizedList(ArrayList())
    private var canBeUsed = true
    private var answer: (String, Any?) -> Task<*> = { _, _ -> Tasks.forException<Any>(IllegalStateException("not asked in this test")) }

    private val client = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(BlockstoreClient::class.java)) { _, method, given ->
        threads += Thread.currentThread()
        answer(method.name, given?.firstOrNull())
    } as BlockstoreClient
    private val store = BlockStoreBackup(client) { threads += Thread.currentThread(); canBeUsed }

    /** The question whether Play services are there and every call are Binder's, and the main thread waits for none of them. */
    @Test fun nothingRunsOnTheThreadThatAsks() {
        answer = { name, given ->
            when (name) {
                "storeBytes" -> Tasks.forResult((given as StoreBytesData).bytes.size)
                "deleteBytes", "isEndToEndEncryptionAvailable" -> Tasks.forResult(true)
                else -> Tasks.forException<Any>(IllegalStateException("no entries"))
            }
        }
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { main ->
            runBlocking {
                withContext(main) {
                    val asking = Thread.currentThread()
                    val calls = listOf<Pair<String, suspend () -> Any?>>(
                        "entries" to { runCatching { store.entries() } }, "encryption" to { store.isCloudEncrypted() },
                        "store" to { store.store("one", ByteArray(83), toCloud = false) }, "delete" to { store.delete("one") },
                    )
                    for ((name, call) in calls) {
                        threads.clear()
                        val _ = call()
                        assertEquals(2, threads.size, name)
                        assertFalse(asking in threads, name)
                    }
                }
            }
        }
    }

    /** Google may read the array until its task has ended, also when nobody waits for that any more. */
    @Test fun whatGoogleWasGivenIsItsOwnUntilItHasEnded() = runBlocking {
        val given = CompletableDeferred<ByteArray>()
        val task = TaskCompletionSource<Int>()
        answer = { _, data -> given.complete((data as StoreBytesData).bytes); task.task }
        val content = ByteArray(83) { 7 }
        val call = async(Dispatchers.Default) { store.store("one", content, toCloud = false) }
        val theirs = given.await()
        call.cancelAndJoin()
        content.fill(0)
        assertArrayEquals(ByteArray(83) { 7 }, theirs)
        task.setResult(83)
        assertArrayEquals(ByteArray(83), theirs)
    }

    @Test fun whatGoogleDoesNotTakeIsCleared() = runBlocking {
        var given: ByteArray? = null
        answer = { _, data -> given = (data as StoreBytesData).bytes; throw IllegalArgumentException("too large") }
        assertTrue(runCatching { store.store("one", ByteArray(83) { 7 }, toCloud = false) }.isFailure)
        assertArrayEquals(ByteArray(83), given)
    }

    @Test fun onlyAWholeStoreCounts() = runBlocking {
        for (task in listOf<Task<*>>(Tasks.forResult(82), Tasks.forException<Int>(IllegalStateException("what Google says")))) {
            answer = { _, _ -> task }
            val error = runCatching { store.store("one", ByteArray(83), toCloud = false) }.exceptionOrNull()
            assertTrue(error != null && generateSequence(error) { it.cause }.all { it is BackupUnavailable }, "what Google says stays there")
        }
        canBeUsed = false
        threads.clear()
        assertTrue(runCatching { store.delete("one") }.exceptionOrNull() is BackupUnavailable)
        assertEquals(1, threads.size, "Google is not asked")
    }
}
