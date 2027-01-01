package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.Button
import android.widget.ImageView
import com.plainbrowser.core.browsercore.AddressBarSuggestion
import com.plainbrowser.core.browsercore.HostDisplay
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Curve
import com.plainbrowser.ui.designsystem.CurveDriver
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.isLargestText
import com.plainbrowser.ui.designsystem.typeface
import kotlin.math.ceil
import kotlin.math.roundToInt

/** What all rows are drawn with; [color] follows the look. */
internal class RowInk(private val context: Context) {
    private val density = context.resources.displayMetrics.density
    val title = paint(TextStyle.Body)
    val detail = paint(TextStyle.Footnote)
    /** A sentence where no page is. */
    val hint = paint(TextStyle.Subheadline)
    val glyphSide = GlyphSize.Suggestion.pixels(context)
    private val glyphs = HashMap<Glyph, Drawable>()
    private var look: Look? = null

    /** All rows share a drawing, so its place and its colour are the same in each: a row moves its canvas. */
    fun glyph(glyph: Glyph): Drawable = glyphs.getOrPut(glyph) {
        glyph.load(context, GlyphSize.Suggestion).apply {
            setBounds(0, 0, glyphSide, glyphSide)
            look?.let { setTint(tint(glyph)[it]) }
        }
    }

    fun color(look: Look) {
        this.look = look
        title.color = Palette.textPrimary[look]
        detail.color = Palette.textSecondary[look]
        hint.color = Palette.textSecondary[look]
        for ((glyph, drawing) in glyphs) drawing.setTint(tint(glyph)[look])
    }

    /** At once under the finger, and gone with it. */
    fun ground(look: Look) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
            cornerRadius = Radius.large * density
            setColor(Palette.pressed[look])
        })
    }

    private fun tint(glyph: Glyph) = when (glyph) {
        Glyph.OpenTab, Glyph.Open, Glyph.Checked -> Palette.accentOnPaper
        else -> Palette.textSecondary
    }

    private fun paint(style: TextStyle) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        density = this@RowInk.density
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.sp, context.resources.displayMetrics)
        typeface = style.typeface
    }
}

/** One row (ShellUI/SearchSheet.swift, `SuggestionRow`): a symbol, and a title over what says where. It draws its words itself: a key binds up to ten of these in its frame. */
@SuppressLint("ViewConstructor")
internal class SuggestionRow(context: Context, private val ink: RowInk, private val closed: (SuggestionRow) -> Unit) : ViewGroup(context) {
    /** @param cut null: all of it, in as many lines as it needs */
    private class Line(val words: String, val cut: TextUtils.TruncateAt?) {
        var layout: StaticLayout? = null
            private set

        /** @param between more room between two lines than the font has of its own */
        fun lay(paint: TextPaint, room: Int, between: Float = 0f) {
            val shown = if (cut == null) words else TextUtils.ellipsize(words, paint, room.toFloat(), cut)
            val wide = ceil(Layout.getDesiredWidth(shown, paint)).toInt().coerceIn(0, room)
            layout = StaticLayout.Builder.obtain(shown, 0, shown.length, paint, wide).setIncludePad(false).setUseLineSpacingFromFallbacks(true).setLineSpacing(between, 1f)
                .setMaxLines(if (cut == null) Int.MAX_VALUE else 1).build()
        }
    }

    private val density = resources.displayMetrics.density
    private var glyph = Glyph.Waiting
    private var title = Line("", TextUtils.TruncateAt.END)
    private var detail: Line? = null
    /** The reminder's words in its other state: the row is as tall as the taller of the two, so nothing moves with the answer. */
    private var unseen = emptyList<Line>()
    /** What is read aloud after the title. */
    private var spoken: String? = null
    private var hint: String? = null
    private var name = ""
    /** Made for the first reminder. */
    private var close: ImageView? = null
    private val hasRoomForClose get() = shown is SearchRow.DefaultBrowser
    private var laidAt = -1

    var shown: SearchRow? = null
        private set
    /** Its place in the list, 0 being the best. A leaving row keeps the one it had. */
    var place = -1
        private set
    /** Where a leaving row stands, in the list's pixels. */
    var standsAt = 0
    private val fade = CurveDriver()

    /** On its way out it is there for the eye alone. */
    var isLeaving = false
        set(value) {
            field = value
            isEnabled = !value
            if (value) isPressed = false
            close?.isEnabled = !value
            importantForAccessibility = if (value) IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else IMPORTANT_FOR_ACCESSIBILITY_YES
        }

