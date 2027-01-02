package com.plainbrowser.app

import com.plainbrowser.core.browsercore.LoadFailure
import com.plainbrowser.core.browsercore.SearchEngine
import com.plainbrowser.core.browsercore.TabID
import com.plainbrowser.engine.web.HostLookup
import com.plainbrowser.engine.web.PageFailure
import com.plainbrowser.engine.web.PageState
import kotlin.coroutines.EmptyCoroutineContext
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddressCorrectionsTests {
    private val tab = UUID.randomUUID()
    private val said = mutableListOf<String>()
    private val there = mutableSetOf("developer.apple.com", "gogle.example")
    private var visited = emptySet<String>()
    private var asksHistory = 0
    private val online = MutableStateFlow(true)
    private var isOnline by online::value
    private val onScreen = MutableStateFlow(true)
    private var isInFront = true
    private var whenChosen: () -> Unit = {}
    private val isLockOpen = MutableStateFlow(true)
    private var engine = SearchEngine.typed("https://search.example/?q=%s")
    private var settings = CompletableDeferred(Unit)
    private val asked = mutableListOf<String>()
    private var number = 0
    private val looked = CopyOnWriteArrayList<String>()

    private inner class Case(scope: CoroutineScope, address: String, text: String = address, isPrivate: Boolean = false, before: suspend () -> Unit = {}) {
        val state = MutableStateFlow(PageState(address, isLoading = true))
        var changes = 0
        private val over = CompletableDeferred<Unit>()
        val corrections = AddressCorrections(
            scope, EmptyCoroutineContext, HostLookup { looked += it; it in there }, { isOnline }, { online }, { asksHistory++; before(); visited }, { settings.await(); engine.resultsURL(it).also { whenChosen() } },
            { _, to, note ->
                said += "$to " + when (note) {
                    is AddressCorrections.Note.WentTo -> "went to ${note.host}"
                    is AddressCorrections.Note.Searched -> "searched for ${note.host}"
                }
            },
            { onScreen.first { it } },
            { if (isInFront) asked += it.text; isInFront },
            { load -> if (load.isPrivate) { val _ = isLockOpen.first { it } }; true },
        ) {
            changes++
            over.complete(Unit)
        }
        val load = TypedLoad(tab, text, address, isPrivate, state).also(corrections::typed)
        val failure = PageFailure(address, LoadFailure.NotFound, false, ++number)

        fun fails(with: PageFailure = failure) { state.value = PageState(with.address, failure = with) }
        /** And what it waits for from then on has begun. */
        suspend fun settles() {
            withTimeout(5_000) { over.await() }
            isHeard()
        }
        fun shown(at: PageFailure = failure) = corrections.of(tab, at)
        fun offered() = (shown() as? AddressCorrections.Shown.Offer)?.hosts
    }

    /** Whoever waits for a state hears of this one before the next: a flow keeps only the last. */
    private suspend fun isHeard() = repeat(20) { yield() }

    private suspend fun turns(isOn: Boolean) {
        isOnline = isOn
        isHeard()
    }

    private fun run(test: suspend CoroutineScope.() -> Unit) = runBlocking(Dispatchers.Unconfined) {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try { scope.test() } finally { scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel() }
    }

    @Test fun aSureOneOpens() = run {
        val case = Case(this, "https://developer.apple.clm/docs?a=1")
        assertEquals("the error does not come first", AddressCorrections.Shown.Looking, case.shown())
        case.fails()
        case.settles()
        assertEquals(listOf("https://developer.apple.com/docs?a=1 went to developer.apple.com"), said)
        assertNull(case.shown())
    }

    @Test fun oneThatMayBeMeantIsOffered() = run {
        there += "apple.com"
        val case = Case(this, "https://apple.co/")
        case.fails()
        case.settles()
        assertEquals(listOf("apple.com"), case.offered())
        assertEquals("https://apple.com/", (case.shown() as AddressCorrections.Shown.Offer).address("apple.com"))
        assertNull("it is of this failure alone", case.shown(case.failure.copy(address = "https://other.com/")))
        assertEquals(emptyList<String>(), said)
        case.state.value = PageState("https://b.com/", isLoading = true)
        isHeard()
        assertNull("another load takes it away", case.shown())
        assertEquals(2, case.changes)
    }

    /** A typed address is faster than the settings of a cold start, and its name may fail before they are read. */
    @Test fun wordsWaitForTheEngineThatWasChosen() = run {
        settings = CompletableDeferred()
        val case = Case(this, "https://xqzvw.com/", text = "xqzvw.com")
        case.fails()
        isHeard()
        assertEquals(emptyList<String>(), said)
        assertEquals("the error does not come meanwhile", AddressCorrections.Shown.Looking, case.shown())
        engine = SearchEngine.typed("https://chosen.example/?q=%s")
        settings.complete(Unit)
        case.settles()
        assertEquals(listOf("https://chosen.example/?q=xqzvw.com searched for xqzvw.com"), said)
    }

    @Test fun wordsThatWaitGiveWayToAnotherPage() = run {
        settings = CompletableDeferred()
        val case = Case(this, "https://xqzvw.com/", text = "xqzvw.com")
        case.fails()
        isHeard()
        case.state.value = PageState("https://b.com/", isLoading = true)
        isHeard()
        settings.complete(Unit)
        isHeard()
        assertEquals(emptyList<String>(), said)
    }

    @Test fun nothingLikelyIsSearchedForAsItWasTyped() = run {
        val case = Case(this, "https://xqzvw.com/", text = "xqzvw.com")
        case.fails()
        case.settles()
        assertEquals(listOf("https://search.example/?q=xqzvw.com searched for xqzvw.com"), said)
    }

    @Test fun aPrivateTabLooksAtNoHistory() = run {
        there += "herons.com"
        visited = setOf("herons.com")
        val private = Case(this, "https://heronz.com/", isPrivate = true)
        private.fails()
        private.settles()
        assertEquals(0, asksHistory)
        assertEquals(1, said.size)
        said.clear()
        val case = Case(this, "https://heronz.com/")
        case.fails()
        case.settles()
        assertEquals(listOf("https://herons.com/ went to herons.com"), said)
    }

    @Test fun behindTheLockNobodyIsAsked() = run {
        isLockOpen.value = false
        val case = Case(this, "https://developer.apple.clm/", isPrivate = true)
        case.fails()
        isHeard()
        assertEquals("no name is looked up", emptyList<String>(), looked)
        isLockOpen.value = true
        case.settles()
        assertEquals(listOf("https://developer.apple.com/ went to developer.apple.com"), said)
    }

    @Test fun aLockThatClosesDuringTheLookHoldsWhatWasFound() = run {
        val chosen = CompletableDeferred<Unit>()
        whenChosen = {
            isLockOpen.value = false
            chosen.complete(Unit)
        }
        val case = Case(this, "https://xqzvw.com/", text = "xqzvw.com", isPrivate = true)
        case.fails()
        withTimeout(5_000) { chosen.await() }
        isHeard()
        assertEquals(emptyList<String>(), said)
        isLockOpen.value = true
        case.settles()
        assertEquals(listOf("https://search.example/?q=xqzvw.com searched for xqzvw.com"), said)
    }

    @Test fun whatIsNoTypedNameThatCannotBeFoundKeepsItsError() = run {
        val ways = listOf<(Case) -> Unit>(
            { it.fails(it.failure.copy(reason = LoadFailure.TimedOut)) },
            { it.fails(it.failure.copy(address = "https://redirected.clm/")) },
            { it.state.value = PageState("https://developer.apple.clm/", arrival = 1) },
            { isOnline = false; it.fails() },
        )
        for (ends in ways) {
            isOnline = true
            val case = Case(this, "https://developer.apple.clm/")
            ends(case)
            case.settles()
            assertNull(case.shown())
        }
        isOnline = true
        for (address in listOf("https://build.team/", "https://printer.local/", "https://me:word@apple.clm/", "https://apple.clm:8080/")) {
            val case = Case(this, address)
            assertNull("$address: nobody looks for it", case.shown())
            case.fails()
            case.settles()
            assertNull(address, case.shown())
        }
        assertEquals("no name of theirs is asked for", emptyList<String>(), looked)
        assertEquals(emptyList<String>(), said)
    }

    @Test fun whoeverGoesOnMeanwhileIsNotTakenAway() = run {
        val answer = CompletableDeferred<Unit>()
        val case = Case(this, "https://developer.apple.clm/") { answer.await() }
        case.fails()
        isHeard()
        assertEquals(AddressCorrections.Shown.Looking, case.shown())
        case.state.value = PageState("https://b.com/", isLoading = true)
        case.settles()
        answer.complete(Unit)
        assertEquals(emptyList<String>(), said)
    }

    @Test fun theNetworkThatWentMeanwhileIsNoAnswer() = run {
        val answer = CompletableDeferred<Unit>()
        val case = Case(this, "https://developer.apple.clm/") { answer.await() }
        case.fails()
        isHeard()
        isOnline = false
        answer.complete(Unit)
        case.settles()
        assertEquals("no name is asked for", emptyList<String>(), looked)
        assertEquals(emptyList<String>(), said)
        assertNull(case.shown())
    }

    /** What was typed stays typed, for Try Again and for the one try by itself when the internet is back. */
    @Test fun withoutInternetItIsAskedForOnceMoreWhenThatIsBack() = run {
        for (reason in listOf(LoadFailure.Offline, LoadFailure.NotFound)) {
            asked.clear()
            isOnline = false
            val case = Case(this, "https://developer.apple.clm/", text = "developer.apple.clm")
            val failure = case.failure.copy(reason = reason)
            case.fails(failure)
            case.settles()
            assertNull("the error is there", case.shown(failure))
            assertEquals("developer.apple.clm", case.corrections.typedFor(tab, failure)?.text)
            assertNull("not for another page", case.corrections.typedFor(tab, failure.copy(address = "https://b.com/")))
            assertEquals(emptyList<String>(), asked)
            isInFront = false
            turns(true)
            assertEquals("another tab is in front", emptyList<String>(), asked)
            isInFront = true
            for (isOn in listOf(false, true, false, true)) turns(isOn)
            assertEquals("once", listOf("developer.apple.clm"), asked)
        }
        assertEquals(emptyList<String>(), said)
    }

    @Test fun whoeverLeftTheErrorIsNotBroughtBack() = run {
        isOnline = false
        val case = Case(this, "https://developer.apple.clm/")
        case.fails()
        turns(false)
        case.state.value = PageState("https://b.com/", isLoading = true)
        turns(true)
        assertEquals(emptyList<String>(), asked)
        assertNull(case.corrections.typedFor(tab, case.failure))
    }

    @Test fun whoeverLooksAtAnotherAppIsNotAskedForUntilTheyAreBack() = run {
        isOnline = false
        onScreen.value = false
        val case = Case(this, "https://developer.apple.clm/", text = "developer.apple.clm")
        case.fails()
        case.settles()
        turns(true)
        assertEquals("the window is out of sight", emptyList<String>(), asked)
        turns(false)
        onScreen.value = true
        isHeard()
        assertEquals("and the internet has gone again", emptyList<String>(), asked)
        onScreen.value = false
        turns(true)
        assertEquals(emptyList<String>(), asked)
        onScreen.value = true
        isHeard()
        assertEquals(listOf("developer.apple.clm"), asked)
    }

    @Test fun whoeverGoesOnInThatTimeIsNotBroughtBack() = run {
        isOnline = false
        onScreen.value = false
        val case = Case(this, "https://developer.apple.clm/")
        case.fails()
        case.settles()
        turns(true)
        case.state.value = PageState("https://b.com/", isLoading = true)
        isHeard()
        onScreen.value = true
        isHeard()
        assertEquals(emptyList<String>(), asked)
    }

    /** Where the typed address led is not what was typed. */
    @Test fun anotherPagesErrorIsNotAskedForAgain() = run {
        isOnline = false
        val case = Case(this, "https://developer.apple.clm/")
        case.fails(case.failure.copy(address = "https://redirected.clm/", reason = LoadFailure.Offline))
        case.settles()
        turns(true)
        assertEquals(emptyList<String>(), asked)
    }

    /** It failed for want of a network, and there is one by now: that is no return, and must not go round and round. */
    @Test fun anErrorThatComesWithTheInternetThereIsNotAskedForAgain() = run {
        val case = Case(this, "https://developer.apple.clm/")
        case.fails(case.failure.copy(reason = LoadFailure.Offline))
        turns(true)
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun aTabThatHasGoneIsForgotten() = run {
        val case = Case(this, "https://xqzvw.com/")
        case.corrections.forget(tab)
        case.fails()
        assertEquals(emptyList<String>(), said)
        assertNull(case.shown())
    }
}
