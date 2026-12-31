package com.plainbrowser.spike.engine

import android.content.Context
import android.view.View
import android.widget.FrameLayout

/**
 * Whether a tab still shows its own ground: from the start until the page's first drawing, as on iOS.
 * A drawing before the first commit is the engine's empty start page and does not count.
 */
class Ground {
    var isShown = true
        private set
    private var hasCommitted = false

    fun committed() {
        hasCommitted = true
    }

    fun painted() {
        if (hasCommitted) isShown = false
    }

    /** The page's process died: there is nothing left to show. */
    fun gone() {
        hasCommitted = false
        isShown = true
    }

    companion object {
        const val PRIVATE = 0xFF000000.toInt()
        const val PAPER = 0xFFFFF6E6.toInt()        // iOS: Palette, paper

        fun color(isPrivate: Boolean) = if (isPrivate) PRIVATE else PAPER
    }
}

/** The same cover over both engines' views, so a white or black first frame of an engine is never seen. */
class EngineView(context: Context, engineView: View, isPrivate: Boolean) : FrameLayout(context) {
    private val ground = Ground()
    private val cover = View(context).apply { setBackgroundColor(Ground.color(isPrivate)) }
    val isGroundShown get() = ground.isShown

    init {
        addView(engineView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(cover, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** For the measurement of what the cover costs: the engine's own first frames are seen. */
    fun uncover() {
        cover.alpha = 0f
    }

    /** The upper edge by transform alone. The size changes only when it is another one. */
    fun place(page: PagePlace) {
        if (layoutParams.height != page.height) layoutParams = layoutParams.apply { height = page.height }
        translationY = page.top.toFloat()
    }

    fun committed() = change { committed() }
    fun painted() = change { painted() }
    fun gone() = change { gone() }

    private fun change(step: Ground.() -> Unit) {
        ground.step()
        cover.visibility = if (ground.isShown) VISIBLE else GONE
    }
}
