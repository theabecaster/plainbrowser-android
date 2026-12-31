package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

class RecentsPictureTests {
    private val told = mutableListOf<Boolean>()
    private val waiting = ArrayDeque<() -> Unit>()
    private val picture = RecentsPicture(told::add) { waiting += it }

    private fun frame() { while (waiting.isNotEmpty()) waiting.removeFirst()() }

    /** Android may still have the word of a private Activity that this one replaced. */
    @Test fun anOrdinaryWindowSaysSoOnce() {
        picture.shows(isPrivate = false)
        expect(told.isEmpty())
        frame()
        picture.shows(isPrivate = false)
        frame()
        expect(told == listOf(true))
    }

    @Test fun aPrivateScreenIsNeverPictured() {
        picture.shows(isPrivate = true)
        expect(told == listOf(false), "before it is drawn")
        frame()
        expect(told == listOf(false))
    }

    /** Until its first frame a picture would show the private screen. */
    @Test fun theOrdinaryScreenIsPicturedOnceItIsDrawn() {
        picture.shows(isPrivate = true)
        picture.shows(isPrivate = false)
        expect(told == listOf(false))
        frame()
        expect(told == listOf(false, true))
    }

    /** The frame that comes is no longer that of the screen that waited for it. */
    @Test fun aPrivateScreenThatComesFirstStaysHidden() {
        picture.shows(isPrivate = true)
        picture.shows(isPrivate = false)
        picture.shows(isPrivate = true)
        frame()
        expect(true !in told, "$told")
        picture.shows(isPrivate = false)
        frame()
        expect(told.last())
    }

    /** Made anew before it was drawn, for a change of language: the next one waits for a frame of its own. */
    @Test fun ofTwoOrdinaryScreensTheLastCounts() {
        picture.shows(isPrivate = true)
        picture.shows(isPrivate = false)
        val first = waiting.removeFirst()
        picture.shows(isPrivate = false)
        first()
        expect(true !in told)
        frame()
        expect(told.count { it } == 1)
    }
}
