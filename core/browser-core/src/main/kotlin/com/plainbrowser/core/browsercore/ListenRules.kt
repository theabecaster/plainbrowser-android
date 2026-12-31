package com.plainbrowser.core.browsercore

/**
 * The states of Listen to Page. Every input is an [Event]: the person's taps, the commands of the lock screen and the headphones, the progress of
 * the voice, what the system does with the sound. The answer is the [Command]s that the player runs, in order.
 */
class ListenRules(speed: Double = FixedChoices.listenDefaultSpeed) {
    sealed interface Phase {
        /** Nothing to read: no voice, no sound session, nothing on the lock screen. */
        data object Idle : Phase

        /** The text of the page is being read, off the main thread, before the first word. */
        data object Preparing : Phase
        data object Playing : Phase
        data class Paused(val reason: PauseReason) : Phase
    }

    enum class PauseReason {
        /** The person paused, or something that never plays on by itself: headphones pulled, a page that began to play sound. */
        User,

        /** The system took the sound (a call, an alarm). Whether to play on is its advice; until it gives one the person can play. */
        Interruption,
    }

    sealed interface Event {
        /** The person started Listen on a page whose text is still being read. */
        data object Request : Event

        /** The text is ready: read it from the sentence [at]. */
        data class Prepared(val script: ListenScript, val at: Int) : Event

        /** The page had no text to read, or reading it failed. */
        data object PrepareFailed : Event

        /** The voice began this sentence. It only reports those it was given. */
        data class Began(val sentence: Int) : Event

        /** The voice spoke the last sentence. */
        data object ReachedEnd : Event
        data object Play : Event
        data object Pause : Event
        data object Toggle : Event
        data object SkipForward : Event
        data object SkipBack : Event
        data class SetSpeed(val speed: Double) : Event

        /** The system took the sound. */
        data object InterruptionBegan : Event

        /** The system gave it back, and says whether playing on is right. */
        data class InterruptionEnded(val shouldResume: Boolean) : Event

        /** The way out of the sound went (headphones pulled): never on to the speaker by surprise. */
        data object RouteLost : Event

        /** A page began to play sound: it gets the sound, as another app would. */
        data object PageAudioBegan : Event

        /** The sound could not be had, or the voice failed. */
        data object Failed : Event

        /** The person stopped, or the page went: its tab closed, or it went to another page. */
        data object Stop : Event
    }

    sealed interface Command {
        /** Take the sound for speech, before the first word. */
        data object ActivateSession : Command

        /** Give it back, and tell other apps that they may play again. */
        data object DeactivateSession : Command

        /** A page's sound has the session: forget it without giving it back, which would stop the page, and let go of the commands of the lock screen. */
        data object ReleaseSession : Command

        /** Speak from a sentence on. Whatever was speaking stops first. */
        data class Speak(val from: Int, val speed: Double) : Command

        /** Stop the voice where it is. Playing again starts that sentence over. */
        data object Silence : Command

        /** The lock screen and Plain's own control show the state as it is now. */
        data object Publish : Command

        /** Nothing about the page stays on the lock screen, and its commands go. */
        data object ClearNowPlaying : Command
    }

    var phase: Phase = Phase.Idle
        private set
    var script: ListenScript? = null
        private set

    /** The sentence that is spoken, or the one that playing starts from. */
    var index = 0
        private set
    var speed = if (speed in FixedChoices.listenSpeeds) speed else FixedChoices.listenDefaultSpeed
        private set

    /** Whether the sound was taken and not yet given back. It stays taken when another page takes the place of the first. */
    var holdsSession = false
        private set

    /** A pause that was asked for before the first word: the text still arrives, and the voice then waits. */
    var pendingPause: PauseReason? = null
        private set

    val isActive: Boolean get() = phase != Phase.Idle
    val isPlaying: Boolean get() = phase == Phase.Playing || phase == Phase.Preparing && pendingPause == null

    fun handle(event: Event): List<Command> = when (event) {
        Event.Request -> request()
        is Event.Prepared -> prepared(event.script, event.at)
        Event.PrepareFailed -> if (phase == Phase.Preparing) end() else nothing
        is Event.Began -> if (phase == Phase.Playing && script?.sentences?.indices?.contains(event.sentence) == true) {
            index = event.sentence
            publish
        } else {
            nothing
        }
        Event.ReachedEnd -> if (phase == Phase.Playing) end() else nothing
        Event.Play -> play()
        Event.Pause -> pause()
        Event.Toggle -> when (phase) {
            Phase.Playing -> pause()
            is Phase.Paused -> play()
            Phase.Preparing -> if (pendingPause == null) pause() else play()
            Phase.Idle -> nothing
        }
        Event.SkipForward -> skipForward()
        Event.SkipBack -> script?.let { moveTo(it.previousParagraph(index)) } ?: nothing
        is Event.SetSpeed -> if (event.speed in FixedChoices.listenSpeeds && event.speed != speed) {
            speed = event.speed
            // The sentence that is spoken starts over at the new pace, so the change is heard now.
            spoken()
        } else {
            nothing
        }
        Event.InterruptionBegan -> interruptionBegan()
        is Event.InterruptionEnded -> interruptionEnded(event.shouldResume)
        Event.RouteLost -> loseSound(toPage = false)
        Event.PageAudioBegan -> loseSound(toPage = true)
        Event.Failed, Event.Stop -> if (phase == Phase.Idle) nothing else end()
    }

