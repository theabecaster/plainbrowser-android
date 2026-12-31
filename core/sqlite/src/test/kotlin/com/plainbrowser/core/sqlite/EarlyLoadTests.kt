package com.plainbrowser.core.sqlite

import com.plainbrowser.core.sqlitenative.SQLiteNative
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable

/** `loadSQLiteEarly`, which only a new process can show: here the library is loaded already. */
class EarlyLoadTests {
    /** The library loads on one thread while a connection asks for it on another. Neither may wait for the other for good. */
    @Test
    @Tag("host")
    // The new process starts without the sanitizer, and then its library ends it. Only `sanitizedTest` sets this variable.
    @DisabledIfEnvironmentVariable(named = "ASAN_OPTIONS", matches = ".*")
    fun aConnectionThatComesMeanwhileWaitsAndGoesOn() = repeat(10) { round ->
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path, "-Djava.library.path=${System.getProperty("java.library.path")}",
            "-cp", System.getProperty("java.class.path"), Child::class.java.name, "$round",
        ).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "round $round: the two wait for each other")
            assertEquals(0, process.exitValue(), "round $round")
        } finally {
            process.destroyForcibly()
        }
    }

    object Child {
        @JvmStatic
        fun main(arguments: Array<String>) {
            loadSQLiteEarly()
            // A little later in each round, so that they meet in different places.
            repeat(arguments[0].toInt() * 20_000) { Thread.onSpinWait() }
            check(SQLiteNative.version().isNotEmpty())
        }
    }
}
