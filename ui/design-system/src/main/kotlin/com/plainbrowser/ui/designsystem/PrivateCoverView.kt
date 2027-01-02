package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableString
import android.text.TextPaint
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ImageSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.TextView
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.regularWindowHeight
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What lies over a window's private tabs: the two looks of the iPhone's `PrivateShield`. While Recents shows the window's card it is Coal and the disc with the mark; while
 * the tabs are locked there are words and two buttons too, and the disc stays where it is. It comes at once and goes with a short fade. It stands in its window all the
 * time and is only not drawn, so that it needs no layout when it comes.
 *
 * @param context has the private look
 */
@SuppressLint("ViewConstructor")
class PrivateCoverView(context: Context, private val words: Words) : ViewGroup(context) {
    class Words(val covered: String, val locked: String, val unlock: String, val leave: String)

    private val density = resources.displayMetrics.density
    private val cover = Cover(this)
    private val fade = CurveDriver()
    private val come = CurveDriver()
    private val stage = ViewStage(this)
    private var wasDrawn = false

    /** It has the words and the buttons. */
    var isLocked = false
        private set
    var onUnlock = {}
    var onLeave = {}

    private val glow = Paint()
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0 }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = LINE * density
    }
    private var look = Look.of(context)
    private var side = SIDE * density
    private var mark = Glyph.PrivateMark.load(context, size(SIDE))
    private var middle = 0f
    private var hasDisc = true
    /** Of the disc, from 0 to 1. */
    private var discInk = 1f

    private val title = TextView(context).apply {
        id = R.id.privateLockTitle
        text = words.locked
        isAccessibilityHeading = true
    }
    private val count = TextView(context).apply { id = R.id.privateLockCount }
    private val unlock = button(R.id.privateLockUnlock, words.unlock) { onUnlock() }
    private val leave = button(R.id.privateLockLeave, words.leave) { onLeave() }
    private val parts = listOf(title, count, unlock, leave)

    init {
        id = R.id.privateCover
        visibility = INVISIBLE
        setWillNotDraw(false)
        Paper.applyTo(this)
        for (part in listOf(title, count)) {
            part.includeFontPadding = false
            part.gravity = Gravity.CENTER_HORIZONTAL
            part.ellipsize = TextUtils.TruncateAt.END
        }
        for (part in parts) {
            part.visibility = INVISIBLE
            addView(part)
        }
        followLook { look = it; color() }
    }

    private fun button(id: Int, words: String, act: () -> Unit) = Button(context).apply {
        this.id = id
        text = words
        isAllCaps = false
        includeFontPadding = false
        stateListAnimator = null
        background = null
        gravity = Gravity.CENTER
        minWidth = 0
        minimumWidth = 0
        minHeight = px(Metrics.tapTarget)
        minimumHeight = minHeight
        setOnClickListener { act() }
    }

    /** At once: it is there before Recents takes its picture. */
    fun cover() = show(locked = false, moves = false)

    /** @param hidden how many private tabs the window has, in words. Null: none
     * @param moves the words come with a fade, and the disc too if nothing lay here. What is under it is never seen */
    fun lock(hidden: String?, moves: Boolean) {
        val isOther = "${count.text}" != hidden.orEmpty()
        if (isOther) count.text = hidden
        // A tab may close or come while it stands.
        if (isOther && isUp && isLocked) {
            count.visibility = if (hidden == null) INVISIBLE else VISIBLE
            return place()
        }
        show(locked = true, moves)
    }

    private fun show(locked: Boolean, moves: Boolean) {
        val isNew = !isUp
        if (isUp && isLocked == locked) return
        fade.stop()
        come.stop()
        if (isNew) wasDrawn = false
        isLocked = locked
        for (part in parts) part.visibility = if (locked && (part !== count || !count.text.isNullOrEmpty())) VISIBLE else INVISIBLE
        contentDescription = if (locked) null else words.covered
        accessibilityPaneTitle = if (locked) words.locked else null
        alpha = 1f
        isUp = true
        // Keys go nowhere else. An open keyboard goes with the focus of its field.
        isFocusableInTouchMode = locked
        visibility = VISIBLE
        place()
        if (locked && moves) {
            ink(if (isNew) 0f else 1f, 0f)
            come.run(Motion.privateUncover.duration, Motion.privateUncover.curve, stage) { ink(if (isNew) it.toFloat() else 1f, it.toFloat()) }
        } else ink(1f, 1f)
        cover.lay { if (locked) requestFocus() }
    }

    private fun ink(disc: Float, words: Float) {
        discInk = disc
        for (part in parts) part.alpha = words
        invalidate()
    }

    /** The owner is being asked. */
    fun isAsking(isOn: Boolean) {
        unlock.isEnabled = !isOn
    }

    /** It takes the touches. While it fades they are the page's, also where its buttons stand. */
    private var isUp = false

    override fun dispatchTouchEvent(event: MotionEvent) = isUp && super.dispatchTouchEvent(event)

    @SuppressLint("ClickableViewAccessibility") // Nothing happens at a touch beside the buttons.
    override fun onTouchEvent(event: MotionEvent) = true

    fun uncover() {
        if (!isUp) return
        // The page takes touches from now on.
        isUp = false
        cover.lift()
        // One that came and went within a frame, as when a link comes to a window in front, was never seen, and its fade would be a blink.
        if (!wasDrawn) return end()
        fade.run(Motion.privateUncover.duration, Motion.privateUncover.curve, stage, completion = ::end) { alpha = (1 - it).toFloat() }
    }

    private fun end() {
        come.stop()
        visibility = INVISIBLE
        isLocked = false
        isFocusableInTouchMode = false
    }

    private fun color() {
        val accent = Palette.privateAccent[look]
        shadow.setSoftShadow(SHADOW_RADIUS * density, 0f, accent.withAlpha(SHADOW_INK))
        fill.color = accent.withAlpha(FILL_INK)
        line.color = accent.withAlpha(LINE_INK)
        mark.setTint(accent)
        glow()
        title.setTextColor(Palette.privateGlyph[look])
        count.setTextColor(Palette.privateInactiveTitle[look])
        val button = Palette.privateSelection[look]
        fun pill(color: Int) = GradientDrawable().apply {
            cornerRadius = PILL * density
            setColor(color)
        }
        unlock.background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), pill(button.withAlpha(ASLEEP_INK)))
            addState(intArrayOf(android.R.attr.state_pressed), pill(button.withAlpha(PRESSED_INK)))
            addState(intArrayOf(), pill(button))
        }
        unlock.setTextColor(Palette.privateSelectionInk[look])
        val quiet = Palette.privateGlyph[look]
        leave.setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()), intArrayOf(quiet.withAlpha(LEAVE_INK * PRESSED_INK), quiet.withAlpha(LEAVE_INK))))
        // After its background, which brings a padding of its own.
        unlock.setPadding(px(BESIDE_UNLOCK), px(OVER_UNLOCK), px(BESIDE_UNLOCK), px(OVER_UNLOCK))
        leave.setPadding(px(BESIDE_LEAVE), px(OVER_LEAVE), px(BESIDE_LEAVE), px(OVER_LEAVE))
        sign()
        invalidate()
    }

    /** The lock stands before its word, and both together in the middle. */
    private fun sign() {
        val size = GlyphSize(TextStyle.Body.sp, GlyphScale.Medium, isSemibold = true, most = if (isShort) mostText(TextStyle.Body) else Float.MAX_VALUE)
        val sign = Glyph.Unlock.load(context, size).apply { setTint(Palette.privateSelectionInk[look]) }
        val (side, gap) = size.pixels(context) to px(BESIDE_SIGN)
        val isLeft = resources.configuration.layoutDirection == LAYOUT_DIRECTION_LTR
        val held = InsetDrawable(sign, if (isLeft) 0 else gap, 0, if (isLeft) gap else 0, 0).apply { setBounds(0, 0, side + gap, side) }
        unlock.text = SpannableString("\uFFFC" + words.unlock).apply { setSpan(ImageSpan(held, ImageSpan.ALIGN_CENTER), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        unlock.contentDescription = words.unlock
    }

    private val isShort get() = height < FixedChoices.regularWindowHeight * density

    /** Where the height is short the words grow only as far as leaves room for both buttons. */
    private fun sizeText() {
        for ((view, style) in listOf(title to TextStyle.Title2, count to TextStyle.Subheadline, unlock to TextStyle.Body, leave to TextStyle.Body)) {
            val asked = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, style.sp, resources.displayMetrics)
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, if (isShort) min(asked, mostText(style) * density) else asked)
            view.typeface = if (view === title || view === unlock) Typeface.create(Typeface.DEFAULT, SEMIBOLD, false) else style.typeface
        }
        sign()
    }

    /** Words that were held back in a low window take one line, as small as the iPhone lets them get. */
    private fun fitTitle(wide: Int) {
        val most = mostText(TextStyle.Title2) * density
        if (!isShort || TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TextStyle.Title2.sp, resources.displayMetrics) <= most) return
        val paint = TextPaint(title.paint).apply { textSize = most }
        val fits = most * (wide / paint.measureText(words.locked)).coerceIn(LEAST_TITLE, 1f)
        if (title.textSize != fits) title.setTextSize(TypedValue.COMPLEX_UNIT_PX, fits)
    }

    private fun glow() {
        val light = Palette.privateGlow[look]
        glow.shader = LinearGradient(0f, height / 2f, 0f, height.toFloat(), light.withAlpha(0.0), light, Shader.TileMode.CLAMP)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = place()

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        glow()
        sizeText()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        place()
        return insets
    }

    private fun place() {
        if (height == 0) return
        val safe = rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val top = safe?.top ?: 0
        val bottom = height - (safe?.bottom ?: 0)
        val now = (if (isShort) SMALL_SIDE else SIDE) * density
        if (now != side) {
            side = now
            mark = Glyph.PrivateMark.load(context, size(side / density)).apply { setTint(Palette.privateAccent[look]) }
        }
        // In the middle of the window, whatever a side bar takes.
        val beside = max(safe?.left ?: 0, safe?.right ?: 0) + px(Spacing.xl)
        val wide = min(px(FixedChoices.privateLockColumnWidth.toFloat()), width - beside * 2).coerceAtLeast(0)
        val across = MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY)
        for (button in listOf(unlock, leave)) button.measure(across, MeasureSpec.UNSPECIFIED)
        val leaveTop = bottom - px(Spacing.l) - leave.measuredHeight
        val unlockTop = leaveTop - px(Spacing.xs) - unlock.measuredHeight

        // From the disc's upper edge at its highest to the buttons: the words get what the disc leaves.
        val highest = top + px(Spacing.m)
        fitTitle(wide)
        count.measure(across, MeasureSpec.UNSPECIFIED)
        var countHigh = if (count.text.isNullOrEmpty()) 0 else count.measuredHeight + px(Spacing.xs)
        // Too low for all of it: the disc goes first, then the number of tabs, then the title. The buttons stay.
        var room = unlockTop - px(Spacing.xl) - highest
        val withDisc = room - side.roundToInt() - px(Spacing.xl)
        hasDisc = withDisc >= title.lineHeight + countHigh
        if (hasDisc) room = withDisc
        if (room < title.lineHeight + countHigh) {
            countHigh = 0
            count.measure(across, MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY))
        }
        val lines = (room - countHigh) / title.lineHeight
        if (title.maxLines != max(lines, 1)) title.maxLines = max(lines, 1)
        title.measure(across, if (lines < 1) MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY) else MeasureSpec.UNSPECIFIED)
        val wordsHigh = title.measuredHeight + countHigh

        val asked = top + (bottom - top) * FixedChoices.privateLockMarkHeight.toFloat()
        middle = min(asked, unlockTop - px(Spacing.xl) * 2 - wordsHigh - side / 2).coerceAtLeast(highest + side / 2)
        val half = size(side / density).pixels(context) / 2f
        mark.setBounds((width / 2f - half).roundToInt(), (middle - half).roundToInt(), (width / 2f + half).roundToInt(), (middle + half).roundToInt())

        val left = (width - wide) / 2
        fun put(view: TextView, at: Int) = view.layout(left, at, left + wide, at + view.measuredHeight)
        val words = if (hasDisc) (middle + side / 2).roundToInt() + px(Spacing.xl) else highest
        put(title, words)
        put(count, words + title.measuredHeight + px(Spacing.xs))
        put(unlock, unlockTop)
        put(leave, leaveTop)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        wasDrawn = true
        val center = width / 2f
        canvas.drawRect(0f, height / 2f, width.toFloat(), height.toFloat(), glow)
        if (!hasDisc) return
        val layer = if (discInk < 1) canvas.saveLayerAlpha(0f, 0f, width.toFloat(), height.toFloat(), (discInk * 255).roundToInt()) else canvas.save()
        canvas.drawCircle(center, middle, side / 2, shadow)
        canvas.drawCircle(center, middle, side / 2, fill)
        canvas.drawCircle(center, middle, (side - line.strokeWidth) / 2, line)
        mark.draw(canvas)
        canvas.restoreToCount(layer)
    }

    private fun px(dp: Float) = (dp * density).roundToInt()

    private companion object {
        /** The disc, and where the height is short, in dp. */
        const val SIDE = 88f
        const val SMALL_SIDE = 64f
        const val MARK_SHARE = 0.42f
        const val FILL_INK = 0.12
        const val LINE_INK = 0.1
        const val LINE = 0.5f
        const val SHADOW_INK = 0.32
        const val SHADOW_RADIUS = 28f

        /** Around the buttons' words, in dp. */
        const val BESIDE_UNLOCK = 22f
        const val OVER_UNLOCK = 15f
        const val BESIDE_LEAVE = 16f
        const val OVER_LEAVE = 12f
        const val BESIDE_SIGN = 8f
        /** More than half of any height: round ends. */
        const val PILL = 200f
        const val LEAVE_INK = 0.65
        const val PRESSED_INK = 0.75
        const val ASLEEP_INK = 0.5
        const val SEMIBOLD = 600

        /** The iPhone's largest usual size of text beside its standard one. */
        const val LARGEST_USUAL = 23f / 17
        const val LEAST_TITLE = 0.6f
        fun mostText(style: TextStyle) = style.sp * LARGEST_USUAL

        /** The iPhone's is medium, the weight of the regular drawing, in the usual scale: it is a picture, not a button. */
        fun size(side: Float) = GlyphSize(side * MARK_SHARE, GlyphScale.Medium, isSemibold = false, growsWithText = false)
    }
}
