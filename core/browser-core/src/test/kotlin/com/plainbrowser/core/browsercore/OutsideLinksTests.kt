package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.OutsideLinks.Action
import com.plainbrowser.core.browsercore.OutsideLinks.Kind
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OutsideLinksTests {
    private val intent = "intent://scan/#Intent;scheme=zxing;package=com.a;S.browser_fallback_url=https%3A%2F%2Fa.com%2Fx%3Fb%3D1;end"
    private fun action(address: String, tapped: Boolean = false, real: Boolean = false, main: Boolean = true) = OutsideLinks.action(address, tapped || real, real, main)

    @Test fun eachSchemeHasItsKind() {
        val kinds = mapOf(
            Kind.Web to listOf("https://a.com", "HTTP://a.com"),
            Kind.InPage to listOf("about:blank", "blob:https://a.com/1", "data:text/html,a", "no-scheme", ""),
            Kind.Direct to listOf("mailto:a@b.c", "TEL:123", "sms:1", "smsto:1"),
            Kind.Intent to listOf(intent, "INTENT:#Intent;end"),
            Kind.Own to listOf("plainbrowser://tabs", "plainbrowser.dev://tabs"),
            Kind.Other to listOf("market://details?id=a", "plainbrowserx://tabs", "whatsapp://send", "android-app://a/b"),
        )
        for ((kind, addresses) in kinds) for (address in addresses) assertEquals(kind, OutsideLinks.kind(address), address)
    }

    @Test fun onlyATapOpensMailAtOnce() {
        assertEquals(Action.Open, action("mailto:a@b.c", real = true))
        assertEquals(Action.Ask(null), action("mailto:a@b.c", tapped = true), "a service that reads aloud: asked")
        assertEquals(Action.Ask(null), action("mailto:a@b.c"))
    }

    @Test fun anotherAppIsAlwaysAskedAbout() {
        for (real in listOf(true, false)) assertEquals(Action.Ask(null), action("market://a", real = real))
    }

    @Test fun aFrameAsksForNothingWithoutATap() {
        for (address in listOf("mailto:a@b.c", "market://a", intent, "plainbrowser://tabs")) assertEquals(Action.Ignore, action(address, main = false), address)
        assertEquals(Action.Ask(null), action("market://a", tapped = true, main = false))
    }

    @Test fun plainsOwnLinksNeedATap() {
        assertEquals(Action.Own, action("plainbrowser://tabs", real = true))
        assertEquals(Action.Ignore, action("plainbrowser://tabs", tapped = true))
    }

    @Test fun anIntentBringsItsPageOnlyWithATap() {
        assertEquals(Action.Ask("https://a.com/x?b=1"), action(intent, real = true))
        assertEquals(Action.Ask(null), action(intent))
    }

    @Test fun onlyAWebPageIsAFallback() {
        fun of(value: String) = OutsideLinks.fallback("intent:#Intent;S.browser_fallback_url=$value;end")
        assertEquals("http://a.com", of("http://a.com"))
        for (bad in listOf("javascript%3Aalert(1)", "intent%3A%23Intent%3Bend", "file%3A%2F%2F%2Fx", "https%3A%2F%2F", "%zz", "")) assertNull(of(bad), bad)
        assertNull(OutsideLinks.fallback("intent:S.browser_fallback_url=https://a.com;end"), "no part behind the #")
        assertNull(OutsideLinks.fallback("https://a.com/#S.browser_fallback_url=https://b.com"))
    }

    @Test fun aLinkToTheWebIsNoneOfThese() = assertEquals(Action.Ignore, action("https://a.com", real = true))
}

class OutsideGateTests {
    private val time = TestTimeSource()
    private val gate = OutsideGate(time)
    private val asked = RateLimiter(FixedChoices.externalAppLimit, FixedChoices.externalAppWindow, time)
    private fun mayAsk(isTapped: Boolean) = gate.mayAsk(isTapped, asked)

    @Test fun aTapCountsForASecondAndOnce() {
        assertFalse(gate.isRealTap)
        gate.tapped()
        time += FixedChoices.tapWindow
        assertTrue(gate.isRealTap)
        time += 1.milliseconds
        assertFalse(gate.isRealTap)
        gate.tapped()
        gate.spend()
        assertFalse(gate.isRealTap)
    }

    @Test fun aTapThatIsHandedOnKeepsItsTimeAndIsOne() {
        val other = OutsideGate(time)
        gate.tapped()
        time += FixedChoices.tapWindow
        gate.handOn(other)
        assertFalse(gate.isRealTap)
        assertTrue(other.isRealTap)
        time += 1.milliseconds
        assertFalse(other.isRealTap)
    }

    @Test fun afterANoOnlyATapAsksUntilThePersonGoesOn() {
        gate.declined()
        assertFalse(mayAsk(isTapped = false))
        assertTrue(mayAsk(isTapped = true))
        gate.wentOn()
        assertTrue(mayAsk(isTapped = false))
    }

    @Test fun twoQuestionsInTenSeconds() {
        repeat(FixedChoices.externalAppLimit) { assertTrue(mayAsk(isTapped = true)) }
        time += FixedChoices.externalAppWindow - 1.milliseconds
        assertFalse(mayAsk(isTapped = true))
        time += 1.milliseconds
        assertTrue(mayAsk(isTapped = true))
    }

    @Test fun aRefusedQuestionIsNotCounted() {
        gate.declined()
        repeat(5) { mayAsk(isTapped = false) }
        assertTrue(mayAsk(isTapped = true))
    }

    @Test fun aFailureIsToldOnceForAPage() {
        assertTrue(gate.tellsFailure())
        assertFalse(gate.tellsFailure())
        gate.committed()
        assertTrue(gate.tellsFailure())
    }
}
