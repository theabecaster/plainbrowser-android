package com.plainbrowser.ui.feature.sheets

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearModelTests {
    private val scope = CoroutineScope(Dispatchers.Unconfined + Job())
    @After fun end() = scope.cancel()

    private var clears = 0
    private var cleared = 0
    private var gate = CompletableDeferred<Boolean>()
    private val model = ClearModel(scope, { clears++; gate.await() }, { cleared++ })
    private val first = Any()
    private val second = Any()
    /** Without the count, which has a case of its own. */
    private fun shown() = model.state.value.copy(count = 0)

    @Test fun oneRunsAtATimeAndSaysWhenItIsDone() {
        for (window in listOf(first, second)) model.start(window)
        assertEquals(1, clears)
        assertEquals(ClearState(isClearing = true, teller = first), shown())
        assertEquals("not felt before it is done", 0, cleared)
        assertTrue(gate.complete(true))
        assertEquals(ClearState(), shown())
        assertEquals(1, cleared)
    }

    /** It never looks as if all had gone; and the next one begins without the last one's word. */
    @Test fun whatIsLeftIsSaid() {
        // The last one: something in the clear was cancelled, and the app's scope goes on.
        for (fails in listOf<(CompletableDeferred<Boolean>) -> Boolean>({ it.complete(false) }, { it.completeExceptionally(IOException()) }, { it.completeExceptionally(CancellationException()) })) {
            model.start(first)
            assertEquals(ClearState(isClearing = true, teller = first), shown())
            assertTrue(fails(gate))
            assertEquals(ClearState(hasFailed = true, teller = first), shown())
            gate = CompletableDeferred()
            model.told(first)
            assertEquals(ClearState(), shown())
        }
        assertEquals(0, cleared)
    }

    @Test fun whoStartedItSaysThatItFailed() {
        model.start(first)
        model.offers(second)
        assertTrue(gate.complete(false))
        model.offers(second)
        assertEquals(first, model.state.value.teller)
    }

    @Test fun whenThatOneHasGoneTheNextOneSaysItAndNoOther() {
        model.start(first)
        model.leaves(first)
        assertEquals("it goes on", ClearState(isClearing = true), shown())
        model.offers(second)
        assertTrue(gate.complete(false))
        assertEquals("nobody is there", ClearState(hasFailed = true), shown())
        for (window in listOf(second, first)) model.offers(window)
        assertEquals(second, model.state.value.teller)
        model.leaves(first)
        assertEquals("another one's end changes nothing", second, model.state.value.teller)
        model.leaves(second)
        model.offers(first)
        assertEquals("closed before it was read", ClearState(hasFailed = true, teller = first), shown())
    }

    /** An answer that comes late takes nothing from a clear that runs by now. */
    @Test fun aLateAnswerLeavesTheNextOneAlone() {
        model.start(first)
        model.told(first)
        assertEquals(ClearState(isClearing = true, teller = first), shown())
    }

    /** Whoever asks for another one hears of it there. Until somebody has read it, none begins. */
    @Test fun aFailureThatNobodyHasReadComesBeforeTheNextClear() {
        assertTrue(model.mayAsk(first))
        model.start(first)
        assertFalse("one runs", model.mayAsk(second))
        assertTrue(gate.complete(false))
        gate = CompletableDeferred()
        assertFalse(model.mayAsk(second))
        assertEquals("said where the finger is, and nowhere else", ClearState(hasFailed = true, teller = second), shown())
        model.told(first)
        assertEquals("the first one did not say it", ClearState(hasFailed = true, teller = second), shown())
        model.start(first)
        assertEquals("its question was still open", ClearState(hasFailed = true, teller = first), shown())
        assertEquals(1, clears)
        model.told(first)
        assertTrue(model.mayAsk(second))
        model.start(second)
        assertEquals(2, clears)
    }

    /** Each window compares its open question with it, also one that saw nothing of the clear between two frames, or that was made anew. */
    @Test fun eachClearCountsOnce() {
        val counts = ArrayList<Int>()
        fun count() { counts += model.state.value.count }
        count()
        model.start(first)
        model.start(second)
        count()
        assertTrue(gate.complete(true))
        count()
        gate = CompletableDeferred()
        model.start(second)
        assertTrue(gate.complete(false))
        count()
        model.told(second)
        count()
        assertEquals(listOf(0, 1, 1, 2, 2), counts)
    }
}
