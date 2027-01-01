package com.plainbrowser.ui.tabgallery

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Serif
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A site's sign on a card (SiteIconView.swift): its letter on a plate, as long as the site's own icon is not there; a glyph where there is no site. It is drawn, not a view: a card
 * shows two, and a scroll makes neither again.
 *
 * @param side of the square it may fill, in dp
 * @param iconSide of the icon in it, in dp
 */
internal class SiteIcon(private val context: Context, side: Double, iconSide: Double) {
    private val density = context.resources.displayMetrics.density
    private val plate = (min(side, iconSide + max(2.0, rounded(iconSide * FixedChoices.siteIconPlateMargin)) * 2) * density).toFloat()
    private val corner = rounded(plate / density * FixedChoices.siteIconCornerShare).toFloat() * density
    private val letterSize = rounded(iconSide * LETTER_SHARE).toFloat()
    private val glyphSize = GlyphSize.inDisc(letterSize)
    val side = (side * density).toFloat()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = letterSize * density
        textAlign = Paint.Align.CENTER
    }
    private var letter: String? = null
    private var glyph: Glyph? = null
    private var drawing: Drawable? = null

    fun show(tab: GalleryTab) {
        letter = siteLetter(tab.host)
        val next = when {
            letter != null -> null
            tab.isPrivate -> Glyph.PrivateBrowsing
            tab.url == null -> Glyph.Search
            else -> Glyph.Website
        }
        if (next == glyph) return
        glyph = next
        drawing = next?.load(context, glyphSize)
    }

    fun draw(canvas: Canvas, x: Float, y: Float, look: Look) {
        val (middleX, middleY) = x + side / 2 to y + side / 2
        val color = Palette.inkSecondary[look]
        letter?.let {
            fill.color = Palette.iconLetterFill[look]
            canvas.drawRoundRect(middleX - plate / 2, middleY - plate / 2, middleX + plate / 2, middleY + plate / 2, corner, corner, fill)
            ink.color = color
            ink.typeface = Serif.face(letterSize)
            canvas.drawText(it, middleX, middleY - (ink.ascent() + ink.descent()) / 2, ink)
        }
        drawing?.let {
            val half = glyphSize.pixels(context) / 2
            it.setTint(color)
            it.setBounds(middleX.roundToInt() - half, middleY.roundToInt() - half, middleX.roundToInt() + half, middleY.roundToInt() + half)
            it.draw(canvas)
        }
    }

    private companion object {
        /** The letter's size as a share of the icon's side. */
        const val LETTER_SHARE = 0.74
    }
}
