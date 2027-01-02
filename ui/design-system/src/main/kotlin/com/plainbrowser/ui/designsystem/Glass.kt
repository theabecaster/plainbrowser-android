package com.plainbrowser.ui.designsystem

import android.os.PowerManager
import kotlin.math.roundToInt

/** How glass is made (docs/plan/03, 2.5 item 1), the clearest first. */
enum class GlassTier {
    /** What lies behind is Plain's own drawing: it is blurred and shows through the tint. One pass of the graphics chip for each piece of glass. */
    Blur,
    /** A page lies behind, which is the engine's own picture and cannot be blurred steadily: a firm tint, a [ChromeScrim] under it and light at its edge ([GlassLight]). */
    Frost,
    /** Nothing shows through. */
    Opaque,
}

/**
 * What the phone allows. Each of these makes glass opaque, as Reduce Transparency does on the iPhone: blurs turned off or not there, Battery Saver, a
 * phone that is slowed down by its heat, and higher contrast, which is a view's own [Look].
 */
internal data class GlassConditions(val blursAcrossWindows: Boolean, val savesBattery: Boolean, val heat: Int, val isForcedOpaque: Boolean) {
    fun tier(hasBackdrop: Boolean, isHighContrast: Boolean) = when {
        isForcedOpaque || isHighContrast || !blursAcrossWindows || savesBattery || heat >= PowerManager.THERMAL_STATUS_SEVERE -> GlassTier.Opaque
        hasBackdrop -> GlassTier.Blur
        else -> GlassTier.Frost
    }
}

/**
 * The tint of a floating control over a page, which Android cannot blur there: nearly nothing shows through the iPhone's own glass either. These are the colours that
 * glass has in a picture (docs/decisions.md, "The phone's bar"), not the tints that go into it, which are [Palette]'s.
 */
internal object Frost {
    val tint = PlainColor.of(light = Palette.cardGlassTint, dark = PlainColor.of(0x0B2235, 0.97))
    val privateTint = Palette.coalRaised.thinned(0.99)
    /** Over a ground that is dark and blurred: the iPhone's shows some of it. */
    val onPaper = PlainColor.of(light = Palette.glassTintOnPaper, dark = PlainColor.of(0x223D52, 0.97))
    val privateOnPaper = PlainColor.of(0x242424, 0.97)
    /** A card of sentences: by day it asks over a dark page, and by night over a light one. */
    val card = PlainColor.of(light = PlainColor.of(0xF7D788, 0.98), dark = PlainColor.of(0x213C50, 0.97))
}

/** The search over a page: opaque, as the iPhone's look in a picture (docs/decisions.md, "The address field"). [Palette] has the tints that go into those. */
object SearchGround {
    /** Over Plain's own paper, and over a page with a dark ground. */
    val card = card(night = 0x152939)
    /** Over a page with a light ground, which shows through the iPhone's at night. By day and in private that is one step, and ours has one colour. */
    val cardOverLight = card(night = 0x1C2F3E)
    private fun card(night: Int) = PlainColor.each {
        if (it.isPrivate) Palette.coal[it] else if (it.isHighContrast) Palette.sheetTint[it] else PlainColor.rgb(if (it.isDark) night else 0xFCF9F3)
    }
    val field = PlainColor.outside(PlainColor.of(light = PlainColor.of(0xFFF6E6), dark = PlainColor.of(0x0B2235)), Palette.coalRaised)
    /** Every sign at the field's end that has no accent: the system's quiet colour as the iPhone's glass shows it there, and in higher contrast as it is. */
    val sign = PlainColor.each {
        if (it.isHighContrast) Palette.textSecondary[it] else PlainColor.rgb(if (it.isPrivate) 0x6E6E6E else if (it.isDark) 0x597080 else 0x999080)
    }
}

