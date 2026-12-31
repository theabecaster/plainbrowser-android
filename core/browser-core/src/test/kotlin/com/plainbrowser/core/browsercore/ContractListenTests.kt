package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.ListenRules.Command
import com.plainbrowser.core.browsercore.ListenRules.Event
import com.plainbrowser.core.browsercore.ListenRules.PauseReason
import com.plainbrowser.core.browsercore.ListenRules.Phase
import java.lang.Double.longBitsToDouble
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** listen-text.json: what the pinned iPhone app reads of a page, how it moves in it, in which voice, and what each event does. Read strictly. */
class ContractListenTests {
    private fun double(value: Any?): Double {
        val given = Given(value)
        given.text("about")
        return Given.finished(given, longBitsToDouble(given.text("bits").toULong(16).toLong()))
    }

    private fun doubles(value: Any?) = (value as List<*>).map(::double)
    private fun assertSame(theirs: Any?, ours: Double, about: String) = assertEquals(double(theirs).toRawBits(), ours.toRawBits(), about)
    private fun expectAll(count: Int, items: List<*>) = assertEquals(count, items.size, "the file has other cases than the test knows")

    @Test fun everyCase() {
        val given = Given(contractFile("browser", "listen-text.json"))
        given.text("_note")
        assertEquals(doubles(given.any("speeds")), FixedChoices.listenSpeeds)
        assertEquals(doubles(given.any("rates")), FixedChoices.listenSpeeds.map { need(FixedChoices.listenRates[it]).toDouble() })
        assertSame(given.any("characters_per_second"), FixedChoices.listenCharactersPerSecond, "pace")
        expectAll(4, given.each("first_speed") { case ->
            val remembered = double(case.any("remembered"))
            assertSame(case.any("speed"), ListenRules(remembered).speed, "$remembered")
        })
        expectAll(28, given.each("scripts", ::script))
        expectAll(6, given.each("seconds") { case ->
            val speed = double(case.any("speed"))
            val characters = case.number("characters")
            assertSame(case.any("seconds"), ListenScript.seconds(characters, speed), "$characters at $speed")
        })
        val voices = given.each("voices") { ListenVoicePick.Voice(it.text("id"), it.text("language"), it.number("quality"), it.on("novelty")) }
        expectAll(13, voices)
        expectAll(420, given.each("picks") { case ->
            val language = case.maybeText("language")
            val preferred = case.texts("preferred")
            val system = case.maybeText("system_default")
            assertEquals(case.maybeText("voice"), ListenVoicePick.voice(language, voices, preferred, system), "$language, $preferred, $system")
        })
        expectAll(60, given.each("languages") { case ->
            val recognized = case.maybeText("recognized")
            val page = case.maybeText("page")
            assertEquals(case.maybeText("language"), ListenVoicePick.language(recognized, page), "$recognized, $page")
        })
        expectAll(8, given.each("regions") { case ->
            val code = case.text("code")
            assertEquals(case.maybeText("region"), ListenVoicePick.region(code), code)
            assertEquals(case.text("key"), PageLanguage.key(code), code)
        })
        states(given)
        Given.finished(given, Unit)
    }

    private fun script(case: Given) {
        val text = case.text("text")
        val script = ListenScript.of(case.maybeText("title"), text, maxSentenceLength = case.number("limit"))
        val theirs = case.each("sentences") { listOf(it.text("text"), it.number("paragraph"), it.number("offset")) }
        assertEquals(theirs, script.sentences.map { listOf(it.text, it.paragraph, it.offset) }, text)
        assertEquals(case.number("characters"), script.characterCount, text)
        assertEquals((case.any("paragraph_starts") as List<*>).map { need((it as JsonNumber).whole).toInt() }, script.paragraphStarts, text)
        expectAll(theirs.size + 1, case.each("at") { at ->
            val index = at.number("index")
            assertEquals(at.maybeNumber("next"), script.nextParagraph(index), "$text, $index")
            assertEquals(at.number("previous"), script.previousParagraph(index), "$text, $index")
            assertSame(at.any("progress"), script.progress(index), "$text, $index")
            val times = script.estimatedTimes(index)
            assertSame(at.any("elapsed"), times.elapsed, "$text, $index")
            assertSame(at.any("duration"), times.duration, "$text, $index")
        })
    }