    /** A second Listen on another page takes the place of the first, whose voice stops at once. */
    private fun request(): List<Command> {
        val wasActive = isActive
        phase = Phase.Preparing
        script = null
        index = 0
        pendingPause = null
        return if (wasActive) listOf(Command.Silence, Command.Publish) else publish
    }

    private fun prepared(script: ListenScript, at: Int): List<Command> {
        if (phase != Phase.Preparing) return nothing
        if (script.isEmpty) return end()
        this.script = script
        index = if (at in script.sentences.indices) at else 0
        val pause = pendingPause ?: return begin()
        // Paused before the first word: nothing is taken until the person plays.
        pendingPause = null
        phase = Phase.Paused(pause)
        return publish
    }

    private fun begin(): List<Command> {
        phase = Phase.Playing
        holdsSession = true
        return listOf(Command.ActivateSession, Command.Speak(index, speed), Command.Publish)
    }

    private fun play(): List<Command> = when {
        phase == Phase.Preparing && pendingPause != null -> {
            pendingPause = null
            publish
        }
        phase is Phase.Paused && script != null -> begin()
        else -> nothing
    }

    private fun pause(): List<Command> = when (phase) {
        Phase.Playing -> {
            phase = Phase.Paused(PauseReason.User)
            listOf(Command.Silence, Command.Publish)
        }
        // The person's pause wins over the system's later advice to play on.
        Phase.Paused(PauseReason.Interruption) -> {
            phase = Phase.Paused(PauseReason.User)
            publish
        }
        Phase.Preparing -> if (pendingPause == PauseReason.User) {
            nothing
        } else {
            pendingPause = PauseReason.User
            publish
        }
        else -> nothing
    }

    private fun skipForward(): List<Command> {
        val script = script ?: return nothing
        val next = script.nextParagraph(index)
        // After the last paragraph there is nothing left to read.
        return if (next != null) moveTo(next) else if (phase == Phase.Playing) end() else nothing
    }

    private fun moveTo(sentence: Int): List<Command> {
        index = sentence
        return spoken()
    }

    /** What is spoken changed: a voice that speaks starts again, a paused one only shows it. */
    private fun spoken(): List<Command> = if (phase == Phase.Playing) listOf(Command.Speak(index, speed), Command.Publish) else publish

    private fun interruptionBegan(): List<Command> = when {
        phase == Phase.Preparing && pendingPause == null -> {
            pendingPause = PauseReason.Interruption
            publish
        }
        phase == Phase.Playing -> {
            phase = Phase.Paused(PauseReason.Interruption)
            listOf(Command.Silence, Command.Publish)
        }
        else -> nothing
    }

    private fun interruptionEnded(shouldResume: Boolean): List<Command> = when {
        phase == Phase.Preparing && pendingPause == PauseReason.Interruption -> {
            pendingPause = if (shouldResume) null else PauseReason.User
            publish
        }
        phase != Phase.Paused(PauseReason.Interruption) -> nothing
        shouldResume -> play()
        else -> {
            phase = Phase.Paused(PauseReason.User)
            publish
        }
    }

    /** The headphones went, or a page has the sound now: Listen lets go of it and takes it again on Play. */
    private fun loseSound(toPage: Boolean): List<Command> {
        val release = if (toPage && holdsSession) listOf(Command.ReleaseSession) else nothing
        if (toPage) holdsSession = false
        return when (phase) {
            Phase.Playing -> {
                phase = Phase.Paused(PauseReason.User)
                listOf(Command.Silence) + release + Command.Publish
            }
            Phase.Preparing -> {
                pendingPause = PauseReason.User
                release + Command.Publish
            }
            // A pause that the system made is the person's now: it never plays on by itself.
            Phase.Paused(PauseReason.Interruption) -> {
                phase = Phase.Paused(PauseReason.User)
                release + Command.Publish
            }
            is Phase.Paused -> if (release.isEmpty()) nothing else release + Command.Publish
            Phase.Idle -> nothing
        }
    }

    /** Back to nothing: the voice stops, other apps get the sound back, the lock screen forgets the page. */
    private fun end(): List<Command> {
        val hadSession = holdsSession
        phase = Phase.Idle
        script = null
        index = 0
        holdsSession = false
        pendingPause = null
        return if (hadSession) {
            listOf(Command.Silence, Command.DeactivateSession, Command.ClearNowPlaying, Command.Publish)
        } else {
            listOf(Command.Silence, Command.Publish)
        }
    }

    private companion object {
        val publish = listOf(Command.Publish)
        val nothing = emptyList<Command>()
    }
}
