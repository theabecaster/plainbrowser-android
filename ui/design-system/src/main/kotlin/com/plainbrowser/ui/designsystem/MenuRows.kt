package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.roundToInt

/** Whether text of the largest sizes is on: from the iPhone's first accessibility size. */
fun isLargestText(resources: Resources) =
    isLargestText(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TextStyle.Subheadline.sp, resources.displayMetrics), resources.displayMetrics.density)

/** What stands on a menu's card: the rows of one page, or a question. */
internal abstract class MenuContent(context: Context) : ViewGroup(context) {
    abstract fun color(look: Look)
    /** Other values in the same views; false: it has other ones, and nothing has changed. */
    abstract fun takes(next: MenuPage, look: Look): Boolean
    abstract fun row(item: MenuItem): View?
    abstract fun itemAt(x: Float, y: Float): MenuItem?
    /** What a key starts at. */
    abstract val firstForKeys: View?
    fun focusFirst() { firstForKeys?.requestFocus() }
}

/** One page of a menu: its title, and its rows with a line between two sections. */
@SuppressLint("ViewConstructor")
internal class MenuRows(context: Context, page: MenuPage, look: Look, private val choose: (MenuItem) -> Unit, back: () -> Unit) : MenuContent(context) {
    private val density = resources.displayMetrics.density
    private val rows = mutableListOf<Pair<MenuItem, MenuRow>>()
    private val titles = mutableListOf<TextView>()
    /** The views from top to bottom, those of one line together. */
    private val lines = mutableListOf<List<View>>()
    private val head: MenuRow?
    /** The first view of each section but the first: a line lies over it. */
    private val firsts = mutableSetOf<View>()
    private val line = Paint()
    private val form = page.form()
    // The columns are the page's: a check mark or a glyph on one row moves the words of all.
    private val inRows = page.sections.filter { !it.isSideBySide }.flatMap { it.items }
    private val hasChecks = inRows.any { it is MenuItem.Action && it.isOn == true }
    /** At the largest text the words have all the width, as on the iPhone. */
    private val hasGlyphs = inRows.any { it.glyph != null } && !isLargestText(resources)
    private val hasAccentSigns = page.hasAccentSigns
    private val startsAtFoot = page.startsAtFoot

    init {
        setWillNotDraw(false)
        head = if (page.leadsBack && page.title != null) MenuRow(context, page.title, null, Glyph.Back, hasChecks = false, hasGlyphs = true, leads = false).apply {
            isHead = true
            setOnClickListener { back() }
        } else null
        head?.let(::addLine)
        if (head == null) page.title?.let { addTitle(it) }
        page.sections.forEachIndexed { at, section ->
            val before = childCount
            section.title?.let { addTitle(it) }
            if (section.isSideBySide) addLine(*section.items.map { row(it, MenuRow(context, it.title, null, it.glyph, hasChecks = false, hasGlyphs = false, leads = false, isUpright = true)) }.toTypedArray())
            else for (item in section.items) addLine(row(item, MenuRow(context, item.title, item.subtitle, item.glyph.takeIf { hasGlyphs }, hasChecks, hasGlyphs, leads = item is MenuItem.More)))
            if (at > 0 || head != null) getChildAt(before)?.let(firsts::add)
        }
        color(look)
    }

    private fun addLine(vararg views: View) {
        lines += views.toList()
        views.forEach(::addView)
    }

    private fun row(item: MenuItem, row: MenuRow) = row.also {
        it.hasAccentSign = hasAccentSigns
        it.show(item) { choose(item) }
        rows += item to it
    }

    /**
     * Other values in the same rows. The views stay, and with them the place of the keys and of TalkBack.
     *
     * @return false: it has other rows, and nothing has changed
     */
    override fun takes(next: MenuPage, look: Look): Boolean {
        if (next.form() != form) return false
        val held = rows.indexOfFirst { it.second.isFocused }
        next.sections.flatMap { it.items }.forEachIndexed { at, item ->
            val row = rows[at].second
            rows[at] = item to row
            row.show(item) { choose(item) }
        }
        color(look)
        // Android takes the focus from a row that can no more be chosen, the zoom's last step for one. The keys go on beside it.
        if (held >= 0 && !rows[held].first.isEnabled) rows.indices.filter { rows[it].first.isEnabled }.minByOrNull { abs(it - held) }?.let { rows[it].second.requestFocus() }
        return true
    }

