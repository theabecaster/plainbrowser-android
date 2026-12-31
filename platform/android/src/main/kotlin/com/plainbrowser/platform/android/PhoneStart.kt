package com.plainbrowser.platform.android

import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A line that is another one after each start of the phone, and another one on each phone: what Android numbers anew with each start, such as its tasks,
 * counts only beside it. It is the kernel's own random text of this start (`random(4)`), so it says nothing about the phone. It goes into Plain's store and
 * nowhere else, a log included.
 *
 * Where it cannot be read, this process has a random one of its own, and no number of an earlier process counts.
 */
class PhoneStart internal constructor(private val source: File) {
    constructor() : this(File("/proc/sys/kernel/random/boot_id"))

    private val line by lazy { runCatching { UUID.fromString(source.readText().trim()) }.getOrElse { UUID.randomUUID() }.toString() }

    /** From any thread; the same answer for as long as the process lives. */
    suspend fun line(): String = withContext(Dispatchers.IO) { line }
}
