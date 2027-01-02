package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.plainbrowser.core.browsercore.StartShortcut
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.MarkView
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.designsystem.moveOrCrossfade
import com.plainbrowser.ui.designsystem.setTextStyle
import com.plainbrowser.ui.designsystem.typeface
import kotlin.math.roundToInt

/** What a tab without a page shows: Plain's mark, one sentence, Search, and the shortcuts that apply. Private or not is its context's look. */
@SuppressLint("ViewConstructor")
class StartPage(context: Context) : StatePaper(context) {
    /** @property profile named in the sentence; null where the window has one profile, and in private */
    data class Content(val profile: String?, val shortcuts: List<StartShortcut>)

    var search: (() -> Unit)? = null
    var pressed: ((StartShortcut) -> Unit)? = null

    private val isPrivate = context.isPrivateLook
    private var content: Content? = null

    private val mark = MarkView(context).apply {
        id = R.id.startMark
        contentDescription = context.getString(string.s_plain_8b854ade)
    }
    private val title = TextView(context).apply {
        id = R.id.startPrivateTitle
        setTextStyle(TextStyle.Title3)
        typeface = TextStyle.Headline.typeface
        setText(string.s_private_c63eb672)
        gravity = Gravity.CENTER
        isAccessibilityHeading = true
        visibility = if (isPrivate) VISIBLE else GONE
        followLook { setTextColor(Palette.textPrimary[it]) }
    }
    private val sentence = TextView(context).apply {
        id = R.id.startSentence
        setTextStyle(TextStyle.Body)
        gravity = Gravity.CENTER
        maxWidth = pixels(WIDEST_SENTENCE)
        breakStrategy = LineBreaker.BREAK_STRATEGY_SIMPLE
        hyphenationFrequency = Layout.HYPHENATION_FREQUENCY_NONE
        followLook { setTextColor(Palette.inkSecondary[it]) }
    }
    private val button = Button(context).apply {
        id = R.id.startSearch
        setTextStyle(TextStyle.Body)
        setText(string.s_search_49c266ba)
        isAllCaps = false
        stateListAnimator = null
        minHeight = pixels(Metrics.tapTarget)
        minWidth = pixels(Metrics.tapTarget)
        minimumWidth = minWidth
        setOnClickListener { search?.invoke() }
        followLook {
            background = capsule(Palette.accent[it])
            // After the background, which brings a padding of its own.
            setPadding(pixels(Spacing.xl), pixels(Spacing.m), pixels(Spacing.xl), pixels(Spacing.m))
            setTextColor(Palette.onAccent[it])
        }
    }
    private val shortcuts = ShortcutRow(context).apply { id = R.id.startShortcuts }
    private val column = Column(context)

    fun show(content: Content) {
        if (content == this.content) return
        this.content = content
        sentence.text = when {
            isPrivate -> context.getString(string.s_plain_keeps_no_history_of_private_tabs_9f72368e)
            content.profile == null -> context.getString(string.s_start_with_a_search_or_an_address_8de36d34)
            else -> context.getString(string.s_start_with_a_search_or_an_address_in_c4cb7961, content.profile)
        }
        shortcuts.show(content.shortcuts)
    }

    // --- Beside the search ---

    /** How far the phone's safe area goes on under this view, in pixels: under Plain's bar. */
    var below = 0
        set(value) {
            if (field == value) return
            field = value
            column.requestLayout()
        }

    /** The field is open and is the action itself: Search and the shortcuts are not there, for a finger and TalkBack neither. */
    var isFieldOpen = false
        set(value) {
            if (field == value) return
            field = value
            stepAside()
        }

    /** The column steps back while rows take its place. Touches are not for it then. */
    var isReceded = false
        private set

    fun setReceded(receded: Boolean, animated: Boolean) {
        if (receded == isReceded) return
        isReceded = receded
        takeTouches()
        val to = if (receded) 1.0 else 0.0
        if (animated) moveOrCrossfade { back.animate(to, stage) { stepBack(it) } } else { back.jump(to); stepBack(to) }
    }

    private val stage = ViewStage(this, column)
    private val back = SpringDriver(Motion.reflow)
    private val aside = SpringDriver(Motion.quick)

