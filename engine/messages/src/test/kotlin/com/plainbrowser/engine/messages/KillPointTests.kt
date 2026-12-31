package com.plainbrowser.engine.messages

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A process that really dies, at every place in turn where something was written, read, sent or shown: a JVM that ends itself with `halt`, so no `finally` runs.
 * Then Plain starts again, twice, with a network and with the chat in the queue. Android's own processes are the phone tests' (docs/reviews/app-shell-design.md).
 */
class KillPointTests {
    /** What happened to one deed in the end. */
    private data class End(
        val place: Int, val sent: Int, val copies: Int, val drafts: Int, val rows: Int, val reads: Int, val state: String,
        /** The ids whose commit had ended when the process died, written down by that commit. */
        val kept: Set<String>, val sentIds: Set<String>,
    )

    @Test fun aReplyToAKnownChat() = dieEverywhere("known") { end ->
        // Only a death before the first commit loses it, and then nothing was promised.
        assertEquals(if (end.place == 1) 0 else 1, end.sent, "$end")
        assertEquals(0, end.drafts + end.rows, "$end")
        assertTrue(end.copies <= 2, "$end")
    }

    @Test fun aReplyWhoseChatTheReadBrings() = dieEverywhere("unknown") { end ->
        assertEquals(if (end.place == 1) 0 else 1, end.sent + end.drafts, "$end")
        // The try had begun: never a second read, never sent.
        if (end.state == "TRIED") assertEquals(listOf(0, 1), listOf(end.sent, end.drafts), "$end")
        assertEquals(end.drafts > 0, end.rows > 0, "$end")
        assertTrue(end.reads <= 1, "$end")
    }

    @Test fun aReplyWithoutANetwork() = dieEverywhere("offline") { end ->
        assertEquals(0, end.sent + end.reads, "$end")
        assertEquals(if (end.place == 1) 0 else 1, end.drafts, "$end")
        assertEquals(end.drafts > 0, end.rows > 0, "$end")
    }

    @Test fun aReplyToPlainTeam() = dieEverywhere("team") { end ->
        assertEquals(0, end.sent, "$end")
        assertEquals(if (end.place == 1) 0 else 1, end.drafts, "$end")
        assertEquals(end.drafts > 0, end.rows > 0, "$end")
    }

    @Test fun aReplyThatWaitedTooLong() = dieEverywhere("late") { end ->
        assertEquals(0, end.sent + end.reads, "$end")
        assertEquals(if (end.place == 1) 0 else 1, end.drafts, "$end")
    }

    @Test fun anAnswer() = dieEverywhere("answer") { end ->
        assertEquals(if (end.place == 1) 0 else 1, end.sent, "$end")
        assertEquals(0, end.drafts + end.rows, "$end")
        assertTrue(end.copies <= 2, "$end")
    }

    @Test fun cannotAndItsReminder() = dieEverywhere("cannot") { end ->
        assertEquals(if (end.place == 1) 0 else 1, end.sent, "$end")
        assertEquals(if (end.place == 1) "deadline" else "", end.state.substringAfter('+', ""), "the reminder goes with the answer's commit: $end")
    }

    /** The second reply's work takes the place of the first one's while that is sending. The server sees one id twice at most, so the person sees each once. */
    @Test fun aWorkThatIsReplacedWhileItSends() {
        var twice = 0
        dieEverywhere("replaced") { end ->
            assertEquals(end.kept, end.sentIds, "$end")
            assertTrue(end.copies - end.sent <= 1, "$end")
            if (end.copies > end.sent) twice++
        }
        assertEquals(4, twice, "dead after each of the two sends, and once more before it was noted")
    }

    // The direct send and the works at once. The same must hold as for the works alone, wherever the process dies.

    @Test fun aReplyToAKnownChatBothWays() = dieEverywhere("known both ways") { end ->
        assertEquals(if (end.place == 1) 0 else 1, end.sent, "$end")
        assertEquals(0, end.drafts + end.rows, "$end")
        assertTrue(end.copies <= 2, "$end")
    }

    @Test fun aReplyWhoseChatTheReadBringsBothWays() = dieEverywhere("unknown both ways") { end ->
        assertEquals(if (end.place == 1) 0 else 1, end.sent + end.drafts, "$end")
        if (end.state == "TRIED") assertEquals(listOf(0, 1), listOf(end.sent, end.drafts), "$end")
        assertEquals(end.drafts > 0, end.rows > 0, "$end")
        assertTrue(end.reads <= 1 && end.copies <= 2, "$end")
    }

    @Test fun anAnswerBothWays() = dieEverywhere("answer both ways") { end ->
        assertEquals(if (end.place == 1) 0 else 1, end.sent, "$end")
        assertEquals(0, end.drafts + end.rows, "$end")
        assertTrue(end.copies <= 2, "$end")
    }

