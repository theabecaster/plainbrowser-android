package com.plainbrowser.core.browsercore

import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test

/**
 * The post viewer's rules (iPhone: docs/research/post-viewing.md): the viewer's phases, "Open as Tab", the page kept warm after a close, and
 * the swipe down. The two tests of what a card opens (framedPlatformsOpenTheirEmbedAndOthersTheirPage, onlyWebAddressesOpen) need the links to
 * posts and come with them (docs/plan/01, C1.5).
 */
class PostViewerTests {
    private val now = 9.hours
    private val reel = PostViewerKey(message = newID(), url = "https://www.instagram.com/reel/DDmBy_zRria/")
    private val article = PostViewerKey(message = newID(), url = "https://example.com/a")

    /** The reel opened, shown and closed at [now]: its page is warm. */
    private fun closedOnce(): PostViewerState {
        val state = PostViewerState()
        state.open(reel, now)
        state.openEnded(landed = true)
        state.beginClose()
        state.closeEnded(closed = true, now)
        return state
    }

    @Test fun placementFollowsWhereMessagesIs() {
        expect(PostViewerPlacement.of(messagesInSidePane = false) == PostViewerPlacement.OverMessages)
        expect(PostViewerPlacement.of(messagesInSidePane = true) == PostViewerPlacement.PageArea)
    }

    @Test fun openShowCloseKeepsThePageWarm() {
        val state = PostViewerState()
        expect(state.open(reel, now) == PostViewerOpen.Load(dropsWarm = false))
        expect(state.phase == PostViewerPhase.Opening)
        // Nothing else opens, closes or becomes a tab while the zoom runs.
        expect(state.open(article, now) == PostViewerOpen.Refused)
        expect(!state.beginClose())
        expect(!state.promote())
        state.openEnded(landed = true)
        expect(state.phase == PostViewerPhase.Shown)
        expect(state.shown == reel)
        expect(state.beginClose())
        expect(state.phase == PostViewerPhase.Closing)
        expect(!state.promote())
        state.closeEnded(closed = true, now)
        expect(state.phase == PostViewerPhase.Closed)
        expect(state.shown == null)
        expect(state.warm == reel)
        expect(state.warmUntil == now + 1.minutes)
    }

    @Test fun theSameCardWithinTheMinuteReusesItsPage() {
        val state = closedOnce()
        expect(state.open(reel, now + 59.seconds) == PostViewerOpen.ReuseWarm)
        expect(state.warm == null)
        expect(state.shown == reel)
    }

    @Test fun theWarmPageExpiresAndAnotherCardDropsIt() {
        val expired = closedOnce()
        expect(!expired.expire(now + 59_900.milliseconds))
        expect(expired.expire(now + 60.seconds))
        expect(expired.warm == null)
        expect(!expired.expire(now + 61.seconds))
        // Past its time, the same card loads again, and the page that waited is released (its
        // expiry may not have run yet).
        expect(closedOnce().open(reel, now + 61.seconds) == PostViewerOpen.Load(dropsWarm = true))
        // Another card takes the warm page's place.
        val state = closedOnce()
        expect(state.open(article, now + 5.seconds) == PostViewerOpen.Load(dropsWarm = true))
        expect(state.warm == null)
    }

    @Test fun memoryPressureDropsOnlyTheWarmPage() {
        expect(!PostViewerState().dropWarm())
        val state = closedOnce()
        state.open(article, now)
        state.openEnded(landed = true)
        expect(!state.dropWarm())
        expect(state.shown == article)
        state.beginClose()
        state.closeEnded(closed = true, now)
        expect(state.dropWarm())
        expect(state.warm == null && state.warmUntil == null)
    }

    @Test fun openAsTabLetsGoOfThePageAndKeepsNothingWarm() {
        val state = PostViewerState()
        state.open(reel, now)
        expect(!state.mayPromote)
        state.openEnded(landed = true)
        expect(state.mayPromote)
        expect(state.promote())
        expect(state.phase == PostViewerPhase.Closed)
        expect(state.shown == null)
        // The page is a tab's now: it is not the viewer's to reuse.
        expect(state.warm == null)
        expect(state.open(reel, now) == PostViewerOpen.Load(dropsWarm = false))
    }

    @Test fun aSwipeLetGoShortReturnsToTheViewer() {
        val state = PostViewerState()
        state.open(reel, now)
        state.openEnded(landed = true)
        state.beginClose()
        state.closeEnded(closed = false, now)
        expect(state.phase == PostViewerPhase.Shown)
        expect(state.shown == reel)
        expect(state.warm == null)
    }

    @Test fun anOpenTurnedBackKeepsNothing() {
        val state = PostViewerState()
        state.open(reel, now)
        state.openEnded(landed = false)
        expect(state.phase == PostViewerPhase.Closed)
        expect(state.shown == null && state.warm == null)
    }

    /** Ours: iOS refuses it too, with no test of its own. */
    @Test fun nothingOpensWhileItCloses() {
        val state = PostViewerState()
        state.open(reel, now)
        state.openEnded(landed = true)
        state.beginClose()
        for (key in listOf(reel, article)) expect(state.open(key, now) == PostViewerOpen.Refused && state.shown == reel)
        expect(state.phase == PostViewerPhase.Closing)
    }

    @Test fun besideTheChatAnotherCardReplacesTheShownPost() {
        val state = PostViewerState()
        state.open(reel, now)
        state.openEnded(landed = true)
        expect(state.open(reel, now) == PostViewerOpen.Refused)
        expect(state.open(article, now) == PostViewerOpen.Replace)
        expect(state.shown == article)
        expect(state.phase == PostViewerPhase.Opening)
    }

    @Test fun aPageThatGoesByItselfClosesTheViewer() {
        val state = PostViewerState()
        state.open(reel, now)
        state.openEnded(landed = true)
        state.dropShown()
        expect(state.phase == PostViewerPhase.Closed)
        expect(state.shown == null && state.warm == null)
    }

    @Test fun swipeDownFollowsTheFingerAndCommitsByDistanceOrFlick() {
        expect(PostViewerSwipe.progress(translation = 0.0, height = 800.0) == 0.0)
        expect(PostViewerSwipe.progress(translation = -50.0, height = 800.0) == 0.0)
        expect(PostViewerSwipe.progress(translation = 200.0, height = 800.0) == 0.5)
        expect(PostViewerSwipe.progress(translation = 900.0, height = 800.0) == 1.0)
        expect(PostViewerSwipe.progress(translation = 100.0, height = 0.0) == 0.0)
        expect(!PostViewerSwipe.closes(progress = 0.2, velocity = 0.0))
        expect(PostViewerSwipe.closes(progress = 0.4, velocity = 0.0))
        expect(PostViewerSwipe.closes(progress = 0.05, velocity = 601.0))
        // A flick back up keeps it open, however far it had come.
        expect(!PostViewerSwipe.closes(progress = 0.9, velocity = -601.0))
    }

    @Test fun nothingLoadsBeforeTheTap() {
        expect(!FixedChoices.postViewerLoadsBeforeTap)
    }
}
