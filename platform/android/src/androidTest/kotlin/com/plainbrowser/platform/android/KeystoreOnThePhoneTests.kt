package com.plainbrowser.platform.android

import android.content.Context
import android.os.SystemClock
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.PageStorage
import com.plainbrowser.core.browsercore.TabRestorationState
import com.plainbrowser.core.browsercore.TabStore
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.browsercore.WindowTable
import com.plainbrowser.core.storage.AppTabs
import com.plainbrowser.core.storage.ClearGeneration
import com.plainbrowser.core.storage.Databases
import com.plainbrowser.core.storage.KeyLosses
import com.plainbrowser.core.storage.KeyRefusal
import com.plainbrowser.core.storage.KeyRefusal.Reason
import com.plainbrowser.core.storage.PrivateTabsFiles
import com.plainbrowser.core.storage.RestoreGate
import com.plainbrowser.core.storage.SealedFiles
import com.plainbrowser.core.storage.TabStateFiles
import com.plainbrowser.core.storage.TabStateFiles.Read
import com.plainbrowser.core.sqlite.DatabasePool
import java.io.File
import java.security.InvalidKeyException
import java.security.ProviderException
import java.security.UnrecoverableKeyException
import java.util.UUID
import javax.crypto.AEADBadTagException
import kotlin.system.measureNanoTime
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The phone's own Keystore under sealed files. Its keys are those of the test app, and go with it. The phone is unlocked and stays so. */
@RunWith(AndroidJUnit4::class)
class KeystoreOnThePhoneTests {
    private val context: Context = InstrumentationRegistry.getInstrumentation().context
    private val keys = KeystoreKeys(context)
    private val folder: File = context.noBackupFilesDir.resolve("keystore-tests")
    private val key = "plain.keystore-tests.1"
    private val bound = "bound".encodeToByteArray()

    @Before @After fun clean() {
        for (name in keys.names()) if (name.startsWith("plain.")) keys.delete(name)
        folder.deleteRecursively()
    }

    private fun refusal(work: () -> Unit) = (runCatching(work).exceptionOrNull() as? KeyRefusal)?.reason

    @Test fun aKeyOpensWhatItSealedAndNothingElse() {
        assertTrue(keys.isPhoneUnlocked)
        keys.make(key)
        assertEquals(setOf(key), keys.names().filter { it.startsWith("plain.") }.toSet())
        val plain = ByteArray(32) { it.toByte() }
        val sealed = keys.seal(key, plain, bound)
        assertArrayEquals(plain, keys.open(key, sealed, bound))
        assertFalse("each seal has a nonce of its own", sealed.contentEquals(keys.seal(key, plain, bound)))
        assertEquals(Reason.WrongSeal, refusal { val _ = keys.open(key, sealed, "other".encodeToByteArray()) })
        assertEquals(Reason.WrongSeal, refusal { val _ = keys.open(key, sealed.also { it[20] = (it[20] + 1).toByte() }, bound) })
    }

    /** The one there is stays: the files under it still open. */
    @Test fun aNameIsNeverTakenTwice() {
        keys.make(key)
        val sealed = keys.seal(key, bound, bound)
        assertEquals(Reason.NotNow, refusal { keys.make(key) })
        assertArrayEquals(bound, keys.open(key, sealed, bound))
    }

    @Test fun aKeyThatIsNotThereIsGone() {
        assertEquals(Reason.Gone, refusal { val _ = keys.seal(key, bound, bound) })
        assertEquals(Reason.Gone, refusal { val _ = keys.open(key, ByteArray(40), bound) })
        keys.delete(key)
        keys.make(key)
        keys.delete(key)
        assertEquals(Reason.Gone, refusal { val _ = keys.open(key, ByteArray(40), bound) })
    }

    /** Only what says why counts against a key. */
    @Test fun anErrorWithoutAReasonIsNoLoss() {
        val said = mapOf(
            UnrecoverableKeyException() to Reason.NotNow, ProviderException() to Reason.NotNow, InvalidKeyException() to Reason.NotNow, IllegalStateException() to Reason.NotNow,
            UserNotAuthenticatedException() to Reason.NotNow, UnrecoverableKeyException().apply { initCause(KeyPermanentlyInvalidatedException()) } to Reason.Broken,
            KeyPermanentlyInvalidatedException() to Reason.Broken, AEADBadTagException() to Reason.WrongSeal,
        )
        for ((error, reason) in said) assertEquals("$error", reason, KeystoreKeys.refusal(error).reason)
    }

    private fun files() = SealedFiles("keystore-tests", keys, KeyLosses { folder }) { folder.resolve("files") }
    private val state = TabRestorationState("https://secret.example/", "a secret word", storage = PageStorage("https://secret.example/", "a secret word"))

    /** From one process to the next, with a lost key at the end: nothing opens it, and it stays until the tab is saved again. */
    @Test fun aSealedFileLivesAsLongAsItsKey() = runBlocking {
        val tab = UUID.randomUUID()
        val generation = ClearGeneration { folder }.also { it.load() }
        TabStateFiles(files(), generation).run { save(tab, isPrivate = false, state, generation.current); flush() }
        assertEquals(Read.Found(state), TabStateFiles(files(), generation).read(tab))
        assertTrue(folder.walk().filter { it.isFile }.none { "secret" in it.readBytes().toString(Charsets.ISO_8859_1) })
        keys.delete(key)
        assertEquals(Read.Unreadable, TabStateFiles(files(), generation).read(tab))
        assertEquals(Read.Unreadable, TabStateFiles(files(), generation).read(tab))
        TabStateFiles(files(), generation).run { save(tab, isPrivate = false, state, generation.current); flush() }
        assertEquals(Read.Found(state), TabStateFiles(files(), generation).read(tab))
        assertEquals(emptySet<String>(), keys.names().filter { "check" in it }.toSet())
    }

