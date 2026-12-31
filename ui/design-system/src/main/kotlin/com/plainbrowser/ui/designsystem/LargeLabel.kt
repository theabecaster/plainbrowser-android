package com.plainbrowser.ui.designsystem

import kotlin.time.Duration

/** A small control that keeps its size at large text, and so shows itself large while a finger holds it. */
interface LargeLabelled {
    val label: String
    val glyph: Glyph?
    /** A hold opens its menu, and no large label. */
    val hasMenu: Boolean
    val isEnabled: Boolean
    /** What a tap does. */
    fun press()
}

/**
 * The large label's rules (docs/plan/03, 2.5 item 6; the iPhone's Large Content Viewer). After a hold it shows the control under the finger, goes with
 * the finger to the next one, and lifting presses the one that shows. A tap stays the control's own, and a control with a menu opens that.
 *
 * @param hold how long a finger rests before it shows: the phone's own time for a long press
 */
internal class LargeLabelTurns(private val later: Later, private val hold: Duration, private val show: (LargeLabelled?) -> Unit) {
    /** The phone's text size. Up to [CAP] the controls grow with it themselves. */
    var fontScale = 1f
    /** From the hold to the lift, also while the finger is between two controls. */
    var isShowing = false; private set
    private var held: LargeLabelled? = null
    private var stopWaiting: (() -> Unit)? = null

    fun down(on: LargeLabelled?) {
        cancel()
        if (on == null || on.hasMenu || fontScale <= CAP) return
        held = on
        stopWaiting = later.after(hold) {
            stopWaiting = null
            isShowing = true
            show(on)
        }
    }

    fun over(control: LargeLabelled?) {
        if (control === held) return
        if (!isShowing) return cancel()
        held = control
        show(control)
    }

    /**
     * @param on what the finger lifts from, which may be another than its last move said
     * @return whether the lift was the label's, so that the control must not take it for a tap of its own
     */
    fun up(on: LargeLabelled?): Boolean {
        val was = isShowing
        cancel()
        if (was && on?.isEnabled == true) on.press()
        return was
    }

    fun cancel() {
        stopWaiting?.invoke()
        stopWaiting = null
        val sees = isShowing && held != null
        isShowing = false
        held = null
        if (sees) show(null)
    }

    companion object {
        /** The iPhone's largest usual text size over its default one; bars and other fixed chrome grow no further. */
        const val CAP = 1.35f
    }
}