    // The states

    private val script = ListenScript.of(null, "Alpha one. Beta two.\n\nGamma three.\n\nDelta four. Echo five. Foxtrot six.")

    private val events = mapOf(
        "request" to Event.Request, "prepared at 0" to Event.Prepared(script, 0), "prepared at 4" to Event.Prepared(script, 4),
        "prepared at 6" to Event.Prepared(script, 6), "prepared empty" to Event.Prepared(ListenScript.of(null, ""), 0), "prepareFailed" to Event.PrepareFailed,
        "began 1" to Event.Began(1), "began 5" to Event.Began(5), "began 6" to Event.Began(6), "reachedEnd" to Event.ReachedEnd, "play" to Event.Play,
        "pause" to Event.Pause, "toggle" to Event.Toggle, "skipForward" to Event.SkipForward, "skipBack" to Event.SkipBack, "setSpeed 1" to Event.SetSpeed(1.0),
        "setSpeed 2" to Event.SetSpeed(2.0), "setSpeed 3" to Event.SetSpeed(3.0), "interruptionBegan" to Event.InterruptionBegan,
        "interruptionEnded resume" to Event.InterruptionEnded(true), "interruptionEnded stay" to Event.InterruptionEnded(false), "routeLost" to Event.RouteLost,
        "pageAudioBegan" to Event.PageAudioBegan, "failed" to Event.Failed, "stop" to Event.Stop,
    )

    private fun reason(reason: PauseReason) = if (reason == PauseReason.User) "user" else "interruption"

    private fun said(rules: ListenRules): String {
        val phase = when (val phase = rules.phase) {
            Phase.Idle -> "idle"
            Phase.Preparing -> "preparing"
            Phase.Playing -> "playing"
            is Phase.Paused -> "paused by ${reason(phase.reason)}"
        }
        fun yes(value: Boolean) = if (value) "yes" else "no"
        return "$phase, text ${yes(rules.script != null)}, at ${rules.index}, speed ${rules.speed}, session ${yes(rules.holdsSession)}, " +
            "pause waiting ${rules.pendingPause?.let(::reason) ?: "no"}"
    }

    private fun said(command: Command): String = when (command) {
        Command.ActivateSession -> "activateSession"
        Command.DeactivateSession -> "deactivateSession"
        Command.ReleaseSession -> "releaseSession"
        is Command.Speak -> "speak from ${command.from} speed ${command.speed}"
        Command.Silence -> "silence"
        Command.Publish -> "publish"
        Command.ClearNowPlaying -> "clearNowPlaying"
    }

    private fun states(given: Given) {
        val names = (given.any("states") as List<*>).map { (it as Map<*, *>)["state"] as String }
        /** The events that lead to a state from the first, in which every later state was found. */
        val ways = arrayOfNulls<List<Event>>(names.size)
        ways[0] = emptyList()
        var at = 0
        expectAll(70, given.each("states") { case ->
            val name = case.text("state")
            val way = need(ways[at])
            fun rules() = ListenRules().also { rules -> way.forEach(rules::handle) }
            assertEquals(name, said(rules()))
            assertEquals(case.on("active"), rules().isActive, name)
            assertEquals(case.on("shows_playing"), rules().isPlaying, name)
            val does = Given(case.any("events"))
            for ((said, event) in events) {
                val answer = Given(does.any(said))
                val rules = rules()
                assertEquals(answer.texts("commands"), rules.handle(event).map(::said), "$name: $said")
                val next = answer.number("to")
                assertEquals(names[next], said(rules), "$name: $said")
                if (ways[next] == null) ways[next] = way + event
                Given.finished(answer, Unit)
            }
            Given.finished(does, Unit)
            at++
        })
    }
}