    /** What the views are made with. */
    private fun MenuPage.form() = listOf(title, leadsBack, sections.map { section ->
        listOf(section.title, section.isSideBySide, section.items.map { listOf(it.id, it is MenuItem.More, it.glyph, it.subtitle == null) })
    }, sections.any { section -> !section.isSideBySide && section.items.any { it is MenuItem.Action && it.isOn == true } })

    private fun addTitle(words: String) {
        val title = TextView(context)
        title.setTextStyle(TextStyle.Footnote)
        title.text = words
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.textAlignment = TEXT_ALIGNMENT_VIEW_START
        title.isAccessibilityHeading = true
        val columns = MenuColumns(context, hasChecks, hasGlyphs)
        title.setPaddingRelative(columns.glyph, (TITLE_OVER * density).roundToInt(), columns.side, (TITLE_UNDER * density).roundToInt())
        titles += title
        addLine(title)
    }

    override fun color(look: Look) {
        line.color = MenuInk.line[look]
        titles.forEach { it.setTextColor(MenuInk.quiet[look]) }
        head?.color(look)
        rows.forEach { it.second.color(look) }
        invalidate()
    }

    override fun row(item: MenuItem) = rows.firstOrNull { it.first === item }?.second
    override fun itemAt(x: Float, y: Float) = rows.firstOrNull { (item, row) -> x >= row.left && x < row.right && y >= row.top && y < row.bottom && item.isEnabled }?.first
    /** The row that a list starts at: in one that starts at its foot the last. */
    override val firstForKeys: View? get() = (if (startsAtFoot) rows.asReversed() else rows).firstOrNull { it.first.isEnabled }?.second

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val wide = MeasureSpec.getSize(widthMeasureSpec)
        var high = 2 * (END * density).roundToInt() + firsts.size * between
        for (line in lines) {
            across(line).forEachIndexed { at, view -> view.measure(MeasureSpec.makeMeasureSpec(edge(at + 1, line, wide) - edge(at, line, wide), MeasureSpec.EXACTLY), free) }
            high += line.maxOf { it.measuredHeight }
        }
        setMeasuredDimension(wide, high)
    }

    /** From the left. */
    private fun across(line: List<View>) = if (layoutDirection == LAYOUT_DIRECTION_RTL) line.asReversed() else line
    /** Where the cell [at] begins and the one before it ends, so that each pixel of a line is somebody's. */
    private fun edge(at: Int, line: List<View>, wide: Int) = wide * at / line.size

    private val between get() = (BETWEEN * density).roundToInt()

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        var y = (END * density).roundToInt()
        for (line in lines) {
            if (line.first() in firsts) y += between
            val high = line.maxOf { it.measuredHeight }
            across(line).forEachIndexed { at, view ->
                val x = edge(at, line, right - left)
                view.layout(x, y, x + view.measuredWidth, y + high)
            }
            y += high
        }
    }

    override fun onDraw(canvas: Canvas) {
        val thick = Edge.pixels(density)
        val side = SIDE * density
        for (first in firsts) {
            val y = (first.top - between / 2f - thick / 2f).roundToInt().toFloat()
            canvas.drawRect(side, y, width - side, y + thick, line)
        }
    }

    internal companion object {
        /** In dp: the lines' distance from the card's sides, the card's ends, what a line between two sections takes, and a title's room over and under it. */
        const val SIDE = 24f
        const val END = 10f
        const val BETWEEN = 21f
        const val TITLE_OVER = 8f
        const val TITLE_UNDER = 11f
    }
}

