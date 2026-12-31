package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The rules in the app are the pinned iPhone's, line for line, and a lookup finds each of them. */
class PublicSuffixListTests {
    private val pinned = pinnedSuffixes()

    @Test fun theRulesAreThePinnedOnes() {
        assertEquals(10_563, pinned.size)
        assertEquals(pinned, PublicSuffixRules.parts.flatMap { it.lines() })
        assertEquals(pinned.sorted(), pinned)
    }

    /** So the pill never looks for a name in an address of numbers ([HostDisplay]). */
    @Test fun noRuleEndsInANumber() {
        for (rule in pinned) expect(!rule.substringAfterLast('.').matches(Regex("[0-9]+|0x[0-9a-f]*")), rule)
    }

    @Test fun everyRuleIsFound() {
        for (rule in pinned) expect(PublicSuffixList.contains(rule), rule)
    }

    @Test fun nothingElseIsFound() {
        val rules = pinned.toHashSet()
        for (rule in pinned) {
            for (other in listOf("$rule.", ".$rule", "${rule}a", rule.dropLast(1), rule.drop(1), "$rule\n", "\n$rule", rule.uppercase())) {
                assertEquals(other in rules, PublicSuffixList.contains(other), other)
            }
        }
        for (other in listOf("", "\n", "!", "*", "*.", "zzzz", "~", "com\norg")) expect(!PublicSuffixList.contains(other), other)
    }
}
