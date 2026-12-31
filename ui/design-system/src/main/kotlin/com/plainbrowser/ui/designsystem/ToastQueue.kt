package com.plainbrowser.ui.designsystem

import android.os.SystemClock
import com.plainbrowser.core.browsercore.WaitingToasts
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * One window's toasts, one after another in its one place: what comes while a sheet or the switcher covers the page waits ([WaitingToasts]; `showToast`
 * and `showPendingToast` in ShellUI/BrowserViewController+Gallery.swift). What waits is the act that shows a toast, so one whose page has gone
 * meanwhile can show nothing, and the next one comes.
 *
 * The host calls [goOn] when what covered the page has closed, and as [PaperToastView.didLeave].
 */
class ToastQueue internal constructor(private val turns: ToastTurns, private val now: () -> Duration) {
    constructor(toast: PaperToastView) : this(toast.turns, { SystemClock.elapsedRealtime().milliseconds })

    private val waiting = WaitingToasts<() -> Unit>()

    /** Nothing shows, and nothing waits. */
    val isFree get() = turns.isFree && waiting.isEmpty

    fun show(isCovered: Boolean, id: String? = null, isFailure: Boolean = false, show: () -> Unit) {
        if (isCovered) waiting.add(show, id, isFailure, now()) else show()
    }

    /** What [id] tells is over: its toast goes, shown or waiting. */
    fun remove(id: String) {
        waiting.remove(id)
        turns.remove(id)
    }

    fun goOn(isCovered: Boolean, isSearchOpen: Boolean) = turns.goOn(isCovered, isSearchOpen) {
        val show = waiting.next(now())
        show?.invoke()
        show != null
    }
}
