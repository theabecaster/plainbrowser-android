package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.ListenRules.Command
import com.plainbrowser.core.browsercore.ListenRules.Command.ActivateSession
import com.plainbrowser.core.browsercore.ListenRules.Command.ClearNowPlaying
import com.plainbrowser.core.browsercore.ListenRules.Command.DeactivateSession
import com.plainbrowser.core.browsercore.ListenRules.Command.Publish
import com.plainbrowser.core.browsercore.ListenRules.Command.ReleaseSession
import com.plainbrowser.core.browsercore.ListenRules.Command.Silence
import com.plainbrowser.core.browsercore.ListenRules.Command.Speak
import com.plainbrowser.core.browsercore.ListenRules.Event
import com.plainbrowser.core.browsercore.ListenRules.PauseReason
import com.plainbrowser.core.browsercore.ListenRules.Phase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The states of Listen to Page (Swift: `ListenRulesTests`). */
class ListenRulesTests {
    private val script = ListenScript.of(null, "Alpha one. Beta two.\n\nGamma three.\n\nDelta four. Echo five. Foxtrot six.")
    private val paused = Phase.Paused(PauseReason.User)

    private fun rules(vararg events: Event) = ListenRules().also { rules -> events.forEach(rules::handle) }
    private fun playing() = rules(Event.Request, Event.Prepared(script, 0))

    private fun ListenRules.expect(event: Event, vararg commands: Command, about: String = "$event") =
        assertEquals(commands.toList(), handle(event), about)

    @Test fun startTakesTheSessionThenSpeaks() {
        val rules = ListenRules()
        rules.expect(Event.Request, Publish)
        expect(rules.phase == Phase.Preparing && rules.isPlaying)
        rules.expect(Event.Prepared(script, 3), ActivateSession, Speak(3, 1.0), Publish)
        expect(rules.phase == Phase.Playing && rules.index == 3 && rules.holdsSession)
        rules.expect(Event.Began(4), Publish)
        assertEquals(4, rules.index)
    }

    @Test fun noTextEndsWithoutTouchingTheSession() {
        val rules = rules(Event.Request)
        rules.expect(Event.Prepared(ListenScript.of(null, ""), 0), Silence, Publish)
        assertEquals(Phase.Idle, rules.phase)
        rules.handle(Event.Request)
        rules.expect(Event.PrepareFailed, Silence, Publish)
        expect(!rules.isActive)
    }

    @Test fun pauseAndPlayStartTheSentenceOver() {
        val rules = playing()
        rules.handle(Event.Began(1))
        rules.expect(Event.Toggle, Silence, Publish)
        assertEquals(paused, rules.phase)
        rules.expect(Event.Pause, about = "pausing twice does nothing")
        rules.expect(Event.Toggle, ActivateSession, Speak(1, 1.0), Publish)
        rules.expect(Event.Play, about = "playing twice does nothing")
    }

    @Test fun skipsMoveByParagraphAndPausedStaysPaused() {
        val rules = playing()
        rules.expect(Event.SkipForward, Speak(2, 1.0), Publish)
        rules.handle(Event.SkipForward)
        assertEquals(3, rules.index)
        rules.handle(Event.Began(5))
        rules.expect(Event.SkipBack, Speak(3, 1.0), Publish)
        rules.handle(Event.Pause)
        rules.expect(Event.SkipBack, Publish)
        expect(rules.index == 2 && rules.phase == paused)
        rules.expect(Event.SkipForward, Publish)
        assertEquals(3, rules.index)
        rules.expect(Event.SkipForward, about = "paused on the last paragraph: nowhere to go")
        rules.handle(Event.Play)
        rules.expect(Event.SkipForward, Silence, DeactivateSession, ClearNowPlaying, Publish, about = "past the end: done")
        assertEquals(Phase.Idle, rules.phase)
    }

    @Test fun speedIsHeardAtOnceAndOnlyFromTheFixedSet() {
        val rules = playing()
        rules.expect(Event.SetSpeed(1.5), Speak(0, 1.5), Publish)
        rules.expect(Event.SetSpeed(1.5))
        rules.expect(Event.SetSpeed(3.0), about = "not one of the speeds")
        rules.handle(Event.Pause)
        rules.expect(Event.SetSpeed(0.75), Publish)
        assertEquals(0.75, rules.speed)
        assertEquals(1.0, ListenRules(9.0).speed, "a stored value that is no longer offered")
    }

    @Test fun aCallPausesAndTheSystemSaysWhetherToResume() {
        val rules = playing()
        rules.expect(Event.InterruptionBegan, Silence, Publish)
        assertEquals(Phase.Paused(PauseReason.Interruption), rules.phase)
        rules.expect(Event.InterruptionEnded(true), ActivateSession, Speak(0, 1.0), Publish)
        rules.handle(Event.InterruptionBegan)
        rules.expect(Event.InterruptionEnded(false), Publish)
        assertEquals(paused, rules.phase, "not resumed: the user plays")
        rules.expect(Event.InterruptionEnded(true), about = "a late resume never overrides it")
    }

