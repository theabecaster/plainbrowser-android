package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import com.plainbrowser.core.browsercore.SearchSheetGeometry
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.followLook
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The card that the pill grows into, over the dimmed page (ShellUI/SearchSheet.swift): the rows, and the handle over the field, which floats over the card and
 * is the screen's to move. It is laid out once, open; [setProgress] only moves and fades it, so no frame of the motion lays anything out.
 */
@SuppressLint("ViewConstructor")
internal class SearchSheet(context: Context, private val dismissed: (Dismissal) -> Unit, closed: (SearchRow) -> Unit, edits: (View) -> Unit, picked: (SearchRow) -> Unit) : ViewGroup(context) {
    /** The ways out of the search that go nowhere. */
    enum class Dismissal { Outside, Grabber, Swipe, Escape, Back }

    private val density = resources.displayMetrics.density
    private val frost = View(context).apply { alpha = 0f }
    /** How much of its whole ink the frost has over the page now, 0 to 1. */
    val dimming get() = frost.alpha
    private val paper = Card(context)
    val card: View get() = paper
    /** The band over the field, where the grabber is drawn. */
    private val handle = View(context).apply {
        id = R.id.searchClose
        contentDescription = context.getString(Words.string.s_close_search_713e7816)
        setOnClickListener { dismissed(Dismissal.Grabber) }
    }
    val rows = SearchRows(context, closed, edits, picked)

    private var cardTop = 0
    private var rowsTop = 0
    private var left = 0
    private var right = 0
    /** What the keyboard or the phone's bar takes of this view's end: the rows end over it. */
    var underRows = 0
        set(value) {
            if (value == field) return
            field = value
            if (width > 0) putRows()
        }

    private var look = Look.of(context)

    /** A page with a light ground lies under it. Chosen as the sheet opens: what is on the screen keeps its colour. */
    var isOverLight = false
        set(value) {
            if (value == field) return
            field = value
            paper.surface.color(look, value)
            card.invalidate()
        }

    /** On its way out it is not there for a finger: what lies under it is. */
    var takesTouches = true

    init {
        addView(frost)
        addView(paper)
        paper.addView(handle)
        paper.addView(rows)
        frost.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        followLook { look ->
            this.look = look
            frost.setBackgroundColor(Palette.sheetScrim[look])
            paper.surface.color(look, isOverLight)
            paper.grabber.color = Palette.sheetGrabber[look]
            card.invalidate()
        }
    }

    /** Where the open card stands, in this view's pixels. The paper goes on to the bottom edge, behind the keyboard. */
    fun place(top: Int, fieldBottom: Int, left: Int, right: Int) {
        cardTop = top
        rowsTop = fieldBottom + (Spacing.s * density).roundToInt() - top
        this.left = left
        this.right = right
        if (width > 0) put()
    }

    /** Whether a finger there is on the card, where it stands now, and not beside it on the dimmed page. */
    fun holds(x: Float, y: Float) = x >= card.left && x < card.right && y >= card.top + card.translationY

    /** Rows that are scrolled down keep the finger that comes down on them: a way down brings back what is over them. */
    fun isOnScrolledRows(x: Float, y: Float): Boolean {
        val top = card.top + card.translationY + rows.top
        return !rows.isAtTop && y >= top && y < top + rows.height && x >= card.left + rows.left && x < card.left + rows.right
    }

    /** @param travel how far below its open place the card stands while closed, in pixels */
    fun setProgress(progress: Double, travel: Float) {
        val inner = ((progress - 0.05) / 0.3).coerceIn(0.0, 1.0).toFloat()
        frost.alpha = progress.toFloat().coerceIn(0f, 1f)
        // The surface is there almost at once, and what is on it follows.
        card.alpha = (progress / 0.15).toFloat().coerceIn(0f, 1f)
        rows.alpha = inner
        paper.handleInk = SearchSheetGeometry.sheetHandleAlpha(progress)
        card.translationY = SearchSheetGeometry.between(travel.toDouble(), 0.0, progress).toFloat()
    }

    override fun dispatchTouchEvent(event: MotionEvent) = takesTouches && super.dispatchTouchEvent(event)

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var isTap = false

    /** Only what no part of the card took comes here: a tap on the dimmed page. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; isTap = true }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> isTap = false
            MotionEvent.ACTION_MOVE -> if (abs(event.x - downX) > slop || abs(event.y - downY) > slop) isTap = false
            MotionEvent.ACTION_UP -> if (isTap) dismissed(Dismissal.Outside)
        }
        return true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = put()

    private fun put() {
        frost.layout(0, 0, width, height)
        val wide = right - left
        val high = maxOf(0, height - cardTop)
        card.layout(left, cardTop, right, cardTop + high)
        val half = (HANDLE_WIDTH * density / 2).roundToInt()
        handle.layout(wide / 2 - half, 0, wide / 2 + half, (SearchSheetGeometry.FIELD_INSET * density).roundToInt())
        putRows()
    }

    private fun putRows() {
        fun exactly(size: Int) = MeasureSpec.makeMeasureSpec(maxOf(0, size), MeasureSpec.EXACTLY)
        val side = (Spacing.s * density).roundToInt()
        val end = height - underRows - (Spacing.xxs * density).roundToInt() - cardTop
        rows.measure(exactly(right - left - 2 * side), exactly(end - rowsTop))
        rows.layout(side, rowsTop, side + rows.measuredWidth, rowsTop + rows.measuredHeight)
    }

    private inner class Card(context: Context) : ViewGroup(context) {
        val grabber = Paint(Paint.ANTI_ALIAS_FLAG)
        val surface = SearchPaper(density)
        var handleInk = 1.0
            set(value) {
                if (value == field) return
                field = value
                invalidate()
            }

        init {
            // It takes what no row takes, and is a stop for neither the Tab key nor TalkBack.
            isClickable = true
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            setWillNotDraw(false)
        }

        // The sheet lays out what is in it.
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = Unit

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = surface.fit(w.toFloat(), h.toFloat())

        override fun onDraw(canvas: Canvas) = surface.draw(canvas)

        override fun onDrawForeground(canvas: Canvas) {
            super.onDrawForeground(canvas)
            surface.drawEdge(canvas)
            if (handleInk <= 0) return
            val whole = grabber.alpha
            grabber.alpha = (whole * handleInk).roundToInt()
            val half = GRABBER_WIDTH * density / 2
            val top = GRABBER_TOP * density
            val round = GRABBER_HEIGHT * density / 2
            canvas.drawRoundRect(width / 2f - half, top, width / 2f + half, top + 2 * round, round, round, grabber)
            grabber.alpha = whole
        }
    }

    companion object {
        /** A held Back brings it down by this much of its way at most, as it does a sheet. */
        const val BACK = 0.25

        /** In dp. */
        private const val HANDLE_WIDTH = 88f
        private const val GRABBER_WIDTH = 36f
        private const val GRABBER_HEIGHT = 5f
        private const val GRABBER_TOP = 6f
    }
}
