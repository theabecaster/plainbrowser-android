package com.plainbrowser.app

import com.plainbrowser.app.BrowserActivity.Asked
import com.plainbrowser.platform.android.AccessState
import com.plainbrowser.ui.shell.DictationDoor
import com.plainbrowser.ui.shell.DictationDoor.Verdict
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Test

class DictationAskTests {
    private val said = mutableListOf<Any>()

    private fun question(isWanted: Boolean = true) = object : DictationDoor.Question {
        override fun mayCome() = isWanted.also { said += "asks" }
        override fun isOver() { said += "over" }
    }

    private fun tap(before: AccessState, how: Asked = Asked.Nobody, after: AccessState = AccessState.DENIED, isWanted: Boolean = true): List<Any> {
        said.clear()
        DictationAsk(CoroutineScope(Dispatchers.Unconfined), { before }, { how.also { said += "asked" } }, { wasShown -> after.also { said += "seen $wasShown" } })
            .mayListen(question(isWanted)) { said += it }
        return said.toList()
    }

    @Test fun whatIsSettledAsksNobody() {
        assertEquals(listOf(Verdict.Allowed), tap(AccessState.ALLOWED))
        assertEquals(listOf(Verdict.Restricted), tap(AccessState.BLOCKED_BY_POLICY))
    }

    @Test fun theFirstTapAsks() {
        assertEquals(listOf("asks", "asked", "over", "seen true", Verdict.Allowed), tap(AccessState.NEVER_ASKED, Asked.Shown, AccessState.ALLOWED))
        assertEquals("a no just given", Verdict.Refused, tap(AccessState.NEVER_ASKED, Asked.Shown, AccessState.DENIED).last())
        assertEquals("the last one too", Verdict.Refused, tap(AccessState.DENIED, Asked.Shown, AccessState.DENIED_FOR_GOOD).last())
    }

    /** The person may have put "ask every time" back, and Android does not say so. */
    @Test fun aNoForGoodIsAskedAgainAndSaidWhereAndroidAnswersByItself() {
        assertEquals(listOf("asks", "asked", "over", "seen false", Verdict.Off), tap(AccessState.DENIED_FOR_GOOD, Asked.Unseen, AccessState.DENIED_FOR_GOOD))
        assertEquals(Verdict.Allowed, tap(AccessState.DENIED_FOR_GOOD, Asked.Shown, AccessState.ALLOWED).last())
        assertEquals(Verdict.Restricted, tap(AccessState.DENIED, Asked.Unseen, AccessState.BLOCKED_BY_POLICY).last())
    }

    @Test fun aTapThatIsOverBringsNoQuestion() = assertEquals(listOf<Any>("asks"), tap(AccessState.NEVER_ASKED, Asked.Shown, AccessState.ALLOWED, isWanted = false))

    /** The next window gets Android's answer, and a site asks for the same microphone. */
    @Test fun anAnswerIsNotedThoughItsWindowHasGone() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val how = CompletableDeferred<Asked>()
        DictationAsk(scope, { AccessState.NEVER_ASKED }, { how.await() }, { wasShown -> AccessState.ALLOWED.also { said += "seen $wasShown" } }).mayListen(question()) { said += it }
        scope.cancel()
        val _ = how.complete(Asked.Shown)
        assertEquals("and nobody listens for it", listOf<Any>("asks", "over", "seen true"), said)
    }

    @Test fun aPageAsksAlready() = assertEquals(listOf("asks", "asked", "over", Verdict.Unavailable), tap(AccessState.NEVER_ASKED, Asked.Nobody))
}
