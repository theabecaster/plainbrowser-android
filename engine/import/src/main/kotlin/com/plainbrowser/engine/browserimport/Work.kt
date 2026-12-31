package com.plainbrowser.engine.browserimport

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.importMaxKeptBytes
import com.plainbrowser.core.browsercore.importMaxWorkBytes
import java.io.FilterOutputStream
import java.io.OutputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What one import may take, all its files together. */
internal class Limits(
    /** On the disk. */
    val total: Long = FixedChoices.importMaxTotalBytes,
    /** On the disk, for what is unpacked from one file. */
    val entry: Long = FixedChoices.importMaxEntryBytes,
    val kept: Long = FixedChoices.importMaxKeptBytes,
    val work: Long = FixedChoices.importMaxWorkBytes,
    /** Of a processor, for each database. */
    val time: Duration = 60.seconds,
)

/** Counts what an import does, so that no made file keeps it busy for ever, and lets a cancel be heard. */
internal class Work(private val most: Long = FixedChoices.importMaxWorkBytes, private val checkpoint: (Long) -> Unit = {}) {
    var done = 0L
        private set
    private var next = 0L

    /** [bytes] more were read, looked at or written. */
    fun add(bytes: Int) {
        done += bytes
        if (done < next) return
        next = done + STEP
        checkpoint(done)
        if (done > most) throw ImportException(ImportFailure.TooLarge)
    }

    private companion object {
        const val STEP = 64 * 1024
    }
}

/** Takes no more than [limit] bytes. */
internal class LimitedOutput(out: OutputStream, private val limit: Long, private val work: Work) : FilterOutputStream(out) {
    private var written = 0L

    override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)

    override fun write(bytes: ByteArray, from: Int, count: Int) {
        written += count
        if (written > limit) throw ImportException(ImportFailure.TooLarge)
        work.add(count)
        out.write(bytes, from, count)
    }
}
