package com.plainbrowser.core.messagescore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * The files whose rules this module does not have yet: read whole, every member in the words that the iPhone's exporter has, every name known,
 * every count as it was. **This checks the files and no rule.** The rule's own test is a row of `uitests/plans/suites.tsv` (suite Contract)
 * that waits for its step; the lint fails when the step is done and the row still waits.
 */
class CaseFilesTests {
    // Join: the stream and the routes (M4.1)

    /** The codes of this file are read by [DeviceJoinVectorTests]. */
    @Test fun `the events of a join read whole`() {
        vectors("join/join-commit.json") { file ->
            file.unused("codes")
            file.every("events", 4) { row ->
                expect(row.text("text").startsWith("event: join"))
                row.row("reads").run {
                    when (val event = text("event")) {
                        "join" -> { assertEquals(16, hex("join_id").size); int("kind"); int("expires_in_s") }
                        "join_ended" -> { assertEquals(16, hex("join_id").size); text("reason") }
                        "malformed" -> known(text("name"), "join", "join_ended")
                        else -> error("no such event: $event")
                    }
                    done()
                }
            }
        }
    }

    @Test fun `join-routes reads whole`() = vectors("join/join-routes.json") { file ->
        file.every("scripts", 13) { script ->
            script.text("case")
            script.each("steps") { step ->
                known(step.text("who"), "new phone", "old phone", "another account's phone", "another sign-in", "nobody", "the fifth phone")
                val method = step.text("method")
                known(method, "GET", "PUT", "POST", "DELETE")
                expect(step.text("path").startsWith("/v1/"))
                step.rowOrNull("body")?.run {
                    for (name in names().toList()) if (name == "kind") int(name) else { known(name, "commit", "join_id", "blob", "enc"); text(name) }
                    done()
                }
                val status = step.int("status")
                val answer = step.rowOrNull("answer")
                expect(answer?.has("error") == (status >= 400) || answer == null && status < 400, "$step")
                answer?.run {
                    for (name in names().toList()) when (name) {
                        "joins" -> for (join in rows(name)) { join.int("expires_in_s"); assertEquals(16, need(Base64URL.decode(join.text("join_id"))).size); join.int("kind"); join.done() }
                        "expires_in_s", "retry_after_s", "kind" -> int(name)
                        "at_cap" -> on(name)
                        else -> { known(name, "can_join", "commit", "error", "message", "blob", "enc", "join_id"); text(name) }
                    }
                    done()
                }
                if (step.has("wait_s")) step.int("wait_s")
                if (step.has("times")) step.int("times")
                if (step.has("old_phone_hears")) step.each("old_phone_hears") { event ->
                    val name = event.text("name")
                    event.row("data").run {
                        text("join_id")
                        if (name == "join") { int("kind"); int("expires_in_s") } else { assertEquals("join_ended", name); known(text("reason"), "sent", "cancelled", "failed", "replaced") }
                        done()
                    }
                }
            }
        }
    }

    private companion object {
        fun known(word: String, vararg all: String) = expect(word in all, "$word is none of ${all.toList()}")

        /** [Row.each] for a list whose length is known: a case that is lost shows. */
        fun Row.every(name: String, count: Int, use: (Row) -> Unit) {
            assertEquals(count, rows(name).size, name)
            each(name, use)
        }

        /** The names in a table of names and ids. */
        fun Row.names(name: String): Set<String> = row(name).run { names().toSet().onEach { expect(text(it).isNotEmpty()) } }
    }
}
