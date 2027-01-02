package com.plainbrowser.platform.android

import android.media.AudioManager
import com.plainbrowser.platform.android.OnPhoneSpeech.Download
import com.plainbrowser.platform.android.SpeechPhone.Hears
import java.lang.ref.WeakReference
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Delay
import kotlinx.coroutines.DisposableHandle
import kotlinx.coroutines.InternalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules between Plain and a recogniser of Android's that calls twice, late, in another order or never. */
class AndroidSpeechTests {
    /** One step after the other, and a clock that moves when it is told to. */
    @OptIn(InternalCoroutinesApi::class)
    private class Hand : CoroutineDispatcher(), Delay {
        private class Wait(val at: Long, val act: Runnable)

        private val steps = ArrayDeque<Runnable>()
        private val waits = mutableListOf<Wait>()
        private var now = 0L

        override fun dispatch(context: CoroutineContext, block: Runnable) { steps += block }
        override fun scheduleResumeAfterDelay(timeMillis: Long, continuation: CancellableContinuation<Unit>) {
            waits += Wait(now + timeMillis) { with(continuation) { resumeUndispatched(Unit) } }
        }
        override fun invokeOnTimeout(timeMillis: Long, block: Runnable, context: CoroutineContext): DisposableHandle {
            val wait = Wait(now + timeMillis, block).also { waits += it }
            return DisposableHandle { waits -= wait }
        }

        fun later(act: () -> Unit) { steps += Runnable(act) }
        fun step() { steps.removeFirstOrNull()?.run() }
        fun isStill() { while (true) steps.removeFirstOrNull()?.run() ?: return }
        fun pass(seconds: Int) {
            isStill()
            val until = now + seconds * 1000L
            while (true) {
                val next = waits.filter { it.at <= until }.minByOrNull { it.at } ?: break
                waits -= next
                now = next.at
                next.act.run()
                isStill()
            }
            now = until
        }
    }

    private inner class Phone : SpeechPhone {
        var hasOne = true
        val made = mutableListOf<One>()
        var isCall = false
        /** A call comes as the sound is taken. */
        var isRinging = false
        val sounds = mutableListOf<String>()
        lateinit var called: () -> Unit

        override fun hasRecogniser() = hasOne
        override fun recogniser() = if (hasOne) One().also { made += it } else null
        override fun later(act: () -> Unit) = hand.later(act)
        override fun sound(called: () -> Unit) = object : SpeechPhone.Sound {
            init { this@Phone.called = called }
            override fun isCall() = this@Phone.isCall
            override fun take() {
                sounds += "taken"
                if (isRinging) isCall = true
            }
            override fun giveBack() { sounds += "given back" }
        }

        inner class One : SpeechPhone.Recogniser {
            var destroyed = 0
            lateinit var answer: (SpeechAnswer) -> Unit
            var brings: String? = null
            lateinit var goesOn: () -> Unit
            lateinit var over: (Download) -> Unit
            var hears: Hears? = null

            override fun languages(answer: (SpeechAnswer) -> Unit) {
                if (isBroken) error("no service")
                this.answer = answer
            }
            override fun bring(language: String, goesOn: () -> Unit, over: (Download) -> Unit) {
                if (isBroken) error("no service")
                brings = language
                this.goesOn = goesOn
                this.over = over
            }
            override fun start(language: String, to: Hears) {
                if (isBroken) error("no service")
                hears = to
            }
            override fun destroy() {
                destroyed++
                if (isStuck) error("no service")
            }
        }

        var isBroken = false
        /** It cannot even be given back. */
        var isStuck = false
    }

    private val hand = Hand()
    private val phone = Phone()
    private val speech = AndroidSpeech(phone, CoroutineScope(hand), hand)
    private val told = mutableListOf<Any>()

    private fun listener(name: String = "") = object : SpeechListener {
        override fun heard(text: String, endsUtterance: Boolean) { told += "$name$text${if (endsUtterance) "." else ""}" }
        override fun ended(why: SpeechEnd) { told += why }
        override fun lost() { told += "${name}lost" }
    }

    private fun listen(name: String = "") = speech.listen("en-US", listener(name)).also { hand.isStill() }

    private fun isAllGivenBack(whatever: String = "") {
        hand.isStill()
        assertEquals("$whatever: the sound, once", phone.sounds.count { it == "taken" }, phone.sounds.count { it == "given back" })
        assertTrue("$whatever: each recogniser, once: ${phone.made.map { it.destroyed }}", phone.made.all { it.destroyed == 1 })
    }

    // --- Listening ---

    /** Every order of up to five calls of two parts, with a start and an end between them: only the part that is open is heard, and it ends once. */
    @Test fun onlyTheOpenPartIsHeardInWhateverOrderItsServiceCalls() {
        val calls = listOf("a says", "a is through", "a fails", "b says", "b is through", "b fails", "goes on", "ends")
        fun walk(before: List<String>) {
            if (before.isNotEmpty()) check(before)
            if (before.size < 5) for (next in calls) walk(before + next)
        }
        walk(emptyList())
    }

