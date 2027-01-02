package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.view.WindowInsets
import android.widget.ScrollView
import com.plainbrowser.ui.designsystem.Paper
import kotlin.math.roundToInt

/** The paper of what stands where a page would be. It scrolls where large text has no room. */
@SuppressLint("ViewConstructor")
abstract class StatePaper(context: Context) : ScrollView(context) {
    init {
        isFillViewport = true
        Paper.applyTo(this)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // It comes long after the window was told.
        requestApplyInsets()
    }

    private var keyboard = 0
    private var underKeyboard = 0
    /** How much the keyboard leaves of what lies under this view, in pixels. */
    protected var leftBelow = Int.MAX_VALUE
        private set

    protected open fun leftBelowChanged() = Unit

    /** False: it stays as it is under the keyboard. */
    protected open val givesWayToKeyboard get() = true

    /** Where the words stand, in this view: the side of a fold that the bar is on. The paper fills all of it. Null: everywhere. */
    var clearPart: Rect? = null
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val (width, height) = MeasureSpec.getSize(widthMeasureSpec) to MeasureSpec.getSize(heightMeasureSpec)
        val part = clearPart ?: Rect(0, 0, width, height)
        setPadding(maxOf(0, part.left), maxOf(0, part.top), maxOf(0, width - part.right), maxOf(underKeyboard, height - part.bottom))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** The keyboard stays when this comes, as on the iPhone. The button can be scrolled above it. The bars of the phone and of Plain lie outside. */
    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
        makeRoom()
        return insets
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (changed) post(::makeRoom)
    }

    private fun makeRoom() {
        if (!givesWayToKeyboard) return
        val place = IntArray(2).also(::getLocationInWindow)
        val outside = rootView.height - place[1] - height
        val left = if (keyboard == 0) Int.MAX_VALUE else maxOf(0, outside - keyboard)
        if (left != leftBelow) {
            leftBelow = left
            leftBelowChanged()
        }
        val under = maxOf(0, keyboard - outside)
        if (under == underKeyboard) return
        underKeyboard = under
        requestLayout()
    }

    protected fun pixels(dp: Float) = (dp * resources.displayMetrics.density).roundToInt()
}