    init {
        setWillNotDraw(false)
        isClickable = true
        // The Tab key goes from the field to the handle.
        focusable = NOT_FOCUSABLE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun show(row: SearchRow, place: Int) {
        if (row == shown && place == this.place) return
        this.place = place
        val isOther = row != shown
        shown = row
        if (isOther) say(row)
        name = when (row) {
            is SearchRow.DefaultBrowser -> if (row.isDone) "focus.defaultBrowser.done" else "focus.defaultBrowser"
            is SearchRow.OpenTab -> "suggestion.tab.$place"
            is SearchRow.Closed -> "focus.closed.$place"
            is SearchRow.Hint -> "focus.hint"
            is SearchRow.Suggested -> if (row.suggestion is AddressBarSuggestion.Page) "suggestion.page.$place" else "suggestion.search.$place"
        }
        // The answer leads nowhere, nor does a sentence.
        isClickable = (row as? SearchRow.DefaultBrowser)?.isDone != true && row !is SearchRow.Hint
        if (row == SearchRow.DefaultBrowser(isDone = false)) closeButton().visibility = VISIBLE else close?.visibility = GONE
    }

    private fun closeButton() = close ?: ImageView(context).also {
        close = it
        it.scaleType = ImageView.ScaleType.CENTER
        // Seen as a part of CLOSE that stands the smallest space from the row's end; the finger has that space too.
        it.setPaddingRelative(0, 0, (Spacing.xs * density).roundToInt(), 0)
        it.setImageDrawable(Glyph.Close.load(context, GlyphSize.RowClose).apply { look?.let { look -> setTint(Palette.textSecondary[look]) } })
        it.contentDescription = context.getString(Words.string.s_close_7d9eb7ac)
        it.focusable = NOT_FOCUSABLE
        it.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
                info.viewIdResourceName = "focus.defaultBrowser.close"
            }
        }
        it.setOnClickListener { closed(this) }
        addView(it)
    }

    private fun say(row: SearchRow) {
        hint = null
        unseen = emptyList()
        when (row) {
            is SearchRow.DefaultBrowser -> {
                val (words, second) = linesOfReminder(row.isDone)
                // The largest text would push the row's end under the keyboard.
                val hasSecond = !isLargestText(resources)
                say(Line(words, null), if (hasSecond) Line(endingInTwo(second), null) else null, if (row.isDone) Glyph.Checked else Glyph.Open)
                spoken = second
                val other = linesOfReminder(!row.isDone)
                unseen = listOfNotNull(Line(other.first, null), if (hasSecond) Line(endingInTwo(other.second), null) else null)
            }
            is SearchRow.OpenTab -> {
                val address = HostDisplay.address(row.tab.url)
                val does = if (row.tab.isInOtherWindow) Words.string.s_switch_to_window_54f6ffa4 else Words.string.s_switch_to_tab_0f4a217b
                say(row.tab.title.orEmpty().ifEmpty { address }, "${context.getString(does)} · $address", Glyph.OpenTab)
                hint = context.getString(if (row.tab.isInOtherWindow) Words.string.s_shows_this_tab_in_its_window_973326d2 else Words.string.s_shows_this_open_tab_039854ed)
            }
            is SearchRow.Closed -> {
                val address = row.url?.let(HostDisplay::address)
                val name = row.title?.ifEmpty { null } ?: address ?: context.getString(Words.string.s_closed_tab_934ab7c2)
                say(name, if (row.count > 1) resources.getQuantityString(Words.plurals.s_and_more_tabs_d088ce15, row.count - 1, row.count - 1) else address, Glyph.ReopenTab)
                hint = context.getString(Words.string.s_reopens_the_closed_tab_347d3dd7)
            }
            is SearchRow.Hint -> {
                val words = if (row.isPrivate) Words.string.s_private_tab_plain_keeps_no_history_of_th_f50fc0fb else Words.string.s_pages_you_visit_and_your_favorites_show_9a556561
                say(Line(context.getString(words), null), null, if (row.isPrivate) Glyph.PrivateBrowsing else Glyph.FirstPages)
            }
            is SearchRow.Suggested -> when (val it = row.suggestion) {
                is AddressBarSuggestion.Search -> say(it.text, null, Glyph.Search)
                is AddressBarSuggestion.Page -> {
                    val address = HostDisplay.address(it.url)
                    val glyph = if (it.isFavorite) Glyph.Favorite else if (it.isSaved) Glyph.ReadLater else Glyph.Waiting
                    if (it.title.isNullOrEmpty()) say(address, null, glyph) else say(it.title.orEmpty(), address, glyph)
                }
            }
        }
    }

    /** The last two words stay on one line, so no short one is left alone there. Only what is drawn has this; what is spoken is the plain sentence. */
    private fun endingInTwo(sentence: String) = sentence.substringBeforeLast(' ') + "\u00A0" + sentence.substringAfterLast(' ')

    private fun linesOfReminder(isDone: Boolean) =
        if (isDone) context.getString(Words.string.s_plain_is_your_default_0edbd3b8) to context.getString(Words.string.s_links_from_every_app_open_here_with_bloc_82d77c0f)
        else context.getString(Words.string.s_set_as_default_browser_6d42e856) to context.getString(Words.string.s_open_links_from_every_app_in_plain_with_f5ce67dd)

    private fun say(words: String, second: String?, glyph: Glyph) =
        // One line, whatever a page put into its title.
        say(Line(words.replace('\n', ' '), TextUtils.TruncateAt.END), second?.let { Line(it, TextUtils.TruncateAt.MIDDLE) }, glyph)

    private fun say(title: Line, detail: Line?, glyph: Glyph) {
        this.title = title
        this.detail = detail
        spoken = detail?.words
        this.glyph = glyph
        laidAt = -1
        requestLayout()
        invalidate()
    }

    private var look: Look? = null

    fun draw(look: Look) {
        this.look = look
        close?.drawable?.setTint(Palette.textSecondary[look])
        background = ink.ground(look)
        invalidate()
    }

    /** Fades from what is seen of it now. */
    fun fadeTo(share: Float, ended: () -> Unit = {}) {
        val from = alpha
        fade.run(Motion.suggestionFade, Curve.Linear, ViewStage(this), ended) {
            alpha = from + (share - from) * it.toFloat()
        }
    }

    fun standAt(share: Float) {
        fade.stop()
        alpha = share
    }

    private var slide: SpringDriver? = null

    /** It is seen [way] pixels from its place, and goes there once the row that left has faded. */
    fun slideFrom(way: Float) {
        standStill()
        if (way == 0f) return
        val slide = slide ?: SpringDriver(Motion.content).also { slide = it }
        slide.jump(way.toDouble())
        translationY = way
        fade.run(Motion.stepFadeOut, Curve.Linear, ViewStage(this), { slide.animate(0.0, ViewStage(this)) { translationY = it.toFloat() } }) { }
    }

    /** At its own place at once. */
    fun standStill() {
        slide?.jump(0.0)
        translationY = 0f
    }

    // Its words and its symbol lie beside each other, so a fade needs no layer.
    override fun hasOverlappingRendering() = isPressed

    private val wordsFrom get() = ((2 * Spacing.m + ICON) * density).roundToInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = MeasureSpec.getSize(widthMeasureSpec)
        if (wide != laidAt) {
            val room = maxOf(0, wide - wordsFrom - ((if (hasRoomForClose) Spacing.xs + CLOSE + Spacing.xs else Spacing.m) * density).roundToInt())
            title.lay(if (shown is SearchRow.Hint) ink.hint else ink.title, room)
            detail?.lay(ink.detail, room, BETWEEN * density)
            unseen.forEachIndexed { at, line -> if (at == 0) line.lay(ink.title, room) else line.lay(ink.detail, room, BETWEEN * density) }
            laidAt = wide
        }
        val words = maxOf(wordsHigh(), high(unseen.firstOrNull(), unseen.getOrNull(1)))
        setMeasuredDimension(wide, maxOf((Metrics.rowHeight * density).roundToInt(), words + 2 * (UPRIGHT * density).roundToInt()))
        close?.measure(MeasureSpec.makeMeasureSpec((Metrics.tapTarget * density).roundToInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val close = close ?: return
        val from = if (layoutDirection == LAYOUT_DIRECTION_RTL) 0 else width - close.measuredWidth
        close.layout(from, 0, from + close.measuredWidth, height)
    }

    override fun shouldDelayChildPressedState() = false

    private fun wordsHigh() = high(title, detail)

    private fun high(title: Line?, detail: Line?) = (title?.layout?.height ?: 0) + (detail?.layout?.let { it.height + (Spacing.xxs * density).roundToInt() } ?: 0)

    override fun onDraw(canvas: Canvas) {
        val isMirrored = layoutDirection == LAYOUT_DIRECTION_RTL
        val column = (Spacing.m + ICON / 2) * density
        val side = ink.glyphSide
        canvas.save()
        canvas.translate((if (isMirrored) width - column else column) - side / 2f, (height - side) / 2f)
        ink.glyph(glyph).draw(canvas)
        canvas.restore()
        var y = (height - wordsHigh()) / 2f
        for (line in arrayOf(title.layout, detail?.layout)) {
            if (line == null) continue
            canvas.save()
            canvas.translate(if (isMirrored) (width - wordsFrom - line.width).toFloat() else wordsFrom.toFloat(), y)
            line.draw(canvas)
            canvas.restore()
            y += line.height + (Spacing.xxs * density).roundToInt()
        }
    }

    override fun getAccessibilityClassName(): CharSequence = if (isClickable) Button::class.java.name else View::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.text = listOfNotNull(title.words, spoken).joinToString(", ")
        info.viewIdResourceName = name
        hint?.let { info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, it)) }
    }

    private companion object {
        /** In dp: the symbols' column, how wide Close looks, and the least over and under the words (`rowTextInset`). */
        const val ICON = 24f
        const val CLOSE = 44f
        const val UPRIGHT = 5f
        /** Two lines of 13 stand 18 apart; the font alone gives 15.25. */
        const val BETWEEN = 2.75f
    }
}
