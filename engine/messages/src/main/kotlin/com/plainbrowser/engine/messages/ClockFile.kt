package com.plainbrowser.engine.messages

import com.plainbrowser.core.browsercore.replaceText
import com.plainbrowser.core.messagescore.ServerClock
import java.io.File
import java.io.IOException

/**
 * The last sample of the server's clock, so that a countdown rings at the right moment also after the process has ended (docs/plan/05, MS-618). It
 * must never reach another phone: two phones can have the same number of starts, and a sample of the other would pass for this one's. So it lies in a
 * folder that no backup and no move takes along. It says nothing of an account and stays when one signs out.
 */
class ClockFile(private val file: File) {
    /** The clock of this [boot] of the phone. What cannot be read is no sample, and the next answer of the server brings one. */
    fun read(boot: ULong): ServerClock = ServerClock(boot, try {
        val numbers = file.readText().split(' ').map(String::toULong)
        if (numbers.size == 3) ServerClock.Sample(numbers[0], numbers[1], numbers[2]) else null
    } catch (_: IOException) {
        null
    } catch (_: NumberFormatException) {
        null
    })

    fun write(sample: ServerClock.Sample) = file.replaceText("${sample.serverMs} ${sample.continuousNs} ${sample.boot}")
}
