package com.plainbrowser.testing.phone

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue

/**
 * Whether the display gets its frames in time. An emulator loses many for a while after its start, and a motion measured then says nothing about the app.
 * It is steady after [RUN] frames in a row with no more than [LONGEST] from one to the next, which a display of 60 Hz and any faster one can hold.
 */
class SteadyFrames {
    private var last: Long? = null
    private var inTime = 0
    private var frames = 0
    private var best = 0
    private var longest = 0L

    /** @param time of the frame, in nanoseconds
     *  @return true once it is steady */
    fun add(time: Long): Boolean {
        last?.let {
            frames++
            longest = maxOf(longest, time - it)
            if (time - it <= LONGEST) inTime++ else inTime = 0
            best = maxOf(best, inTime)
        }
        last = time
        return inTime >= RUN
    }

    val says get() = "$frames frames, at most $best of $RUN in a row in time, the longest wait ${longest / 1_000_000} ms"

    companion object {
        const val RUN = 60
        const val LONGEST = 25_000_000L
        private const val LIMIT_SECONDS = 30L

        /**
         * Measures a motion on a steady display. A run that was held up and says nothing is made again, and the third one skips the case; on a phone that fails.
         *
         * @param run fails at a fault, and is false when the machine was too busy to tell
         */
        fun judge(isEmulator: Boolean = PhoneSettings.isEmulator, run: () -> Boolean) {
            repeat(MovingFrames.TRIES) {
                await()
                if (run()) return
            }
            val says = "the machine was too busy ${MovingFrames.TRIES} times"
            if (!isEmulator) throw AssertionError(says)
            assumeTrue(says, false)
        }

        /** Before a case that measures a motion. Not from the main thread. */
        fun await() {
            val steady = CountDownLatch(1)
            val seen = SteadyFrames()
            var isOver = false
            val main = Handler(Looper.getMainLooper())
            val look = object : Choreographer.FrameCallback {
                override fun doFrame(time: Long) {
                    if (isOver) return
                    if (seen.add(time)) steady.countDown() else Choreographer.getInstance().postFrameCallback(this)
                }
            }
            main.post { Choreographer.getInstance().postFrameCallback(look) }
            if (steady.await(LIMIT_SECONDS, TimeUnit.SECONDS)) return
            val said = arrayOf("the main thread does not answer")
            val told = CountDownLatch(1)
            main.post { isOver = true; said[0] = seen.says; told.countDown() }
            told.await(5, TimeUnit.SECONDS)
            throw AssertionError("the display is not steady after $LIMIT_SECONDS s: ${said[0]}")
        }
    }
}