    private fun stepBack(share: Double) {
        column.alpha = (1 - share).coerceIn(0.0, 1.0).toFloat()
        val size = (1 - share * (1 - Motion.startRecedeScale)).toFloat()
        column.scaleX = size
        column.scaleY = size
        column.translationY = (-share * Motion.startRecedeDrift * resources.displayMetrics.density).toFloat()
    }

    private fun stepAside() {
        takeTouches()
        aside.animate(if (isFieldOpen) 1.0 else 0.0, stage) { share ->
            val there = (1 - share).coerceIn(0.0, 1.0).toFloat()
            button.alpha = there
            shortcuts.alpha = there
        }
    }

    private fun takeTouches() {
        val buttons = !isReceded && !isFieldOpen
        button.isEnabled = buttons
        shortcuts.setTakesTouches(buttons)
        for (view in listOf(button, shortcuts)) view.importantForAccessibility = if (buttons) IMPORTANT_FOR_ACCESSIBILITY_AUTO else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        column.importantForAccessibility = if (isReceded) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_AUTO
    }

    /** The keyboard comes with the search, which covers the page: the column rests where it is. */
    override val givesWayToKeyboard get() = false

    // --- The light at its foot ---

    private var glow = 0
    private val light = StartLight()

    /** Where the window begins and ends, seen from this view, in pixels: the light is the window's. Null: this view is all there is. */
    var window: IntRange? = null
        set(value) {
            if (field == value) return
            field = value
            placeGlow()
        }

    private fun placeGlow() {
        light.place(window?.first ?: 0, window?.last ?: height, glow)
        invalidate()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        placeGlow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.save()
        canvas.translate(scrollX.toFloat(), scrollY.toFloat())
        light.draw(canvas, width, height)
        canvas.restore()
    }

    // --- The column ---

