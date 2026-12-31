package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.messagesOutboxBackoff
import com.plainbrowser.core.browsercore.messagesReconnectBackoff
import com.plainbrowser.core.browsercore.messagesReconnectJitter
import com.plainbrowser.core.browsercore.messagesStreamStableAfter
import kotlin.time.Duration

/**
 * How long the stream waits before it connects again (docs/messages-api.md §6, client rules 2 and 6). One for each run of the stream.
 *
 * A server that names a time is given at least that. And a server that ends every stream at once with `rollover` or
 * `resync` is asked again at once only the first time.
 */
internal class ReconnectPace(private val random: () -> Double) {
    private var failures = 0
    private var isRenewed = false

    /** The queue could not be read, or the stream did not begin. */
    fun failed(atLeast: Duration?): Duration {
        failures++
        return maxOf(wait(failures, random()), atLeast ?: Duration.ZERO)
    }

    /** The stream broke after [up]. */
    fun dropped(up: Duration): Duration {
        if (isLong(up)) failures = 0
        return failed(null)
    }

    /** It sent more than any stream of ours. However long it was up, that counts as one more failure. */
    fun flooded(): Duration = failed(null)

    /** The server ended it, and wants the phone back at once. */
    fun renewed(up: Duration): Duration {
        if (!isLong(up) && isRenewed) return failed(null)
        isRenewed = !isLong(up)
        failures = 0
        return Duration.ZERO
    }

    private fun isLong(up: Duration): Boolean = (up >= FixedChoices.messagesStreamStableAfter).also { if (it) isRenewed = false }

    companion object {
        /** For the nth failure in a row. [random]: from 0 up to 1. */
        fun wait(failures: Int, random: Double): Duration =
            step(FixedChoices.messagesReconnectBackoff, failures) * (1 + FixedChoices.messagesReconnectJitter * (random * 2 - 1))

        /** Between two tries of a request whose outcome is not known. */
        fun again(tries: Int): Duration = step(FixedChoices.messagesOutboxBackoff, tries)

        private fun step(ladder: List<Duration>, n: Int) = ladder[n.coerceIn(1, ladder.size) - 1]
    }
}
