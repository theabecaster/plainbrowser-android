package com.plainbrowser.platform.android

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Hands every value of [flow] to [act] while the window is on the screen. One that is stopped hears nothing, and gets the newest value when it is started
 * again. The one way in which Plain's Views follow a flow; `sourceRules` refuses a bare `collect` in `:ui:*` (docs/plan/01, 2.3). Main thread.
 */
fun <T> LifecycleOwner.whileStarted(flow: Flow<T>, act: (T) -> Unit): Job =
    lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { flow.collect { act(it) } } }
