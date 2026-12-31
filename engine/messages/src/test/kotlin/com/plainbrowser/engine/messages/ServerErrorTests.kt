package com.plainbrowser.engine.messages

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** `messages/client-errors.json` and the server's own error files, and what Android makes of a failed try. */
class ServerErrorTests {
    private fun seconds(wait: Duration?) = wait?.toDouble(DurationUnit.SECONDS)

    private fun check(case: Recorded, error: ServerError, what: String) {
        assertEquals(case.textOrNull("code"), if (error is ServerError.Unreadable) "decode" else error.codeOrNull, what)
        assertEquals(case.secondsOrNull("wait"), seconds((error as? ServerError.Refused)?.wait), what)
        assertEquals(case.textOrNull("ends_because"), (error as? ServerError.Refused)?.reason?.wireName, what)
        val sees = case.row("a_person_sees")
        val shown = error.shown
        assertEquals(sees.text("is"), shown.toString().replaceFirstChar(Char::lowercase).substringBefore('('), what)
        if (shown is MessagesError.Server) assertEquals(sees.text("code"), shown.code, what)
        if (shown is MessagesError.RateLimited) assertEquals(sees.seconds("wait"), seconds(shown.wait), what)
        // Android's own: the server has done it by then, so whoever asks again uses the same key.
        if (error is ServerError.Unreadable) assertEquals(listOf(true, true), listOf(error.isUnknown, error.mustWait))
        else assertEquals(listOf(case.on("outcome_unknown"), case.on("must_wait")), listOf(error.isUnknown, error.mustWait), what)
    }

    @Test fun everyRefusalIsReadAsTheIPhoneReadsIt() {
        val file = Recorded.file("vectors/messages/client-errors.json")
        for (case in file.rows("answers")) {
            val body = case.text("body").toByteArray()
            check(case, ServerError.of(case.number("status").toInt(), body, case.textOrNull("retry_after")), "${case.number("status")} ${case.text("body")} ${case.textOrNull("retry_after")}")
        }
        val without = mapOf("no answer" to ServerError.NoAnswer(), "no token here" to ServerError.NoToken(), "an answer nobody can read" to ServerError.Unreadable())
        // A store that refuses is no word of the server's, and Android says so where it happens.
        for (case in file.rows("without")) if (case.text("name") != "not stored here") check(case, without.getValue(case.text("name")), case.text("name"))
    }

    /** A head without a code is none, so its wait does not count either: two recorded facts put together. */
    @Test fun aWaitWithoutACodeIsNone() {
        val error = ServerError.of(503, """{"message":"m","retry_after_s":5}""".toByteArray(), "7")
        assertEquals("http_503" to 7.seconds, error.code to error.wait)
    }

    @Test fun theServersOwnExamples() {
        for ((name, status) in listOf("devices-changed" to 409, "expired" to 410, "id-reused" to 409, "membership-stale" to 409, "rate-limited" to 429)) {
            val text = java.io.File(System.getenv("CONTRACT_FILES") ?: "../../contract", "messages-fixtures/error-$name.json").readText()
            val error = ServerError.of(status, text.toByteArray(), null)
            assertEquals(name.replace('-', '_'), error.code)
            assertEquals(name, error.details()?.string("error")?.replace('_', '-'))
        }
    }

    @Test fun whatAFailedTryAsksFor() {
        fun refused(status: Int, code: String = "http_$status", wait: Duration? = null) = ServerError.Refused(status, code, wait, null, ByteArray(0))
        fun after(error: ServerError, tries: Int = 0) = when (val next = Operations.Next.after(error, tries)) { is Operations.Next.Same -> "${next.wait} ${next.atLeast}"; is Operations.Next.Anew -> "Anew ${next.times}"; else -> next.toString() }
        assertEquals(listOf("500ms", "1s", "2s", "5s", "15s", "30s", "30s"), (0..6).map { after(ServerError.NoAnswer(), it).removeSuffix(" 0s") })
        assertEquals("500ms 0s", after(ServerError.Unreadable()))
        assertEquals("2s 0s", after(refused(502), 2))
        assertEquals("7s 7s", after(refused(503, wait = 7.seconds)))
        assertEquals("5s 1s", after(refused(503, wait = 1.seconds), 3))
        assertEquals("9s 9s", after(refused(429, "rate_limited", 9.seconds)))
        assertEquals("500ms 0s", after(refused(401, "session_invalid")))
        assertEquals("1s 1s", after(refused(409, "idempotency_in_progress"), 5))
        assertEquals("1m 1m", after(refused(400, "clock_ahead")))
        assertEquals("2m 2m", after(refused(400, "clock_ahead", 2.minutes)))
        // Every 409 of docs/messages-api.md, and what is not there.
        for (code in listOf("membership_stale", "devices_changed", "prekey_stale", "revision_conflict")) assertEquals("Anew 4", after(refused(409, code)), code)
        for (code in listOf("version_conflict", "exists", "identity_exists")) assertEquals("Anew 1", after(refused(409, code)), code)
        for (code in listOf("invite_limit", "idempotency_conflict", "report_conflict", "id_reused", "not_uploaded", "join_used", "join_exists", "changed", "moved", "appeal_exists", "appeal_closed", "passkey_exists", "passkey_limit",
            "session_bound", "session_limit", "identity_in_use", "apple_already_linked", "last_method", "handle_invalid", "handle_reserved", "handle_taken", "handle_change_too_soon", "restore_key_taken")) assertEquals("Never", after(refused(409, code)), code)
        for (code in listOf("party", "http_409")) assertEquals("Kept", after(refused(409, code)), code)
        for (status in listOf(400, 402, 403, 404, 410, 413, 418, 422, 426)) assertEquals("Kept", after(refused(status, "party")), "$status")
        assertEquals("Never", after(refused(0, "encode")))
        // Said of something else than the operation, which an earlier try may have done.
        for ((status, code) in listOf(426 to "upgrade_required", 403 to "account_banned", 403 to "device_required", 403 to "reauth_required", 403 to "request_pending", 403 to "http_403", 400 to "http_400")) assertEquals("Kept", after(refused(status, code)), code)
        for (status in listOf(302, 404, 408, 425)) assertEquals("500ms 0s", after(refused(status)), "$status")
    }
}
