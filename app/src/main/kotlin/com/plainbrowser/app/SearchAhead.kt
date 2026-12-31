package com.plainbrowser.app

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.TestIsolation
import java.io.File
import java.io.IOException
import kotlin.time.Duration

/**
 * When the search's drawings are made ahead of its first opening ([com.plainbrowser.ui.shell.SearchDrawings]): one piece after the other, and each only in a
 * window that has been quiet for [FixedChoices.searchAheadQuiet]. A finger, a key and a page that loads begin that time anew; what a piece has given to the
 * drawing thread already cannot be taken back.
 *
 * @param isBusy asked right before each piece, for what tells nobody when it ends
 * @param draw draws one piece and says once it is drawn whether it was
 */
internal class SearchAhead(private val line: Line, private val pieces: Int, private val isBusy: () -> Boolean, private val draw: (Int, (Boolean) -> Unit) -> Unit, private val made: () -> Unit) {
    /** The main thread's. */
    interface Line {
        /** Takes the place of what waits. */
        fun later(after: Duration, act: () -> Unit)
        /** Once the thread has nothing else to do. */
        fun idle(act: () -> Unit)
        fun cancel()
    }

    private var next = 0
    private var isLoading = false
    private var isSeen = true
    private var isDrawing = false
    /** Counts what ends a wait: an idle moment that was asked for before is not the one meant. */
    private var turn = 0

    /** A finger or a key, or the window's first frame. */
    fun disturbed() = wait(FixedChoices.searchAheadQuiet)

    fun loads(now: Boolean) {
        if (now == isLoading) return
        isLoading = now
        disturbed()
    }

    fun seen(now: Boolean) {
        isSeen = now
        disturbed()
    }

    private fun wait(time: Duration) {
        turn += 1
        // What waits holds its window.
        if (isLoading || !isSeen) return line.cancel()
        val mine = turn
        line.later(time) { line.idle { if (mine == turn) go() } }
    }

    private fun go() {
        // A touch during the last piece begins one wait more.
        if (next == pieces) return
        if (isDrawing || isBusy()) return disturbed()
        val mine = turn
        isDrawing = true
        draw(next) { isDrawn ->
            isDrawing = false
            if (!isDrawn) {
                next = pieces
                return@draw
            }
            next += 1
            if (next == pieces) made() else if (mine == turn) wait(FixedChoices.searchAheadPause)
        }
    }
}

/** The thread of a window. */
internal class MainLine : SearchAhead.Line {
    private val handler = Handler(Looper.getMainLooper())
    override fun later(after: Duration, act: () -> Unit) {
        cancel()
        handler.postDelayed(act, after.inWholeMilliseconds)
    }
    override fun idle(act: () -> Unit) = Looper.myQueue().addIdleHandler { false.also { act() } }
    override fun cancel() = handler.removeCallbacksAndMessages(null)
}

/**
 * Says that the search's drawings were made. It lies beside Android's own store of what came of them, so what empties one empties the other: an install and
 * "Clear cache". Android empties its store by itself with another graphics driver, which mostly comes with another build of Android. Not on the main thread.
 */
internal class DrawnAheadNote(private val name: String, private val folder: () -> File, private val build: () -> String) {
    /** A test has its own, which its next launch finds: it neither reads nor writes what the person's app knows. */
    constructor(context: Context) : this(
        if (TestIsolation.isActive) "search-drawings-of-a-test" else "search-drawings", { context.createDeviceProtectedStorageContext().cacheDir },
        { "${Build.FINGERPRINT} ${context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime}" },
    )

    /** Android frees space file by file, so its store may be gone alone. Read as a process starts: Android writes a new one only seconds later. */
    fun isThere() = try { folder().list().orEmpty().any { "shaders_cache" in it } && File(folder(), name).readText() == build() } catch (_: IOException) { false }

    /** Without it they are made once more in the next process, and nothing else is lost. */
    fun write() = try { File(folder(), name).writeText(build()) } catch (_: IOException) { }
}
