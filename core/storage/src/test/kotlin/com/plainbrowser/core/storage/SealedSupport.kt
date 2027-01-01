package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.OwnerCheck
import com.plainbrowser.core.browsercore.PrivateLock
import com.plainbrowser.core.browsercore.WindowID
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.jupiter.api.Assertions.assertTrue

/** One phone: a folder that no backup holds, and a Keystore. Each [Start] is a start of the process. */
internal class Phone(val folder: File, val keys: StandInKeys = StandInKeys()) {
    /** Runs before each look at the disk: what the process has written by then is what a death leaves. */
    @Volatile var beforeDisk: () -> Unit = {}

    /** No sealed file can be deleted. */
    @Volatile var failsToDelete = false

    /** Nobody finds the folder. */
    @Volatile var isFolderGone = false

    inner class Start(largest: Long = Long.MAX_VALUE, on: CoroutineDispatcher = Dispatchers.IO) {
        /** From now on this process does nothing to the disk: it has died there. */
        @Volatile var isDead = false

        private val place = {
            if (isDead || isFolderGone) throw IOException("dead")
            beforeDisk()
            if (failsToDelete && Throwable().stackTrace.any { "delete" in it.methodName }) throw IOException("cannot be deleted")
            folder
        }
        val losses = KeyLosses(folder = place)
        val sealed = SealedFiles("tab-state", keys, losses, largest = largest, on = on) { place().resolve("TabState") }
        val privateSealed = SealedFiles("private-tabs", keys, losses) { place().resolve("PrivateTabs") }
        val privateTabs = PrivateTabsFiles(privateSealed)
        val generation = ClearGeneration(on = on, folder = place)
    }

    fun privateFiles() = folder.resolve("PrivateTabs").list().orEmpty().toSet()

    /** The disk as it is, and the keys as they are, on a phone of its own. */
    fun copy(to: File): Phone {
        // Another thread may be in the middle of a write, so it counts once nothing changed meanwhile.
        fun content() = folder.walk().filter { it.isFile }.associate { it.relativeTo(folder).path to it.readBytes().toList() }
        val content = generateSequence { runCatching { content().takeIf { it == content() } }.getOrNull() ?: emptyMap<String, List<Byte>>().takeIf { !folder.exists() } ?: MOVING }
            .first { it !== MOVING }
        assertTrue(to.mkdirs())
        for ((path, bytes) in content) to.resolve(path).run { val _ = parentFile.mkdirs(); writeBytes(bytes.toByteArray()) }
        return Phone(to, StandInKeys().also { copy -> copy.there += keys.there; copy.refusals += keys.refusals })
    }
}

private val MOVING = mapOf("moving" to emptyList<Byte>())

/** Says yes, and counts. */
internal class StandInOwner(override var canAsk: Boolean = true) : OwnerCheck {
    var answer = OwnerCheck.Answer.Confirmed
    var asks = 0
    override suspend fun ask(): OwnerCheck.Answer {
        asks += 1
        return answer
    }
}

/** A process with the real files of its private tabs, and their lock. */
internal class PrivateProcess(test: CoroutineScope, database: AppDatabase, val phone: Phone, val start: Phone.Start = phone.Start(), val owner: StandInOwner = StandInOwner()) {
    val files = start.privateTabs
    val process = AppProcess(test, database)
    val app get() = process.app
    val store get() = app.store
    var plays = false
    lateinit var window: WindowID

    /** What the lock said as each change of a private tab was told. */
    val seenUnlocked = ArrayList<Int>()
    val lock = PrivateLock(process.scope, owner, { it() }, { store.hasPrivatePages }, { plays }, {})
    private val keeper = PrivateTabsKeeper(process.scope, app, files, lock)

    init {
        watch()
        app.onLoaded = {
            keeper.watch(it)
            watch()
        }
    }

    private fun watch() {
        val _ = store.observe { store, _ -> if (!lock.isLocked) seenUnlocked += store.windows.sumOf { it.privateTabIDs.size } }
    }

    fun privateTabs() = store.windows.filter { it.privateTabIDs.isNotEmpty() }.associate { it.id to it.privateTabIDs }
}