    @Test fun theUsersPauseWinsOverTheSystemsResume() {
        val rules = playing()
        rules.handle(Event.InterruptionBegan)
        rules.expect(Event.Pause, Publish)
        rules.expect(Event.InterruptionEnded(true))
        assertEquals(paused, rules.phase)
        val other = playing()
        other.handle(Event.Pause)
        other.expect(Event.InterruptionBegan, about = "already paused by the user")
    }

    @Test fun headphonesPulledOrAPagesSoundPauseForGood() {
        val rules = playing()
        rules.expect(Event.RouteLost, Silence, Publish)
        assertEquals(paused, rules.phase)
        val page = playing()
        page.expect(Event.PageAudioBegan, Silence, ReleaseSession, Publish, about = "the page has the session now")
        expect(!page.holdsSession)
        page.expect(Event.Stop, Silence, Publish, about = "stopping never deactivates the page's session")
        val resumed = playing()
        resumed.handle(Event.PageAudioBegan)
        resumed.expect(Event.Play, ActivateSession, Speak(0, 1.0), Publish, about = "Play takes it back")
        val replacing = playing()
        replacing.handle(Event.Request)
        replacing.expect(Event.PageAudioBegan, ReleaseSession, Publish, about = "the first page's session and commands go")
        replacing.handle(Event.Prepared(script, 0))
        replacing.expect(Event.Stop, Silence, Publish)
        val interrupted = playing()
        interrupted.handle(Event.InterruptionBegan)
        interrupted.expect(Event.RouteLost, Publish)
        interrupted.expect(Event.InterruptionEnded(true))
    }

    @Test fun aPauseBeforeTheFirstWordIsKept() {
        val rules = rules(Event.Request)
        rules.expect(Event.Pause, Publish)
        expect(rules.pendingPause == PauseReason.User && !rules.isPlaying)
        rules.expect(Event.Prepared(script, 2), Publish, about = "the text arrives; nothing is taken or spoken")
        expect(rules.phase == paused && rules.index == 2 && !rules.holdsSession)
        rules.expect(Event.Play, ActivateSession, Speak(2, 1.0), Publish)

        val toggled = rules(Event.Request)
        toggled.expect(Event.Toggle, Publish)
        toggled.expect(Event.Toggle, Publish, about = "Play again before the text: it speaks when it comes")
        toggled.expect(Event.Prepared(script, 0), ActivateSession, Speak(0, 1.0), Publish)

        val unplugged = rules(Event.Request)
        unplugged.expect(Event.RouteLost, Publish)
        unplugged.handle(Event.Prepared(script, 0))
        assertEquals(paused, unplugged.phase, "headphones pulled while it prepared: never on to the speaker")

        val called = rules(Event.Request)
        called.expect(Event.InterruptionBegan, Publish)
        called.expect(Event.InterruptionEnded(true), Publish)
        assertNull(called.pendingPause)

        val missed = rules(Event.Request, Event.InterruptionBegan, Event.Prepared(script, 0))
        assertEquals(Phase.Paused(PauseReason.Interruption), missed.phase)
        missed.expect(Event.InterruptionEnded(true), ActivateSession, Speak(0, 1.0), Publish)

        assertNull(rules(Event.Request, Event.Pause, Event.Request).pendingPause, "a new Listen starts playing")
    }

    @Test fun theEndAndStopGiveEverythingBack() {
        val rules = playing()
        rules.expect(Event.ReachedEnd, Silence, DeactivateSession, ClearNowPlaying, Publish)
        expect(rules.phase == Phase.Idle && rules.script == null && !rules.holdsSession)
        rules.expect(Event.Stop)
        val other = playing()
        other.handle(Event.Pause)
        other.expect(Event.Stop, Silence, DeactivateSession, ClearNowPlaying, Publish)
        playing().expect(Event.Failed, Silence, DeactivateSession, ClearNowPlaying, Publish)
    }

    @Test fun anotherPageReplacesTheFirstAndKeepsTheSession() {
        val rules = playing()
        rules.expect(Event.Request, Silence, Publish)
        expect(rules.holdsSession, "the session goes on into the next page")
        rules.expect(Event.Began(1), about = "the old voice's late report is dropped")
        rules.expect(
            Event.PrepareFailed, Silence, DeactivateSession, ClearNowPlaying, Publish, about = "a replacement with no text still gives the session back",
        )
    }

    @Test fun eventsBeforeAnythingIsReadDoNothing() {
        val rules = ListenRules()
        val events = listOf(
            Event.Play, Event.Pause, Event.Toggle, Event.SkipForward, Event.SkipBack, Event.Began(0), Event.ReachedEnd, Event.InterruptionBegan,
            Event.InterruptionEnded(true), Event.RouteLost, Event.Stop,
        )
        for (event in events) rules.expect(event)
        rules.expect(Event.SetSpeed(1.25), Publish, about = "the speed is kept for the next page")
    }
}