    private fun check(order: List<String>) {
        phone.made.clear()
        phone.sounds.clear()
        told.clear()
        val run = listen()
        val expected = mutableListOf<Any>()
        var open: Int? = 0
        var parts = 1
        var isOver = false
        for (call in order) {
            when (call) {
                "goes on" -> {
                    run.goOn()
                    hand.isStill()
                    if (!isOver && open == null) open = parts++
                }
                "ends" -> {
                    run.end()
                    isOver = true
                    open = null
                }
                else -> {
                    val part = if (call.startsWith("a")) 0 else 1
                    val hears = phone.made.getOrNull(part)?.hears ?: continue
                    val isOpen = open == part
                    when (call.drop(2)) {
                        "says" -> {
                            hears.heard("$part", endsUtterance = false)
                            if (isOpen) expected += "$part"
                        }
                        "is through" -> {
                            hears.heard("$part", endsUtterance = true)
                            hears.ended(SpeechEnd.Over)
                            if (isOpen) {
                                expected += "$part."
                                expected += SpeechEnd.Over
                            }
                        }
                        else -> {
                            hears.ended(SpeechEnd.Failed)
                            if (isOpen) expected += SpeechEnd.Failed
                        }
                    }
                    if (isOpen && !call.endsWith("says")) open = null
                }
            }
        }
        assertEquals("$order", expected, told)
        assertEquals("$order: a recogniser for each part", parts, phone.made.size)
        run.end()
        isAllGivenBack("$order")
    }

    /** Before the first step, and after each one. */
    @Test fun whatIsTakenIsGivenBackWheneverItEnds() {
        for (steps in 0..12) {
            phone.sounds.clear()
            phone.made.clear()
            val run = speech.listen("en-US", listener())
            repeat(steps) { hand.step() }
            run.end()
            run.end()
            isAllGivenBack("after $steps")
            assertTrue("in this order: ${phone.sounds}", phone.sounds.isEmpty() || phone.sounds == listOf("taken", "given back"))
        }
    }

    @Test fun anotherWindowTakesTheMicrophone() {
        val first = listen("first ")
        val second = listen("second ")
        assertEquals(listOf<Any>("first lost"), told)
        phone.made[0].hears!!.heard("late", endsUtterance = false)
        phone.made[1].hears!!.heard("heron", endsUtterance = false)
        assertEquals(listOf<Any>("first lost", "second heron"), told)
        first.end()
        second.end()
        isAllGivenBack()
    }

    @Test fun aCallEndsItAndKeepsItFromBeginning() {
        val _ = listen()
        phone.called()
        phone.called()
        assertEquals(listOf<Any>("lost"), told)
        isAllGivenBack()
        phone.isCall = true
        val _ = listen()
        assertEquals(listOf<Any>("lost", SpeechEnd.Failed), told)
        assertEquals("no recogniser is made for silence", 1, phone.made.size)
        assertEquals("nor does other sound go low", 1, phone.sounds.count { it == "taken" })
        phone.isCall = false
        phone.isRinging = true
        listen().end()
        assertEquals("nor for one that comes meanwhile", 1, phone.made.size)
        isAllGivenBack()
    }

    @Test fun theSoundIsTakenOnceHoweverOftenItGoesOn() {
        val run = listen()
        repeat(3) {
            phone.made.last().hears!!.ended(SpeechEnd.Over)
            run.goOn()
            hand.isStill()
        }
        assertEquals(4, phone.made.size)
        assertEquals(listOf("taken"), phone.sounds)
        run.goOn()
        run.end()
        isAllGivenBack()
    }

    @Test fun everyKindOfCallIsOne() {
        val calls = listOf(
            AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_CALL_SCREENING,
            AudioManager.MODE_CALL_REDIRECT, AudioManager.MODE_COMMUNICATION_REDIRECT,
        )
        for (call in calls) assertTrue("$call", AndroidSpeech.isCall(call))
        assertFalse(AndroidSpeech.isCall(AudioManager.MODE_NORMAL))
    }

    @Test fun aServiceThatIsNotThereIsAFailure() {
        phone.isBroken = true
        listen().end()
        phone.hasOne = false
        listen().end()
        assertEquals(listOf<Any>(SpeechEnd.Failed, SpeechEnd.Failed), told)
        isAllGivenBack()
    }

    /** The listener ends it all from within the start. */
    @Test fun oneThatFailsAsItBeginsIsGivenBackToo() {
        var run: OnPhoneSpeech.Listening? = null
        run = speech.listen("en-US", object : SpeechListener {
            override fun heard(text: String, endsUtterance: Boolean) = Unit
            override fun ended(why: SpeechEnd) { run?.end() }
            override fun lost() = Unit
        })
        phone.isBroken = true
        isAllGivenBack()
        assertEquals(1, phone.made.size)
    }