/** The colour mixed into glass, by what it floats over. */
enum class GlassTint(
    private val clear: PlainColor, private val firm: PlainColor, private val private: PlainColor, private val firmPrivate: PlainColor = private,
) {
    /** A floating control. */
    Control(Palette.glassTint, Frost.tint, Palette.privateGlassTint, Frost.privateTint),
    /** Glass over the paper itself, where the full tint doubles the paper and reads as gold. The paper is plain, so it needs no firmer one. */
    OnPaper(Palette.glassTintOnPaper, Frost.onPaper, Palette.privateGlassTintOnPaper, Frost.privateOnPaper),
    /** A card of sentences. */
    Card(Palette.cardGlassTint, Frost.card, Palette.privateGlassTint, Frost.privateTint),
    /** The band across the top of a wide screen. */
    Band(Palette.bandGlassTint, Palette.cardGlassTint, Palette.privateBandGlassTint);

    internal fun color(tier: GlassTier, look: Look): Int {
        val isClear = tier == GlassTier.Blur
        val tint = (if (look.isPrivate) (if (isClear) private else firmPrivate) else if (isClear) clear else firm)[look]
        return if (tier == GlassTier.Opaque) tint or (0xFF shl 24) else tint
    }
}

sealed interface GlassShape {
    data object Capsule : GlassShape
    /** @property radius in dp */
    data class Rounded(val radius: Float) : GlassShape

    /** In pixels, never past the half of the shorter side. */
    fun corner(width: Float, height: Float, density: Float): Float {
        val most = minOf(width, height) / 2
        return if (this is Rounded) minOf(radius * density, most) else most
    }
}

/**
 * The edge of glass. Private's glass is black, and over a black page it could not be seen: a lift and a line make the bar one object there
 * (`Glass.setPrivateEdge` in DesignSystem/Glass.swift). The iPhone's glass draws darker than its tint, and the lift makes up for that; ours needs it only where it
 * blurs. Frost has its light and its line in [GlassSkin], and opaque glass keeps them: the bar must not change its form with Battery Saver.
 *
 * In higher contrast one clear line takes their place, 3:1 and more against the glass and against the paper, which have the same colour (WCAG 1.4.11).
 */
internal object GlassEdge {
    private const val LINE = 2f / 3
    private const val CLEAR_LINE = 1f
    /** The ink of each ground, thinned to what 3:1 needs. */
    private val clearInk = PlainColor.outside(
        PlainColor.of(light = PlainColor.of(0x0A2133, 0.55), dark = PlainColor.of(0xFFF6E6, 0.42)), Palette.coalPaper.thinned(0.42),
    )

    fun lift(tier: GlassTier, look: Look) = if (look.isPrivate && tier == GlassTier.Blur) Palette.privateGlassLift[look] else 0
    fun line(look: Look) = if (look.isHighContrast) clearInk[look] else if (look.isPrivate) Palette.privateGlassEdge[look] else 0
    fun width(look: Look, density: Float) = ((if (look.isHighContrast) CLEAR_LINE else LINE) * density).roundToInt().coerceAtLeast(1).toFloat()
    /** Real glass has the page's own light. */
    fun hasLight(tier: GlassTier, look: Look) = tier != GlassTier.Blur && !look.isHighContrast

    /** [color] with its own opacity times [ink]. */
    fun faded(color: Int, ink: Float) = (((color ushr 24) * ink).roundToInt() shl 24) or (color and 0xFFFFFF)
}

/** A colour matrix that makes colours [amount] times as strong and leaves grey as it is. */
internal fun saturation(amount: Float): FloatArray {
    val red = 0.213f * (1 - amount)
    val green = 0.715f * (1 - amount)
    val blue = 0.072f * (1 - amount)
    return floatArrayOf(
        red + amount, green, blue, 0f, 0f,
        red, green + amount, blue, 0f, 0f,
        red, green, blue + amount, 0f, 0f,
        0f, 0f, 0f, 1f, 0f,
    )
}
