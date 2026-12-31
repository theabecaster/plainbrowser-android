package com.plainbrowser.ui.designsystem

import android.os.Handler
import android.os.Looper
import kotlin.time.Duration

/** Does something once, after a time, on the main thread. A test has its own. */
internal fun interface Later {
    /** @return takes it back */
    fun after(time: Duration, run: () -> Unit): () -> Unit
}

/** The main thread's own queue. */
internal object MainLater : Later {
    private val main by lazy(LazyThreadSafetyMode.NONE) { Handler(Looper.getMainLooper()) }

    override fun after(time: Duration, run: () -> Unit): () -> Unit {
        val item = Runnable(run)
        main.postDelayed(item, time.inWholeMilliseconds)
        return { main.removeCallbacks(item) }
    }
}
