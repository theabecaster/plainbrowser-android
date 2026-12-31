package com.plainbrowser.core.signposts

import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicInteger

/** Whose number an error's code is. A fixed list: a text that an error brings along could hold an address. */
enum class ErrorDomain(internal val text: String) { sqlite("SQLite"), inputOutput("IO"), keystore("Keystore"), other("other") }

/** An error that says what it is by a number. `:core:sqlite`'s errors have the domain [ErrorDomain.sqlite] and the extended result code. */
interface CodedError {
    val domain: ErrorDomain
    val code: Int
}

/**
 * The one place where a failed database write is made visible (disk full, an I/O error, a lock held too long, corruption). Every write
 * passes its error up or reports it here, so nothing a person did is lost without a trace.
 *
 * Only the place (from [WriteSites]) and the error's domain and code are written, never its words: they can hold an address or a
 * value.
 */
object WriteFailures {
    /** Android's log. [failed] is false for a write that was cancelled. */
    fun interface Log { fun write(line: String, failed: Boolean) }

    @Volatile private var log = Log { _, _ -> }
    private val counter = AtomicInteger()

    /** How many failures were reported since the start: for tests. */
    val count get() = counter.get()

    fun install(log: Log) { this.log = log }

    /** Reports a failed write at [site]. */
    fun note(site: WriteSite, error: Throwable) {
        // A cancelled task's write goes back on purpose: not a failure.
        if (error is CancellationException) return log.write("write cancelled at ${site.text}", false)
        val what = named(error)
        counter.incrementAndGet()
        log.write("write failed at ${site.text}: $what", true)
        Signposter.eventSaying(Signposts.writeFailed) { "${site.text} $what" }
    }
}

/** The same for a read at launch that failed and goes again. iOS writes it into its log alone, so nothing is counted or marked. */
object ReadFailures {
    @Volatile private var log = WriteFailures.Log { _, _ -> }

    fun install(log: WriteFailures.Log) { this.log = log }

    /** Reports a failed read at [site]. */
    fun note(site: ReadSite, error: Throwable) = log.write("read failed at ${site.text}: ${named(error)}", true)
}

/** Rows of the queue of Messages that wait or were filed, so that a queue that stands still can be found. */
object QueueFailures {
    @Volatile private var log = WriteFailures.Log { _, _ -> }

    fun install(log: WriteFailures.Log) { this.log = log }

    /** The row [place] of the [kind], one of the names that the app knows. [error]: only its class and its number are said, for its words may hold content. Null: the row does not read. */
    fun note(place: ULong, kind: String, error: Throwable?, isFiled: Boolean) {
        val what = if (error == null) "does not read" else "${error.javaClass.simpleName} ${named(error)}"
        log.write("queue row $place ($kind) ${if (isFiled) "filed" else "waits"}: $what", true)
    }
}

/** All that is said of an error: whose number it has, and the number. */
private fun named(error: Throwable): String {
    val coded = error as? CodedError
    val domain = coded?.domain ?: if (error is IOException) ErrorDomain.inputOutput else ErrorDomain.other
    return "${domain.text} ${coded?.code ?: 0}"
}
