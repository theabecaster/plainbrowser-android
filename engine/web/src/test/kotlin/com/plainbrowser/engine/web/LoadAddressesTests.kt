package com.plainbrowser.engine.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LoadAddressesTests {
    private val loads = LoadAddresses()
    private fun has(vararg addresses: String) = assertEquals(addresses.toList(), loads.all)
    private fun goes(address: String) {
        loads.began(address)
        loads.requested(address)
    }

    @Test fun theEndOfAnOlderLoadForgetsNothingOfTheNext() {
        goes(OLD)
        goes(CLEAR)
        loads.ended(OLD)
        has(CLEAR)
        loads.sentOn(SECURE)
        has(CLEAR, SECURE)
        loads.ended(SECURE)
        has()
    }

    @Test fun ofTwoAtOneAddressTheOlderEnds() {
        goes(CLEAR)
        goes(CLEAR)
        loads.sentOn(SECURE)
        loads.ended(CLEAR)
        has(CLEAR, SECURE)
    }

    /** The first never asked for its page. */
    @Test fun aRequestIsThatOfItsLoad() {
        loads.began(CLEAR)
        loads.began(CLEAR)
        loads.requested(CLEAR)
        loads.requested(CLEAR)
        has(CLEAR, CLEAR)
    }

    /** A form, and the engine tells of its redirect alone. */
    @Test fun aLoadThatNobodyToldOf() {
        loads.requested(CLEAR)
        loads.sentOn(SECURE)
        has(CLEAR, SECURE)
        loads.requested(CLEAR)
        has(CLEAR, SECURE, CLEAR)
        loads.ended(SECURE)
        has(CLEAR)
    }

    @Test fun anEndThatBelongsToNoneForgetsNothing() {
        goes(CLEAR)
        loads.ended(OLD)
        has(CLEAR)
    }

    @Test fun whatNeverCameToAnEndGoesWithTheNextThatDoes() {
        goes(CLEAR)
        goes(OLD)
        goes(SECURE)
        loads.ended(OLD)
        has(SECURE)
    }

    @Test fun thePlaceInAPageIsNotAskedFor() {
        loads.began("$CLEAR#here")
        loads.requested(CLEAR)
        has(CLEAR)
        loads.ended("$CLEAR#here")
        has()
    }

    private companion object {
        const val OLD = "https://a.example/old"
        const val CLEAR = "http://b.example/hop"
        const val SECURE = "https://c.example/private"
    }
}
