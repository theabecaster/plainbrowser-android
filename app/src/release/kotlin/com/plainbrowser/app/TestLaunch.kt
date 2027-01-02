package com.plainbrowser.app

import android.app.Activity
import kotlinx.coroutines.CoroutineScope

/** The twin of src/measure's: a release takes no launch arguments. Whoever starts a window calls it all the same, and R8 leaves nothing of it. */
object TestLaunch {
    @Suppress("UNUSED_PARAMETER")
    fun begin(activity: Activity, restored: Boolean) = Unit

    @Suppress("UNUSED_PARAMETER")
    fun whenStoreIsReady(scope: CoroutineScope, store: suspend () -> Unit) = Unit

    fun drewAhead() = Unit

    val showsSplash get() = false
}