    /** How long the last start took to read the session and the private tabs, in microseconds. */
    private var loading = 0L

    /** One start of the app after another, with the private tabs in their files. */
    private fun <T> start(window: UUID?, work: suspend (AppTabs, UUID) -> T): T = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val app = AppTabs(
            scope, { databases.main() }, { "this start" }, { listOf(WindowTable.Task(1, window)) }, { SystemClock.elapsedRealtime().milliseconds }, UUID::randomUUID,
        ) { session, writer -> TabStore(session, writer) }
        val losses = KeyLosses { folder }
        app.privateTabs = PrivateTabsFiles(SealedFiles("private-tabs", keys, losses) { folder.resolve("PrivateTabs") })
        val own = app.claim(window, isNewWindow = false, task = 1)
        loading = measureNanoTime { app.load() } / 1_000
        work(app, own).also {
            app.flush()
            scope.cancel()
        }
    }

    private val databases by lazy {
        TestIsolation.start(listOf(TestIsolation.IN_MEMORY), context.cacheDir, restored = false)
        Databases(RestoreGate.NothingToRestore) { storeFolder(context) }
    }

    /** What one more save costs, from the change to the last sync, and then a start with these tabs. */
    private fun saves(tabs: Int): Pair<Long, Long> {
        folder.deleteRecursively()
        val (window, save) = start(null) { app, window -> window to saves(app, window, tabs) }
        return save to List(9) { start(window) { _, _ -> }.let { loading } }.sorted()[4]
    }

    private suspend fun saves(app: AppTabs, window: UUID, tabs: Int): Long {
        repeat(tabs) { val _ = app.store.open("https://secret.example/$it", window = window, isPrivate = true) }
        app.savePrivateTabs()
        app.flush()
        return List(21) {
            val began = System.nanoTime()
            app.savePrivateTabs()
            app.flush()
            System.nanoTime() - began
        }.sorted()[10] / 1_000
    }

    @Test fun privateTabsComeBackAtTheNextStart() {
        val (window, tab) = start(null) { app, window -> window to app.store.open("https://secret.example/", window = window, isPrivate = true).also { app.savePrivateTabs() } }
        assertTrue(folder.walk().filter { it.isFile }.none { "secret" in it.readBytes().toString(Charsets.ISO_8859_1) })
        start(window) { app, _ ->
            assertEquals(listOf(tab), app.store.window(window)?.privateTabIDs)
            app.closeAllPrivateTabs(window)
        }
        assertEquals(0, folder.resolve("PrivateTabs").list().orEmpty().size)
        start(window) { app, _ -> assertEquals(emptyList<UUID>(), app.store.window(window)?.privateTabIDs) }
    }

    /** The two ways to a commit that a loss of power leaves: `writeDurably`, and a write with `makeDurable`. In turns, on one file. */
    private fun commits(): Pair<Long, Long> = runBlocking {
        val file = folder.resolve("cost.sqlite").also { it.parentFile?.mkdirs() }
        val database = DatabasePool.open(file.path) { }
        database.write { it.execute("CREATE TABLE cost (id INTEGER PRIMARY KEY, file INTEGER)") }
        val times = List(21) { file ->
            val synced = measureNanoTime { database.writeDurably { it.execute("INSERT INTO cost (file) VALUES ($file)") } }
            synced to measureNanoTime {
                database.write { it.execute("INSERT INTO cost (file) VALUES ($file)") }
                database.makeDurable()
            }
        }
        database.close()
        times.map { it.first }.sorted()[10] / 1_000 to times.map { it.second }.sorted()[10] / 1_000
    }

    /** What each step costs here, off the main thread. For the record; nothing depends on it. */
    @Test fun whatItCosts() {
        fun median(times: Int, work: (Int) -> Unit) = List(times) { measureNanoTime { work(it) } }.sorted()[times / 2] / 1_000
        val make = median(9) { keys.make("plain.cost.$it") }
        val sealed = keys.seal("plain.cost.0", ByteArray(32), bound)
        val seal = median(21) { val _ = keys.seal("plain.cost.0", ByteArray(32), bound) }
        val open = median(21) { val _ = keys.open("plain.cost.0", sealed, bound) }
        val names = median(21) { val _ = keys.names() }
        val check = median(9) {
            val name = "plain.cost.check"
            keys.delete(name)
            keys.make(name)
            val _ = keys.open(name, keys.seal(name, bound, bound), bound)
            keys.delete(name)
        }
        val (few, many) = saves(3) to saves(100)
        Log.i("PlainCost", "a save of 3 private tabs ${few.first} us, of 100 ${many.first} us; a start with 3 ${few.second} us, with 100 ${many.second} us")
        val (synced, checkpoint) = commits()
        Log.i("PlainCost", "a synced commit $synced us, one with a checkpoint $checkpoint us")
        Log.i("PlainCost", "make $make us, seal $seal us, open $open us, names $names us, throwaway key $check us")
    }
}
