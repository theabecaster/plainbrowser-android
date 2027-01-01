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
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.Button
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
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.typeface
import kotlin.math.ceil
import kotlin.math.roundToInt

/** What all rows are drawn with; [color] follows the look. */
internal class RowInk(private val context: Context) {
    private val density = context.resources.displayMetrics.density
    val title = paint(TextStyle.Body)
    val detail = paint(TextStyle.Footnote)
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
        for ((glyph, drawing) in glyphs) drawing.setTint(tint(glyph)[look])
    }

    /** At once under the finger, and gone with it. */
    fun ground(look: Look) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
            cornerRadius = Radius.large * density
            setColor(Palette.pressed[look])
        })
    }

    private fun tint(glyph: Glyph) = if (glyph == Glyph.OpenTab) Palette.accentOnPaper else Palette.textSecondary

    private fun paint(style: TextStyle) = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        density = this@RowInk.density
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.sp, context.resources.displayMetrics)
        typeface = style.typeface
    }
}

/** One row (ShellUI/SearchSheet.swift, `SuggestionRow`): a symbol, and a title over what says where. It draws its words itself: a key binds up to ten of these in its frame. */
@SuppressLint("ViewConstructor")
internal class SuggestionRow(context: Context, private val ink: RowInk) : View(context) {
    private class Line(val words: String, val cut: TextUtils.TruncateAt) {
        var layout: StaticLayout? = null
            private set

        fun lay(paint: TextPaint, room: Int) {
            val shown = TextUtils.ellipsize(words, paint, room.toFloat(), cut)
            val wide = ceil(Layout.getDesiredWidth(shown, paint)).toInt().coerceIn(0, room)
            layout = StaticLayout.Builder.obtain(shown, 0, shown.length, paint, wide).setIncludePad(false).setUseLineSpacingFromFallbacks(true).setMaxLines(1).build()
        }
    }

    private val density = resources.displayMetrics.density
    private var glyph = Glyph.Waiting
    private var title = Line("", TextUtils.TruncateAt.END)
    private var detail: Line? = null
    private var hint: String? = null
    private var name = ""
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
            importantForAccessibility = if (value) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_YES
        }

    init {
        isClickable = true
        // The Tab key goes from the field to the handle.
        focusable = NOT_FOCUSABLE
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun show(row: SearchRow, place: Int) {
        if (row == shown && place == this.place) return
        this.place = place
        if (row != shown) say(row)
        name = when (row) {
            is SearchRow.OpenTab -> "tab"
            is SearchRow.Suggested -> if (row.suggestion is AddressBarSuggestion.Page) "page" else "search"
        }.let { "suggestion.$it.$place" }
        shown = row
    }

    private fun say(row: SearchRow) {
        hint = null
        when (row) {
            is SearchRow.OpenTab -> {
                val address = HostDisplay.address(row.tab.url)
                val does = if (row.tab.isInOtherWindow) Words.string.s_switch_to_window_54f6ffa4 else Words.string.s_switch_to_tab_0f4a217b
                say(row.tab.title.orEmpty().ifEmpty { address }, "${context.getString(does)} · $address", Glyph.OpenTab)
                hint = context.getString(if (row.tab.isInOtherWindow) Words.string.s_shows_this_tab_in_its_window_973326d2 else Words.string.s_shows_this_open_tab_039854ed)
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

    private fun say(words: String, second: String?, glyph: Glyph) {
        // One line, whatever a page put into its title.
        title = Line(words.replace('\n', ' '), TextUtils.TruncateAt.END)
        detail = second?.let { Line(it, TextUtils.TruncateAt.MIDDLE) }
        this.glyph = glyph
        laidAt = -1
        requestLayout()
        invalidate()
    }

    fun draw(look: Look) {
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

    // Its words and its symbol lie beside each other, so a fade needs no layer.
    override fun hasOverlappingRendering() = isPressed

    private val wordsFrom get() = ((2 * Spacing.m + ICON) * density).roundToInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = MeasureSpec.getSize(widthMeasureSpec)
        if (wide != laidAt) {
            val room = maxOf(0, wide - wordsFrom - (Spacing.m * density).roundToInt())
            title.lay(ink.title, room)
            detail?.lay(ink.detail, room)
            laidAt = wide
        }
        setMeasuredDimension(wide, maxOf((Metrics.rowHeight * density).roundToInt(), wordsHigh() + 2 * (UPRIGHT * density).roundToInt()))
    }

    private fun wordsHigh() = (title.layout?.height ?: 0) + (detail?.layout?.let { it.height + (Spacing.xxs * density).roundToInt() } ?: 0)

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

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.text = listOfNotNull(title.words, detail?.words).joinToString(", ")
        info.viewIdResourceName = name
        hint?.let { info.addAction(AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, it)) }
    }

    private companion object {
        /** In dp: the symbols' column, and the least over and under the words (`rowTextInset`). */
        const val ICON = 24f
        const val UPRIGHT = 5f
    }
}