    @Test fun whatCannotBeGivenBackStopsNothingElse() {
        phone.isStuck = true
        assertNull("its fault goes no further", runCatching { listen().end() }.exceptionOrNull())
        listen().end()
        isAllGivenBack("listening")
        val _ = speech.ask { told += it }
        hand.isStill()
        phone.made.last().answer(SpeechAnswer.Unsaid)
        isAllGivenBack("asking")
        val _ = speech.download("en-US") { told += it }
        phone.made.last().over(Download.Done)
        assertEquals(listOf<Any>(SpeechAnswer.Unsaid, Download.Done), told)
        val _ = speech.download("en-US") { told += it }
        assertEquals("and the next one begins", 2, brought.size)
    }

    // --- What it can do ---

    @Test fun aServiceThatNeverAnswersSaysNothingAndIsLetGo() {
        val _ = speech.ask { told += it }
        hand.pass(9)
        assertTrue(told.isEmpty())
        hand.pass(1)
        assertEquals(listOf<Any>(SpeechAnswer.Unsaid), told)
        isAllGivenBack()
        phone.isBroken = true
        val _ = speech.ask { told += it }
        hand.isStill()
        assertEquals("one that cannot be asked", listOf<Any>(SpeechAnswer.Unsaid, SpeechAnswer.Unsaid), told)
        isAllGivenBack()
        phone.hasOne = false
        val _ = speech.ask { told += it }
        hand.isStill()
        assertEquals(SpeechAnswer.None, told.last())
    }

    // --- Downloads ---

    private val brought get() = phone.made.mapNotNull { it.brings }

    @Test fun aLanguageIsBroughtOnceHoweverManyAsk() {
        val _ = speech.download("en-US") { told += "first $it" }
        val _ = speech.download("en-US") { told += "second $it" }
        val _ = speech.download("es-ES") { told += "Spanish $it" }
        assertEquals(listOf("en-US", "es-ES"), brought)
        phone.made[0].over(Download.Done)
        phone.made[0].over(Download.Failed)
        assertEquals(listOf<Any>("first Done", "second Done"), told)
        val _ = speech.download("en-US") { told += "third $it" }
        assertEquals("the one of before is over", 3, brought.size)
        phone.made[1].over(Download.Failed)
        phone.made[2].over(Download.Failed)
        isAllGivenBack()
    }

    @Test fun aDownloadThatNeverTellsIsLetGoAndOneThatGoesOnIsNot() {
        val _ = speech.download("en-US") { told += it }
        hand.pass(119)
        phone.made[0].goesOn()
        hand.pass(119)
        assertTrue(told.isEmpty())
        hand.pass(1)
        assertEquals(listOf<Any>(Download.Unheard), told)
        isAllGivenBack()
        val _ = speech.download("en-US") { told += it }
        assertEquals("a tap may ask again", 2, brought.size)
    }

    /** Android does it later, or it takes long: each tap joins it, and all hear when nothing came. */
    @Test fun aDownloadUnderWayIsNotAskedForAtEachTap() {
        val _ = speech.download("en-US") { told += "first $it" }
        phone.made[0].goesOn()
        hand.pass(60)
        val _ = speech.download("en-US") { told += "second $it" }
        assertEquals(1, brought.size)
        hand.pass(60)
        assertEquals(listOf<Any>("first Unheard", "second Unheard"), told)
        isAllGivenBack()
        val _ = speech.download("en-US") { told += it }
        assertEquals(2, brought.size)
    }

    @Test fun aDownloadThatCannotBeginFailsAtOnce() {
        phone.isBroken = true
        val _ = speech.download("en-US") { told += it }
        phone.hasOne = false
        val _ = speech.download("en-US") { told += it }
        assertEquals(listOf<Any>(Download.Failed, Download.Failed), told)
        isAllGivenBack()
    }

    // --- A window that has gone ---

    private class Window { val said = mutableListOf<Any>() }

    /** Android may hold what it was given for ever. */
    @Test fun aWindowThatIsGoneIsHeldByNobody() {
        fun begin(): Pair<WeakReference<Window>, () -> Unit> {
            val window = Window()
            val ask = speech.ask { window.said += it }
            val download = speech.download("en-US") { window.said += it }
            val run = speech.listen("en-US", object : SpeechListener {
                override fun heard(text: String, endsUtterance: Boolean) { window.said += text }
                override fun ended(why: SpeechEnd) { window.said += why }
                override fun lost() { window.said += "lost" }
            })
            hand.isStill()
            return WeakReference(window) to {
                ask()
                download()
                run.end()
            }
        }
        val (window, close) = begin()
        close()
        hand.isStill()
        for (turn in 1..50) if (window.get() != null) {
            System.gc()
            System.runFinalization()
            Thread.yield()
        }
        assertNull("it is still held", window.get())
        assertEquals("the download goes on for the others", 0, phone.made.first { it.brings != null }.destroyed)
    }
}
