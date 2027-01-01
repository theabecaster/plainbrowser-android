package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.text.LineBreaker
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.widget.Button
import android.widget.TextView
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

/** A question on a menu's card: its title, what it means, and each answer on a capsule as wide as the card allows. */
@SuppressLint("ViewConstructor")
internal class QuestionRows(context: Context, page: MenuPage, look: Look, private val choose: (MenuItem) -> Unit, private val close: () -> Unit) : MenuContent(context) {
    private val density = resources.displayMetrics.density
    // Alone it is the whole question, in plain words.
    private val title = page.title?.let { words(it, if (page.asks?.message == null) TextStyle.Body else TextStyle.Headline).apply { isAccessibilityHeading = true } }
    private val message = page.asks?.message?.let { words(it, TextStyle.Subheadline) }
    private val answers = page.sections.flatMap { it.items }.map { it to answer(it) }

    init { color(look) }

    /** With TalkBack each of its parts also offers the way out, for the card has no word for it. */
    private val offersTheWayOut = object : AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.isDismissable = true
            info.addAction(AccessibilityAction.ACTION_DISMISS)
            if (host is Answer) info.className = Button::class.java.name
        }

        override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
            if (action != AccessibilityAction.ACTION_DISMISS.id) return super.performAccessibilityAction(host, action, args)
            close()
            return true
        }
    }

    private fun words(said: String, style: TextStyle) = TextView(context).apply {
        setCardStyle(style)
        textAlignment = TEXT_ALIGNMENT_VIEW_START
        text = said
        // No last line of one word, as on the iPhone.
        breakStrategy = LineBreaker.BREAK_STRATEGY_BALANCED
        this@QuestionRows.addView(this)
    }

    private fun answer(item: MenuItem) = Answer(context, item.id).apply {
        setAnswerStyle()
        text = item.title
        contentDescription = item.spoken
        gravity = Gravity.CENTER
        val over = (ANSWER - ONE_LINE) / 2 + grown(this) * 0.26f
        setPadding(px(MARGIN), px(over), px(MARGIN), px(over))
        isFocusable = true
        setOnClickListener { choose(item) }
        this@QuestionRows.addView(this)
    }

    /** A test finds it by the answer's name. */
    private class Answer(context: Context, private val id: String?) : TextView(context) {
        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            id?.let(info::setViewIdResourceName)
        }
    }

    override fun color(look: Look) {
        title?.setTextColor(MenuInk.words[look])
        message?.setTextColor(MenuInk.quiet[look])
        for ((item, view) in answers) {
            view.setTextColor((if ((item as? MenuItem.Action)?.isDestructive == true) MenuInk.answerDestructive else MenuInk.words)[look])
            fun capsule(ink: PlainColor) = GradientDrawable().apply { setColor(ink[look]); cornerRadius = px(CORNER).toFloat() }
            view.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), capsule(MenuInk.answerPressed))
                addState(intArrayOf(android.R.attr.state_focused), capsule(MenuInk.answerPressed))
                addState(intArrayOf(), capsule(MenuInk.answer))
            }
        }
    }

    /** What it asks does not change while it stands. */
    override fun takes(next: MenuPage, look: Look) = false
    override fun row(item: MenuItem): View? = answers.firstOrNull { it.first === item }?.second
    override fun itemAt(x: Float, y: Float) = answers.firstOrNull { (_, view) -> x >= view.left && x < view.right && y >= view.top && y < view.bottom }?.first
    override val firstForKeys: View? get() = answers.firstOrNull()?.second

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        for (at in 0 until childCount) getChildAt(at).accessibilityDelegate = offersTheWayOut
    }

    private fun px(dp: Number) = (dp.toFloat() * density).roundToInt()

    /** How much higher, in dp, a line is than at the text size that the measures are of. */
    private fun grown(view: TextView) = (view.lineHeight / density - ONE_LINE).coerceAtLeast(0f)

    /** Its words need no more than two lines on a card this wide. */
    fun isShortAt(width: Int): Boolean {
        if (message != null) return false
        val title = title ?: return true
        measureIn(width, title)
        return title.lineCount <= 2
    }

    private fun measureIn(width: Int, view: View) = view.measure(MeasureSpec.makeMeasureSpec((width - 2 * side(view)).coerceAtLeast(0), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))

    /** From the top down: each view, and the room over it. */
    private fun parts(): List<Pair<View, Int>> = buildList {
        title?.let { add(it to px(OVER + grown(it) * 0.88f)) }
        message?.let { add(it to px(if (isEmpty()) OVER + grown(it) * 0.88f else BETWEEN)) }
        for ((_, view) in answers) add(view to px(if (isEmpty()) MARGIN else if (last().first is Answer) Spacing.s else if (message != null) AFTER else AFTER_TITLE))
    }

    private fun side(view: View) = px(if (view is Answer) MARGIN else SIDE)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wide = MeasureSpec.getSize(widthMeasureSpec)
        var high = px(MARGIN)
        for ((view, over) in parts()) {
            if (view is Answer) view.minHeight = px(ANSWER)
            measureIn(wide, view)
            high += over + view.measuredHeight
        }
        // A whole question on one line stands in the middle, as on the iPhone.
        // The gravity after it: with another alignment alone Android keeps the lines that it has laid out.
        if (message == null) title?.run {
            val isShort = lineCount == 1
            textAlignment = if (isShort) TEXT_ALIGNMENT_CENTER else TEXT_ALIGNMENT_VIEW_START
            gravity = if (isShort) Gravity.CENTER_HORIZONTAL else Gravity.START
        }
        setMeasuredDimension(wide, high)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        var y = 0
        for ((view, over) in parts()) {
            y += over
            view.layout(side(view), y, side(view) + view.measuredWidth, y + view.measuredHeight)
            y += view.measuredHeight
        }
    }

    private companion object {
        /** In dp, from the iPhone's pictures: over the words, beside them, between title and message, over the first capsule with and without a message, around the capsules, and one's height with one line of these. */
        const val OVER = 22.7f
        const val SIDE = 30f
        const val BETWEEN = 7f
        const val AFTER = 20.4f
        const val AFTER_TITLE = 17.5f
        const val MARGIN = 16f
        const val ANSWER = 48f
        const val ONE_LINE = 22f
        /** Of an answer on more than one line; one line is round at its ends. */
        const val CORNER = 32f
    }
}

/** How a question's card comes and goes. The iPhone's system does that by itself and has no names for it: these numbers fit a film of it. */
internal object AskMotion {
    /** It grows out of the tip of its pointer from nearly nothing. */
    val open = Spring(0.2.seconds)
    val close = Spring(0.25.seconds)
    const val START_SCALE = 0.2
    const val END_SCALE = 0.1
    val leaveFade = 0.15.seconds
}
