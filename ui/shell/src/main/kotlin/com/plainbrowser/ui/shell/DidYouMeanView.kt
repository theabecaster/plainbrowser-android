package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.plainbrowser.platform.strings.R.string
import com.plainbrowser.ui.designsystem.Edge
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Metrics
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Radius
import com.plainbrowser.ui.designsystem.Serif
import com.plainbrowser.ui.designsystem.Spacing
import com.plainbrowser.ui.designsystem.TextStyle
import com.plainbrowser.ui.designsystem.followLook
import com.plainbrowser.ui.designsystem.setTextStyle
import kotlin.math.roundToInt

/** Where a typed address cannot be found, but a site that it likely meant can: those sites as large rows, a search for what was typed, and Reload. */
@SuppressLint("ViewConstructor")
class DidYouMeanView(context: Context) : StatePaper(context) {
    /**
     * @property tried the host that cannot be found
     * @property hosts the best one first
     * @property query what the person typed
     */
    class Content(val tried: String, val hosts: List<String>, val query: String, val pick: (String) -> Unit, val search: () -> Unit, val reload: () -> Unit)

    private val caption = TextView(context).apply {
        setTextStyle(TextStyle.Subheadline)
        followLook { setTextColor(Palette.inkSecondary[it]) }
    }
    private val headline = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, TextStyle.Title2.sp)
        setText(string.s_did_you_mean_68fe7217)
        isAccessibilityHeading = true
        followLook { setTextColor(Palette.ink[it]) }
        Serif.load(context) { typeface = Serif.face(textSize / resources.displayMetrics.density) }
    }
    private val sites = card()
    private val searches = row(R.id.didYouMeanSearch, Glyph.Search)
    private val reloads = row(R.id.didYouMeanReload, Glyph.Retry).apply { setText(string.s_reload_bdc090ec) }

    init {
        id = R.id.didYouMean
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(caption)
            addView(headline, below(Spacing.xs))
            addView(sites, below(Spacing.l))
            addView(card().apply { fill(this, listOf(searches, reloads)) }, below(Spacing.xl))
        }
        addView(object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                column.layoutParams.width = minOf(MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight, pixels(MOST_WIDE))
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            gravity = Gravity.CENTER
            // The iPhone's stands three steps above the middle.
            setPadding(pixels(Spacing.l), pixels(Spacing.xl), pixels(Spacing.l), pixels(Spacing.xl * 7))
            addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT))
        })
    }

    fun show(content: Content) {
        caption.text = context.getString(string.s_plain_cant_find_9d85351e, content.tried)
        fill(sites, content.hosts.map { host ->
            row(R.id.didYouMeanSite, null).apply {
                val changed = changed(content.tried, host)
                followLook { look ->
                    text = SpannableString(host).apply { changed?.let { setSpan(ForegroundColorSpan(Palette.accentOnPaper[look]), it.first, it.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) } }
                }
                setOnClickListener { content.pick(host) }
            }
        })
        searches.text = context.getString(string.s_search_for_3f1382c6, content.query)
        searches.setOnClickListener { content.search() }
        reloads.setOnClickListener { content.reload() }
    }

    private fun below(space: Float) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = pixels(space) }

    private fun card() = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipToOutline = true
        val edge = Edge.pixels(resources.displayMetrics.density)
        setPadding(edge, edge, edge, edge)
        followLook {
            background = GradientDrawable().apply {
                cornerRadius = pixels(Radius.large).toFloat()
                setColor(Palette.paperCard[it])
                setStroke(edge, Palette.paperHairline[it])
            }
        }
    }

    private fun fill(card: LinearLayout, rows: List<Button>) {
        card.removeAllViews()
        rows.forEachIndexed { at, row ->
            if (at > 0) card.addView(
                View(context).apply { followLook { setBackgroundColor(Palette.paperHairline[it]) } },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Edge.pixels(resources.displayMetrics.density)).apply { marginStart = pixels(Spacing.l) },
            )
            card.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    /** @param glyph of an action. A site has none, and leads on instead */
    private fun row(id: Int, glyph: Glyph?) = Button(context).apply {
        this.id = id
        setTextStyle(if (glyph == null) TextStyle.Headline else TextStyle.Body)
        isAllCaps = false
        stateListAnimator = null
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        textAlignment = TEXT_ALIGNMENT_VIEW_START
        minHeight = pixels(Metrics.rowHeight)
        setPadding(pixels(Spacing.l), pixels(Spacing.m), pixels(Spacing.l), pixels(Spacing.m))
        compoundDrawablePadding = pixels(Spacing.m)
        val size = if (glyph == null) GlyphSize.Disclosure else GlyphSize.Row
        val drawn = (glyph ?: Glyph.Disclosure).load(context, size).apply { size.pixels(context).let { setBounds(0, 0, it, it) } }
        if (glyph == null) setCompoundDrawablesRelative(null, null, drawn, null) else setCompoundDrawablesRelative(inColumn(drawn), null, null, null)
        followLook {
            setTextColor(Palette.ink[it])
            drawn.setTint((if (glyph == null) Palette.textTertiary else Palette.accentOnPaper)[it])
            background = StateListDrawable().apply {
                val on = ColorDrawable(Palette.pressed[it])
                addState(intArrayOf(android.R.attr.state_pressed), on)
                addState(intArrayOf(android.R.attr.state_focused), on)
                setExitFadeDuration(Motion.quick.duration.inWholeMilliseconds.toInt())
            }
        }
    }

    /** In the middle of a column that is as wide for every sign, so that the words line up. */
    private fun inColumn(sign: Drawable): Drawable {
        val (width, side) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, COLUMN, resources.displayMetrics).roundToInt() to sign.bounds.width()
        val before = maxOf(0, width - side) / 2
        return InsetDrawable(sign, before, 0, maxOf(0, width - side) - before, 0).apply { setBounds(0, 0, maxOf(width, side), side) }
    }

    internal companion object {
        /** Never a banner over a wide window, in dp. */
        private const val MOST_WIDE = 440f

        /** Of the signs, in sp. */
        private const val COLUMN = 26f

        /** What of [host] is not in [tried], between the start and the end that both share. */
        fun changed(tried: String, host: String): IntRange? {
            val start = tried.commonPrefixWith(host).length
            val end = tried.substring(start).commonSuffixWith(host.substring(start)).length
            return (start until host.length - end).takeIf { !it.isEmpty() }
        }
    }
}
