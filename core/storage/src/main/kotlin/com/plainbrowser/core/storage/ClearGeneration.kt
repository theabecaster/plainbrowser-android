package com.plainbrowser.core.storage

import com.plainbrowser.core.browsercore.replaceText
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * How often website data was cleared: `clear-generation` in the folder that no backup holds (docs/plan/04, D8). A regular tab's file carries the number at
 * which its content was captured. With another one its `sessionStorage`, form text and engine bytes count no more. The number only goes up.
 */
class ClearGeneration(private val clock: () -> Instant = Clock.System::now, private val on: CoroutineDispatcher = Dispatchers.IO, private val folder: () -> File) {
    /** Null until [load] has read it, and when it cannot be read: then nothing captured counts. */
    @Volatile var current: Long? = null
        private set

    /** The number as this object found it, whatever was raised since. Null as with [current]. What was captured without a number is of this one. */
    @Volatile var first: Long? = null
        private set
    private var isFound = false

    /** The highest number this process knows of. It has it also when the file is damaged. */
    private var highest = 0L

    /** Guards the file and all numbers. */
    private val turn = Mutex()

    @IgnorableReturnValue
    suspend fun load(): Long? = inTurn { read().also(::finds).also(::take) }

    /** On the disk when it returns. One that cannot be read becomes the present time, which is above any count. */
    internal suspend fun raise() = inTurn {
        val next = maxOf(highest + 1, read().also(::finds)?.plus(1) ?: clock().toEpochMilliseconds())
        folder().resolve(FILE).replaceText("$next")
        take(next)
    }

    private suspend fun <T> inTurn(work: () -> T): T = withContext(on) { turn.withLock { work() } }

    private fun finds(number: Long?) {
        if (!isFound) first = number
        isFound = true
    }

    private fun take(number: Long?) {
        current = number
        highest = maxOf(highest, number ?: 0)
    }

    private fun read(): Long? = try {
        Files.readAllBytes(folder().resolve(FILE).toPath()).decodeToString().toLongOrNull()?.takeIf { it in 0..Long.MAX_VALUE / 2 }
    } catch (_: NoSuchFileException) {
        0
    } catch (_: IOException) {
        null
    }

    internal companion object {
        const val FILE = "clear-generation"
    }
}
