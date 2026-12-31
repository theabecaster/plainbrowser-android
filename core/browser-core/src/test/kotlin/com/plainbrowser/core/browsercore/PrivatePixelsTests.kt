package com.plainbrowser.core.browsercore

import com.plainbrowser.core.browsercore.PrivatePixels.Owner
import com.plainbrowser.core.browsercore.PrivatePixels.Source
import org.junit.jupiter.api.Test

/** When the system may take the window's picture for Recents (docs/plan/03, 2.7 item 1). */
class PrivatePixelsTests {
    private val calls = mutableListOf<Boolean>()
    private val pixels = PrivatePixels { calls += it }
    private val mode = Owner(Source.PrivateMode)
    private val fold = Owner(Source.FoldPicture)

    @Test fun thePictureIsOffBeforeTheFirstPrivateFrame() {
        for (source in Source.entries) {
            val calls = mutableListOf<Boolean>()
            val pixels = PrivatePixels { calls += it }
            expect(pixels.isPictureEnabled && calls.isEmpty())
            pixels.join(Owner(source))
            expect(calls == listOf(false) && !pixels.isPictureEnabled, "$source")
        }
    }

    @Test fun itIsBackAfterTwoWholeFrames() {
        pixels.join(mode)
        expect(!pixels.frameCommitted(), "a private frame says nothing")
        expect(pixels.leave(mode))
        expect(calls == listOf(false))
        expect(pixels.frameCommitted(), "the first may not be on screen yet")
        expect(calls == listOf(false))
        expect(!pixels.frameCommitted())
        expect(calls == listOf(false, true) && pixels.isPictureEnabled)
        expect(!pixels.frameCommitted() && calls.size == 2, "told once")
    }

    /** The fold out: the mode ends, its picture still moves, then the bars change. */
    @Test fun theLastOneToLeaveCounts() {
        val bars = Owner(Source.HeldBars)
        for (owner in listOf(mode, fold, bars)) pixels.join(owner)
        expect(calls == listOf(false))
        expect(!pixels.leave(mode) && !pixels.leave(fold))
        pixels.frameCommitted()
        pixels.frameCommitted()
        expect(!pixels.isPictureEnabled)
        expect(pixels.leave(bars))
        pixels.frameCommitted()
        pixels.frameCommitted()
        expect(pixels.isPictureEnabled)
    }

    @Test fun aJoinInBetweenStartsOver() {
        pixels.join(mode)
        pixels.leave(mode)
        pixels.frameCommitted()
        val toast = Owner(Source.Toast)
        pixels.join(toast)
        expect(!pixels.frameCommitted() && !pixels.frameCommitted() && !pixels.isPictureEnabled)
        pixels.leave(toast)
        expect(pixels.frameCommitted() && !pixels.isPictureEnabled, "two whole frames again")
        pixels.frameCommitted()
        expect(calls == listOf(false, true))
    }

    /** Home in the middle of the fold: the ban stays while the window is away, and goes on return by the same rule. */
    @Test fun itNeverComesBackWhileTheWindowIsAway() {
        pixels.join(fold)
        expect(!pixels.windowIsInFront(false))
        expect(!pixels.leave(fold), "no frame is asked for")
        expect(!pixels.frameCommitted() && !pixels.frameCommitted() && !pixels.isPictureEnabled)
        expect(pixels.windowIsInFront(true))
        expect(pixels.frameCommitted() && !pixels.isPictureEnabled)
        pixels.frameCommitted()
        expect(pixels.isPictureEnabled)
    }

    @Test fun aHalfCountedLiftStartsOverOnReturn() {
        val crossfade = Owner(Source.Crossfade)
        pixels.join(crossfade)
        pixels.leave(crossfade)
        pixels.frameCommitted()
        pixels.windowIsInFront(false)
        expect(!pixels.frameCommitted() && !pixels.isPictureEnabled)
        pixels.windowIsInFront(true)
        expect(pixels.frameCommitted() && !pixels.isPictureEnabled)
        expect(!pixels.frameCommitted() && pixels.isPictureEnabled)
    }

    @Test fun aReturnAsksForNothingWhereNothingIsToLift() {
        pixels.windowIsInFront(false)
        expect(!pixels.windowIsInFront(true) && calls.isEmpty())
        pixels.join(mode)
        pixels.windowIsInFront(false)
        expect(!pixels.windowIsInFront(true) && !pixels.isPictureEnabled, "still private")
    }

    /** One sticker leaves while the next one is there: the picture stays off until the last of them is gone. */
    @Test fun twoOfOneKindAreTwoOwners() {
        for (source in Source.entries) {
            val pixels = PrivatePixels { }
            val leaving = Owner(source)
            val coming = Owner(source)
            pixels.join(leaving)
            pixels.join(coming)
            expect(!pixels.leave(leaving), "$source")
            repeat(2) { expect(!pixels.frameCommitted() && !pixels.isPictureEnabled, "$source") }
            expect(!pixels.leave(leaving) && !pixels.isPictureEnabled, "it left already")
            expect(pixels.leave(coming))
            repeat(2) { pixels.frameCommitted() }
            expect(pixels.isPictureEnabled)
        }
    }

    @Test fun leavingWithoutHavingJoinedDoesNothing() {
        pixels.join(mode)
        expect(!pixels.leave(Owner(Source.PrivateMode)), "another one of its kind")
        pixels.frameCommitted()
        pixels.frameCommitted()
        expect(calls == listOf(false))
        pixels.join(mode)
        expect(pixels.leave(mode), "the same one twice is one")
    }
}