/** Where the parts of a page's rows begin, in pixels from the side that is read first. The check mark's column is as wide as the mark, which grows with the words. */
internal class MenuColumns(context: Context, hasChecks: Boolean, hasGlyphs: Boolean) {
    private val density = context.resources.displayMetrics.density
    private val glyphSide = GlyphSize.Row.pixels(context)
    val side = (MenuRows.SIDE * density).roundToInt()
    val checkSide = (glyphSide * CHECK_SHARE).roundToInt()
    /** It lies a little outside the line's end, which keeps the signs near it. */
    val check = side - (CHECK_OUT * density).roundToInt()
    val glyph = side + if (hasChecks) (CHECKS * density).roundToInt().coerceAtLeast(check + checkSide - side + (LEAST * density).roundToInt()) else 0
    /** A column of 32 dp, and more only where the sign has grown out of it. */
    val glyphMiddle = glyph + maxOf((GLYPHS * density).roundToInt(), glyphSide) / 2
    val words = if (hasGlyphs) glyph + maxOf((GLYPHS * density).roundToInt(), glyphSide) + (AFTER_GLYPH * density).roundToInt() else glyph

    private companion object {
        /** In dp, but for the first. */
        const val CHECK_SHARE = 0.5f
        const val CHECK_OUT = 2f
        const val CHECKS = 15f
        const val GLYPHS = 32f
        const val AFTER_GLYPH = 8f
        const val LEAST = 2f
    }
}

/**
 * A row: a check mark, a glyph, words of up to two lines and a second line, and the mark of a row that leads on.
 *
 * @param isUpright one of several in a line: its glyph over its words
 */