    private fun dieEverywhere(scene: String, check: (End) -> Unit) {
        var place = 0
        var deaths = 0
        do {
            place++
            val folder = Files.createTempDirectory("kill").toFile()
            try {
                val (code, said) = run(folder, scene, place)
                assertTrue(code == DIED || code == 0, "$scene at $place: $code $said")
                if (code == DIED) deaths++
                val end = end(folder, scene, place)
                assertEquals(end.kept.size, end.sent + end.drafts, "what was kept, and nothing else: $end")
                check(end)
                if (code == 0) break
            } finally {
                folder.deleteRecursively()
            }
        } while (true)
        assertTrue(deaths >= 4, "$scene died at $deaths places")
    }

    private fun run(folder: File, scene: String, place: Int): Pair<Int, String> {
        val said = folder.resolve("said")
        val process = ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").path, "-XX:TieredStopAtLevel=1", "-Djava.library.path=${System.getProperty("java.library.path")}", "-cp",
            System.getProperty("java.class.path"), Killed::class.java.name, folder.path, scene, "$place",
        ).redirectErrorStream(true).redirectOutput(said).start()
        // Into a file: whoever reads its output first waits for ever for a process that hangs.
        val hasEnded = process.waitFor(30, TimeUnit.SECONDS)
        if (!hasEnded) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
        assertTrue(hasEnded, "$scene at $place did not end: ${said.readText()}")
        return process.exitValue() to said.readText()
    }

    private fun end(folder: File, scene: String, place: Int): End = runBlocking {
        val world = World(folder).open()
        world.time = BootTime(world.time.elapsed + 1.seconds, 7)
        val state = world.store.transaction { rows -> rows.replies().firstOrNull()?.state?.name ?: "" } + if (world.store.deadlines().isEmpty()) "" else "+deadline"
        if (scene == "late") world.wait(120.seconds)
        world.onRead = { arrives(scene); true }
        repeat(2) { world.start() }
        world.store.addChat(REF, KnownChat(CHAT, scene == "team"))
        repeat(2) { world.start() }
        val sent = world.seen("sent")
        val left = world.store.transaction { rows -> rows.replies().size + rows.taps().size + rows.outbox().size }
        assertEquals(0, left, "$scene at $place leaves something behind")
        val drafts = world.store.drafts().values.sumOf { it.lines().size }
        world.store.close()
        End(place, sent.distinct().size, sent.size, drafts, world.seen("row").size, world.seen("read").size, state, world.seen("committed").toSet(), sent.map { it.substringBefore(' ') }.toSet())
    }

    /** Runs in a process of its own, and dies at the place it was told. */
    object Killed {
        @JvmStatic
        fun main(arguments: Array<String>) = runBlocking {
            val (path, scene, place) = arguments
            var isArmed = false
            var at = 0
            val world = World(File(path)) { if (isArmed && ++at == place.toInt()) Runtime.getRuntime().halt(DIED) }.open()
            world.store.signIn(ME)
            if (scene.startsWith("known") || scene == "team" || scene == "replaced") world.store.addChat(REF, KnownChat(CHAT, scene == "team"))
            if (scene == "cannot") world.store.addDeadline(KEY)
            world.onRead = { arrives(scene); true }
            isArmed = true
            if (scene == "replaced") { replaced(world); world.store.close(); return@runBlocking }
            world.keeping = "it"
            val keep = suspend { when (scene) {
                "answer", "answer both ways" -> world.owed.keepAnswer(ME, KEY, CountdownAnswer.IN, "t")
                "cannot" -> world.owed.keepAnswer(ME, KEY, CountdownAnswer.CANNOT, "t")
                else -> world.owed.keepReply(ME, REF, "words", "a", hasNetwork = scene != "offline")
            } }
            if (scene.endsWith("both ways")) { coroutineScope { Works(world, this).delivery.deliver(keep) }; world.store.close(); return@runBlocking }
            val kept = keep()
            if (scene == "late") world.wait(120.seconds)
            if (kept is Kept.Waiting) world.work(kept.job)
            world.store.close()
        }
    }

    private companion object {
        suspend fun replaced(world: World) = coroutineScope {
            val sending = CompletableDeferred<Unit>()
            val answer = CompletableDeferred<Unit>()
            world.onSend = { if (it == "a") { sending.complete(Unit); answer.await() } }
            world.keeping = "a"
            world.owed.keepReply(ME, REF, "words", "a", hasNetwork = true)
            val first = launch { world.owed.runOutbox() }
            sending.await()
            world.keeping = "b"
            world.owed.keepReply(ME, REF, "words", "b", hasNetwork = true)
            first.cancel()
            launch { world.work(OwedJob.OUTBOX) }
            answer.complete(Unit)
        }

        const val DIED = 42

        suspend fun World.arrives(scene: String) {
            if (scene.startsWith("answer") || scene == "cannot") store.addCountdown(KEY, KnownCountdown(CHAT, isOver = false, isOwn = false))
            else if (scene != "offline" && scene != "late") store.addChat(REF, KnownChat(CHAT, scene == "team"))
        }
    }
}
