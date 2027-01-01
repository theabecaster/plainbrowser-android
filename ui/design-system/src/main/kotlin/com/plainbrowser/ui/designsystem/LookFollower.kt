package com.plainbrowser.ui.designsystem

import android.app.UiModeManager
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View

/** Whether what is drawn with this context belongs to private browsing. Views and dialogs made with it, or with a context around it, say the same. */
val Context.isPrivateLook: Boolean
    get() = TypedValue().let { theme.resolveAttribute(R.attr.plainPrivate, it, true) && it.data != 0 }

/** This context with the private look, or without: the one way in, and the only one out again. Itself where it already is so. */
fun Context.withPrivateLook(isPrivate: Boolean): Context = when (isPrivate) {
    isPrivateLook -> this
    true -> ContextThemeWrapper(this, R.style.ThemeOverlay_Plain_Private)
    false -> ContextThemeWrapper(this, R.style.ThemeOverlay_Plain_Regular)
}

/**
 * Calls [change] with this view's look now, and on the main thread whenever the look is another one while the view is in a window: the phone
 * went dark, or to higher contrast, and the activity stayed. A view that comes back into a window catches up first. One is enough for a list
 * or a bar: it hands the look on to its parts.
 */
fun View.followLook(change: (Look) -> Unit) = follow(Look::of, change)

/** The same with [Look.ofPhone], which changes also where a private window stays dark. */
fun View.followPhonesLook(change: (Look) -> Unit) = follow(Look::ofPhone, change)

private fun View.follow(read: (Context) -> Look, change: (Look) -> Unit) {
    val follower = LookFollower(this, read, change)
    addOnAttachStateChangeListener(follower)
    if (isAttachedToWindow) follower.onViewAttachedToWindow(this)
}

private class LookFollower(private val view: View, private val read: (Context) -> Look, private val change: (Look) -> Unit) :
    View.OnAttachStateChangeListener, ComponentCallbacks, UiModeManager.ContrastChangeListener {
    private val manager = view.context.getSystemService(UiModeManager::class.java)
    private var look = read(view.context).also(change)

    private fun update() {
        val now = read(view.context)
        if (now == look) return
        look = now
        change(now)
    }

    override fun onViewAttachedToWindow(v: View) {
        // The activity's own context tells of its configuration once its resources have it.
        view.context.registerComponentCallbacks(this)
        manager.addContrastChangeListener(view.context.mainExecutor, this)
        update()
    }

    override fun onViewDetachedFromWindow(v: View) {
        view.context.unregisterComponentCallbacks(this)
        manager.removeContrastChangeListener(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) = update()
    override fun onContrastChanged(contrast: Float) = update()
    @Deprecated("Android no longer calls it") override fun onLowMemory() = Unit
}