@SuppressLint("ViewConstructor")
internal class MenuRow(
    context: Context, title: String, subtitle: String?, private val symbol: Glyph?, hasChecks: Boolean, hasGlyphs: Boolean, private val leads: Boolean,
    private val isUpright: Boolean = false,
) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val words = text(title, if (isUpright) TextStyle.Footnote else TextStyle.Body)
    private val more = subtitle?.let { text(it, TextStyle.Footnote) }
    private val glyph = symbol?.load(context, GlyphSize.Row)
    private val arrow = if (leads) Glyph.Disclosure.load(context, GlyphSize.Disclosure) else null
    private val glyphSide = GlyphSize.Row.pixels(context)
    private val arrowSide = GlyphSize.Disclosure.pixels(context)
    private val check = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val checkPath = Path()

    private var isOn: Boolean? = null
    private var isDestructive = false
    /** The title of a page, which leads back to the one above. */
    var isHead = false
        set(value) {
            field = value
            words.setTextStyle(if (value) TextStyle.Headline else TextStyle.Body)
        }
    private var identifier: String? = null

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
        addView(words)
        more?.let(::addView)
    }

    private fun text(said: String, style: TextStyle) = TextView(context).apply {
        setTextStyle(style)
        text = said
        maxLines = if (isLargestText(resources)) 4 else 2
        ellipsize = TextUtils.TruncateAt.END
        textAlignment = if (isUpright) TEXT_ALIGNMENT_CENTER else TEXT_ALIGNMENT_VIEW_START
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** [Menu.hasAccentSigns] */
    var hasAccentSign = false

    /** What [item] says now. Its glyph and whether it has a second line are the view's own. */
    fun show(item: MenuItem, chosen: () -> Unit) {
        words.text = item.title
        more?.text = item.subtitle
        isEnabled = item.isEnabled
        isOn = (item as? MenuItem.Action)?.isOn
        isDestructive = (item as? MenuItem.Action)?.isDestructive == true
        identifier = item.id
        contentDescription = item.spoken
        setOnClickListener { chosen() }
    }

    fun color(look: Look) {
        val ink = when {
            !isEnabled -> MenuInk.dimmed
            isDestructive -> MenuInk.destructive
            else -> MenuInk.words
        }[look]
        words.setTextColor(ink)
        more?.setTextColor(MenuInk.quiet[look])
        glyph?.setTint(if (hasAccentSign && isEnabled) Palette.accentOnPaper[look] else ink)
        arrow?.setTint(ink)
        check.color = ink
        background = StateListDrawable().apply {
            val on = ColorDrawable(Palette.pressed[look])
            addState(intArrayOf(android.R.attr.state_pressed), on)
            addState(intArrayOf(android.R.attr.state_focused), on)
            setExitFadeDuration(Motion.quick.duration.inWholeMilliseconds.toInt())
        }
        invalidate()
    }

    private val isMirrored get() = layoutDirection == LAYOUT_DIRECTION_RTL
    private val columns = MenuColumns(context, hasChecks, hasGlyphs)
    private val side get() = columns.side
    private val gap get() = (Spacing.m * density).roundToInt()
    private val checkSide get() = columns.checkSide
    private val before get() = if (isUpright) gap / 2 else columns.words
    private val after get() = if (isUpright) gap / 2 else side + if (leads) arrowSide + gap else 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val across = MeasureSpec.getSize(widthMeasureSpec)
        val room = MeasureSpec.makeMeasureSpec(maxOf(0, across - before - after), MeasureSpec.EXACTLY)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        words.measure(room, free)
        more?.measure(room, free)
        val high = words.measuredHeight + (more?.measuredHeight ?: 0) + over
        setMeasuredDimension(across, maxOf((least * density).roundToInt(), high + 2 * (UPRIGHT * density).roundToInt()))
    }

    /** A finger that explores with TalkBack gets Android's whole size. */
    private val least = if (context.getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) Metrics.tapTarget else ROW

    /** What the glyph takes over the words. */
    private val over get() = if (isUpright && glyph != null) glyphSide + (Spacing.xs * density).roundToInt() else 0

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (isUpright) {
            // From the top: where one name takes two lines, the glyphs of its neighbours stay beside its own.
            val y = (UPRIGHT * density).roundToInt()
            val x = (width - glyphSide) / 2
            glyph?.setBounds(x, y, x + glyphSide, y + glyphSide)
            words.layout(before, y + over, before + words.measuredWidth, y + over + words.measuredHeight)
            return
        }
        val x = if (isMirrored) after else before
        val high = words.measuredHeight + (more?.measuredHeight ?: 0)
        var y = (height - high) / 2
        words.layout(x, y, x + words.measuredWidth, y + words.measuredHeight)
        y += words.measuredHeight
        more?.layout(x, y, x + more.measuredWidth, y + more.measuredHeight)
        val middle = height / 2
        val glyphFrom = columns.glyphMiddle - glyphSide / 2
        glyph?.run {
            val start = if (isMirrored) width - glyphFrom - glyphSide else glyphFrom
            setBounds(start, middle - glyphSide / 2, start + glyphSide, middle - glyphSide / 2 + glyphSide)
        }
        arrow?.run {
            val start = if (isMirrored) side else width - side - arrowSide
            setBounds(start, middle - arrowSide / 2, start + arrowSide, middle - arrowSide / 2 + arrowSide)
        }
        // A check mark reads the same way in every language.
        val wide = checkSide.toFloat()
        val start = (if (isMirrored) width - columns.check - checkSide else columns.check).toFloat()
        checkPath.rewind()
        checkPath.moveTo(start + wide * 0.08f, middle + wide * 0.05f)
        checkPath.lineTo(start + wide * 0.36f, middle + wide * 0.36f)
        checkPath.lineTo(start + wide * 0.92f, middle - wide * 0.36f)
        check.strokeWidth = wide * 0.14f
    }

    override fun onDraw(canvas: Canvas) {
        glyph?.draw(canvas)
        arrow?.draw(canvas)
        if (isOn == true) canvas.drawPath(checkPath, check)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (contentDescription == null) info.text = listOfNotNull(words.text, more?.text).joinToString(", ")
        info.viewIdResourceName = identifier
        info.isHeading = isHead
        isOn?.let {
            info.isCheckable = true
            // Its successor is of API 36.
            @Suppress("DEPRECATION")
            info.isChecked = it
        }
    }

    private companion object {
        /** In dp: the least height of a row, as the iPhone's, and the room over and under the words. */
        const val ROW = 42f
        const val UPRIGHT = 10f
    }
}
