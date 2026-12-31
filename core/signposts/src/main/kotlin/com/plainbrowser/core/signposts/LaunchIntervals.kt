package com.plainbrowser.core.signposts

/** What the first screen of a launch was, as the trace says it: the iPhone's names of `OpeningScreen`, and its reference screen. */
@Suppress("EnumEntryName") enum class LaunchLabel { search, lastTab, searchOverLastTab, reference }

/** The app, for a window that has nothing else of it. */
interface HasLaunch { val launch: LaunchIntervals }

/**
 * The two times of a launch (docs/plan/01, 2.3), once in a process. Both begin with Plain's first line. [Signposts.launchFirstFrame] ends when the first frame
 * is on its way to the screen, [Signposts.launch] when the first screen is ready for the person. Main thread.
 */
class LaunchIntervals {
    private var firstFrame = Interval.None
    private var launch = Interval.None
    private var isWindows = false
    private var hasFrame = false
    private var isReady = false

    fun begin() {
        firstFrame = Signposter.begin(Signposts.launchFirstFrame)
        launch = Signposter.begin(Signposts.launch)
    }

    /** The first thing the process does is a window. */
    fun windowComes() { isWindows = true }

    /** A push, a worker or a widget started the process: a window that opens in it later is no launch. */
    fun withoutWindow() {
        if (isWindows) return
        hasFrame = true
        isReady = true
    }

    fun firstFrame() {
        if (hasFrame) return
        hasFrame = true
        Signposter.end(Signposts.launchFirstFrame, firstFrame)
    }

    fun ready(label: LaunchLabel) {
        if (isReady) return
        isReady = true
        Signposter.end(Signposts.launch, launch, label)
    }
}