    private var high = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        high = MeasureSpec.getSize(heightMeasureSpec)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private inner class Column(context: Context) : LinearLayout(context) {
        init {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            // The mark's shadow falls outside it.
            clipChildren = false
            clipToPadding = false
            fun add(view: View, over: Int) = addView(view, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = over })
            val unseenOver = (pixels(Metrics.tapTarget) - pixels(Metrics.controlSize)) / 2
            add(mark, 0)
            add(title, pixels(Spacing.xl))
            add(sentence, pixels(if (isPrivate) Spacing.s else Spacing.xl))
            add(button, pixels(Spacing.l) - unseenOver)
            add(shortcuts, pixels(Spacing.l) - unseenOver)
            setPadding(pixels(Spacing.xl), 0, pixels(Spacing.xl), 0)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val free = maxOf(0, high - this@StartPage.paddingTop - this@StartPage.paddingBottom)
            put(0, 0, 0)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val foot = pixels(Spacing.s)
            val places = StartPlaces(0, free + below - pixels(RESERVE), free - foot, measuredHeight, resources.displayMetrics.density)
            put(places.columnTop, places.markWidth, places.markHeight)
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxOf(free, places.columnBottom + foot), MeasureSpec.EXACTLY))
        }

        private fun put(top: Int, markWidth: Int, markHeight: Int) {
            setPadding(paddingLeft, top, paddingRight, 0)
            mark.layoutParams.width = markWidth
            mark.layoutParams.height = markHeight
            mark.forceLayout()
        }
    }

    /** Columns as wide as the widest, so that the row stays under the button whatever its words are. */
    private inner class ShortcutRow(context: Context) : LinearLayout(context) {
        private val gap = pixels(Spacing.s)
        private var shown = emptyList<StartShortcut>()

        init { gravity = Gravity.TOP }

        fun show(next: List<StartShortcut>) {
            if (next == shown) return
            shown = next
            removeAllViews()
            for (one in next) one.face?.let { face -> addView(item(one, face), LayoutParams(0, LayoutParams.WRAP_CONTENT).apply { marginStart = if (childCount == 0) 0 else gap }) }
            visibility = if (childCount == 0) GONE else VISIBLE
            takeTouches()
        }

        fun setTakesTouches(takes: Boolean) { for (at in 0 until childCount) getChildAt(at).isEnabled = takes }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val room = MeasureSpec.getSize(widthMeasureSpec) - gap * (childCount - 1)
            // One alone has the whole row, so its word keeps one line.
            val most = if (childCount > 1) minOf(pixels(WIDEST_SHORTCUT), room / childCount) else room
            var wide = 0
            for (at in 0 until childCount) {
                getChildAt(at).measure(MeasureSpec.makeMeasureSpec(maxOf(0, most), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                wide = maxOf(wide, getChildAt(at).measuredWidth)
            }
            for (at in 0 until childCount) getChildAt(at).layoutParams.width = wide
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private fun item(shortcut: StartShortcut, face: Face) = Button(context).apply {
        id = face.id
        tag = shortcut
        setTextStyle(TextStyle.Footnote)
        // Larger, a word breaks in its narrow column.
        val largest = MOST_CAPTION * resources.displayMetrics.density
        if (textSize > largest) setTextSize(TypedValue.COMPLEX_UNIT_PX, largest)
        setText(face.word)
        contentDescription = context.getString(face.name)
        isAllCaps = false
        stateListAnimator = null
        background = null
        gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        minHeight = pixels(Metrics.tapTarget)
        minWidth = pixels(Metrics.tapTarget)
        minimumWidth = minWidth
        val around = pixels(Spacing.s)
        val side = GlyphSize.StartShortcut.pixels(context)
        // The iPhone's symbol ends where its drawing does.
        val rim = (side * SIGN_RIM).roundToInt()
        setPadding(around, around - rim, around, around)
        compoundDrawablePadding = pixels(Spacing.xs) - rim
        val sign = face.glyph.load(context, GlyphSize.StartShortcut).apply { setBounds(0, 0, side, side) }
        setCompoundDrawablesRelative(null, sign, null, null)
        followLook {
            setTextColor(pressable(Palette.inkSecondary[it]))
            sign.setTintList(pressable(Palette.accent[it]))
        }
        setOnClickListener { pressed?.invoke(shortcut) }
    }

    private class Face(val id: Int, val glyph: Glyph, val word: Int, val name: Int = word)

    private val StartShortcut.face get() = when (this) {
        StartShortcut.PrivateTab -> Face(R.id.startPrivateTab, Glyph.PrivateBrowsing, string.s_private_tab_d0ab4bb4)
        StartShortcut.RegularTab -> Face(R.id.startRegularTab, Glyph.LeavePrivate, string.s_leave_private_c4c0f447, string.s_leave_private_browsing_defd28f0)
        StartShortcut.ReopenClosedTab -> Face(R.id.startReopenTab, Glyph.ReopenTab, string.s_reopen_tab_c948b8c6, string.s_reopen_closed_tab_c5a521a2)
        StartShortcut.ImportData -> Face(R.id.startImport, Glyph.Save, string.s_import_2cff9baa, string.s_import_from_another_browser_2d82d36d)
        // The archive is not built yet, and Messages is in the bar.
        StartShortcut.ArchivedTabs, StartShortcut.Messages -> null
    }

    /** Seen as high as the iPhone's, and a finger has Android's height. */
    private fun capsule(color: Int): InsetDrawable {
        fun fill(color: Int) = GradientDrawable().apply { cornerRadius = pixels(Metrics.tapTarget).toFloat(); setColor(color) }
        val unseen = pixels(Metrics.tapTarget) - pixels(Metrics.controlSize)
        return InsetDrawable(StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), fill(lighter(color)))
            addState(intArrayOf(), fill(color))
            setExitFadeDuration(Motion.quick.duration.inWholeMilliseconds.toInt())
        }, 0, unseen / 2, 0, unseen - unseen / 2)
    }

    private fun pressable(color: Int) = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(lighter(color), color))

    init {
        id = R.id.startPage
        setWillNotDraw(false)
        addView(column)
        followLook { glow = (if (it.isPrivate) Palette.privateGlow else Palette.startGlow)[it]; placeGlow() }
    }

    private companion object {
        /** In dp. */
        const val WIDEST_SENTENCE = 320f
        const val WIDEST_SHORTCUT = 108f
        /** The iPhone's footnote at its largest usual size, in dp. */
        const val MOST_CAPTION = 19f
        /** What is empty over and under a shortcut's sign, as a share of its box. */
        const val SIGN_RIM = 0.16f
        /** Kept free over the window's end: a favorite's tile and two rows. */
        const val RESERVE = Metrics.favoriteTile + 2 * Metrics.rowHeight

        /** Under the finger, as the iPhone's buttons. */
        fun lighter(color: Int) = color and 0xFFFFFF or ((color ushr 24) * 3 / 4 shl 24)
    }
}
