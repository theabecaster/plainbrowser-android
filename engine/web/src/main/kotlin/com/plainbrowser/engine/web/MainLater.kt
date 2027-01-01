package com.plainbrowser.engine.web

import android.os.Handler
import android.os.Looper
import android.os.MessageQueue
import android.view.Choreographer
import kotlin.time.Duration

/** [Later] by the main thread's own clock and frames. Main thread, and [after] any. */
class MainLater : Later {
    private val main = Handler(Looper.getMainLooper())

    override fun after(wait: Duration, act: () -> Unit): Later.Cancel {
        val run = Runnable(act)
        main.postDelayed(run, wait.inWholeMilliseconds)
        return Later.Cancel { main.removeCallbacks(run) }
    }

    override fun afterFrame(act: () -> Unit): Later.Cancel {
        // The callback runs before the frame is laid out and drawn, all in one message. What it posts comes after that.
        val run = Runnable(act)
        val frame = Choreographer.FrameCallback { main.post(run) }
        Choreographer.getInstance().postFrameCallback(frame)
        return Later.Cancel {
            Choreographer.getInstance().removeFrameCallback(frame)
            main.removeCallbacks(run)
        }
    }

    override fun whenIdle(act: () -> Unit): Later.Cancel {
        val queue = Looper.myQueue()
        val once = MessageQueue.IdleHandler { false.also { act() } }
        queue.addIdleHandler(once)
        return Later.Cancel { queue.removeIdleHandler(once) }
    }
}
