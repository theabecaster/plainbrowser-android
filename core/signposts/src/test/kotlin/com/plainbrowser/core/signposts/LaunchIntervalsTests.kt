package com.plainbrowser.core.signposts

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class LaunchIntervalsTests {
    private val said = mutableListOf<String>()
    private val launch = LaunchIntervals()

    @BeforeEach fun record() = Signposter.install(object : SignpostSink {
        override val isRecording get() = true
        override fun begin(name: String, cookie: Int) { said += "begin $name" }
        override fun end(name: String, cookie: Int, detail: String?) { said += "end $name" + detail?.let { " $it" }.orEmpty() }
        override fun event(name: String, detail: String?) = Unit
    })

    @AfterEach fun stop() = Signposter.install(SignpostSink.None)

    private val begun = listOf("begin launch.firstFrame", "begin launch")

    @Test fun bothBeginTogetherAndEndApart() {
        launch.begin()
        launch.firstFrame()
        launch.ready(LaunchLabel.search)
        assertEquals(begun + listOf("end launch.firstFrame", "end launch search"), said)
    }

    /** The field has the focus before anything is drawn. */
    @Test fun theScreenMayBeReadyBeforeItsFirstFrame() {
        launch.begin()
        launch.ready(LaunchLabel.lastTab)
        launch.firstFrame()
        assertEquals(begun + listOf("end launch lastTab", "end launch.firstFrame"), said)
    }

    @Test fun aSecondWindowEndsNothing() {
        launch.begin()
        repeat(2) { launch.firstFrame(); launch.ready(LaunchLabel.searchOverLastTab) }
        assertEquals(begun + listOf("end launch.firstFrame", "end launch searchOverLastTab"), said)
    }

    @Test fun aStartWithoutAWindowEndsNeitherAlsoWhenAWindowComesLater() {
        launch.begin()
        launch.withoutWindow()
        launch.firstFrame()
        launch.ready(LaunchLabel.search)
        assertEquals(begun, said)
    }

    /** A push that comes to a running app finds a launch that has ended, or one that is a window's. */
    @Test fun aPushDuringTheLaunchOfAWindowTakesNothingAway() {
        launch.begin()
        launch.windowComes()
        launch.withoutWindow()
        launch.firstFrame()
        launch.ready(LaunchLabel.reference)
        assertEquals(begun + listOf("end launch.firstFrame", "end launch reference"), said)
    }
}
