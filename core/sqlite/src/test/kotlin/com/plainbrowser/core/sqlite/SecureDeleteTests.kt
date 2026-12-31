package com.plainbrowser.core.sqlite

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * Whether deleted rows are overwritten as in the pinned iPhone app. Its code was asked on a simulator: the browser's store answers 2
 * (FAST) and sets nothing itself, the store of Messages sets 1 (ON), each on every connection. The simulator has a build of SQLite of
 * its own, so what a real iPhone answers for the browser's store is still open.
 */
class SecureDeleteTests {
    private val ask = { db: Database -> db.long("PRAGMA secure_delete") }

    /** What the writer and a reader answer. */
    private fun answers(prepare: (Database) -> Unit): List<Long> {
        var answers = emptyList<Long>()
        TestFolder().use { folder ->
            DatabasePool.bootstrapOpen(folder.file("db.sqlite"), { throw it }, prepare).use2 {
                answers = listOf(it.bootstrapWrite(ask), it.bootstrapRead(ask))
            }
        }
        return answers
    }

    private val browser get() = answers { }
    private val messages get() = answers { it.execute("PRAGMA secure_delete = ON") }

    @Test
    fun theLibraryIsFastAndAStoreCanTurnItOn() = assertEquals(listOf(2L, 2L) to listOf(1L, 1L), browser to messages)

    /** The recorded answers of `storage/secure-delete-pragma.json`, which the overlay writes (docs/development.md). Without them the test fails. */
    @Test
    @Tag("host") // The contract is not on the phone.
    fun bothStoresAnswerAsOnIOS() {
        val file = File(System.getProperty("plain.vectors"), "storage/secure-delete-pragma.json")
        val recorded = Regex("""\{[^{}]*"connection"[^{}]*}""").findAll(file.readText()).associate { entry ->
            Regex(""""connection"\s*:\s*"([^"]*)"""").find(entry.value)!!.groupValues[1] to
                Regex(""""secure_delete"\s*:\s*(\d+)""").find(entry.value)!!.groupValues[1].toLong()
        }
        val ours = listOf("the browser's store" to browser, "the store of Messages" to messages).flatMap { (store, answers) ->
            listOf("$store, the connection that writes", "$store, a connection that reads").zip(answers)
        }
        assertEquals(recorded, ours.toMap())
    }
}
