package com.plainbrowser.ui.designsystem

import android.graphics.Path
import android.graphics.RectF
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.glassGoldInk
import com.plainbrowser.core.browsercore.glassLightOverDark
import com.plainbrowser.core.browsercore.glassRimInk
import com.plainbrowser.core.browsercore.glassRimInkByDay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/**
 * The light at the edge of glass over a page. The iPhone's is the system's own: these are the numbers of its pictures (docs/decisions.md, "The phone's bar").
 * White falls in from the top and the bottom edge and is gone after a few dp; at a capsule's sides there is little of it, and a fine shade marks the end.
 *
 * @property light its colour: by night the page's own light is added to the glass, which looks a little blue on it
 * @property most the white at the very edge, and [fall] the dp in which it falls to a third of that
 * @property side what is left of it at half the height
 * @property shade the colour of the line along the edge, with its ink at half the height and at the top, and [line] its width in dp
 * @property shadow the ink of what is around it, black or the light that glass gives off ([around]), [shadowSoft] dp wide and [shadowDown] dp lower: dark glass has a tight dark one, light glass a wide one that is hardly seen
 */
internal class GlassLight private constructor(
    val light: Int, private val most: Double, private val fall: Double, private val side: Double,
    val shade: Int, private val shadeAtSide: Double, private val shadeAtTop: Double, val line: Float,
    val around: Int, val shadow: Double, val shadowSoft: Float, val shadowDown: Float,
) {
    /** @param depth in dp from the edge */
    fun ink(depth: Double): Double = most * exp(-depth / fall)

    /** How much of [ink] there is at this part of the height. */
    fun share(part: Double): Double = side + (1 - side) * abs(2 * part - 1).pow(2)

    fun shadeInk(part: Double): Double = shadeAtSide + (shadeAtTop - shadeAtSide) * abs(2 * part - 1).pow(2)

    companion object {
        /** Beyond this many dp nothing of it is seen. */
        const val DEPTH = 6.0
        /** The iPhone draws its glass this much larger than the control, in dp. */
        const val BEYOND = 1f / 3

        private const val GOLD = 0x8C6E14

        private val day = GlassLight(
            0xFFFFFF, FixedChoices.glassRimInkByDay, fall = 1.4, side = 0.15, shade = GOLD, shadeAtSide = 0.27, shadeAtTop = 0.115, line = 1f / 3,
            around = 0, shadow = 0.04, shadowSoft = 6f, shadowDown = 3f,
        )
        private val night = GlassLight(
            0xE4FAFF, FixedChoices.glassRimInk, fall = 1.6, side = 0.7, shade = 0x000000, shadeAtSide = 0.15, shadeAtTop = 0.0, line = 1f / 3,
            around = 0, shadow = 0.36, shadowSoft = 2.7f, shadowDown = 0f,
        )
        private val dayOverDark = GlassLight(
            GOLD, FixedChoices.glassGoldInk, fall = 2.4, side = 1.0, shade = GOLD, shadeAtSide = 0.5, shadeAtTop = 0.5, line = 1f / 3,
            around = 0xFFFFFF, shadow = 0.3, shadowSoft = 2.7f, shadowDown = 0f,
        )
        /** The iPhone's takes its colour from the ground: bluer than this over paper, nearly white over a grey page. This stands between the two. */
        private val nightOverDark = GlassLight(
            0xACDAFC, FixedChoices.glassRimInk * FixedChoices.glassLightOverDark, fall = 0.9, side = 0.7, shade = 0x000000, shadeAtSide = 0.15, shadeAtTop = 0.0, line = 1f / 3,
            around = 0, shadow = 0.36, shadowSoft = 2.7f, shadowDown = 0f,
        )
        /** Its line is light, not shade, and says most of it. */
        private val coal = GlassLight(
            0xFFFFFF, 0.1, fall = 2.0, side = 0.8, shade = 0xF4F4F4, shadeAtSide = 0.24, shadeAtTop = 0.24, line = 2f / 3, around = 0, shadow = 0.36, shadowSoft = 2.7f, shadowDown = 0f,
        )

        fun of(look: Look, isOverDark: Boolean = false) = when {
            look.isPrivate -> coal
            look.isDark -> if (isOverDark) nightOverDark else night
            else -> if (isOverDark) dayOverDark else day
        }
    }
}

/**
 * The upper half of a capsule's left end. A half circle meets the straight part with a jump of its bend, which an eye sees as a corner; here the straight part
 * begins to bend earlier, as the iPhone's does. A capsule with no room for that has plain half circles, and in between it changes little by little.
 *
 * @property curves x and y of a start and of each curve's two handles and end: from the straight part to the end of the capsule
 * @property reach how far from the end the straight part begins
 */
internal class CapsuleEnd {
    var radius = 0f
        private set
    var reach = 0f
        private set
    val curves = FloatArray(14)

    /** Makes no object: a capsule on its way has another size in each frame. */
    fun fit(width: Float, height: Float): CapsuleEnd {
        radius = maxOf(0f, minOf(width, height) / 2)
        val room = if (radius == 0f) 0f else ((width / 2 - radius) / (SOFT * radius)).coerceIn(0f, 1f)
        // Downwards: an end never takes more than half of the capsule.
        val softness = (room * STEPS + 1e-3f).toInt().toFloat() / STEPS
        reach = radius * (1 + SOFT * softness)
        val turn = JOIN * softness
        val downX = sin(turn)
        val downY = cos(turn)
        val joinX = radius * (1 - downX)
        val joinY = radius * (1 - downY)
        val lead = LEAD * softness * radius
        val handle = 4f / 3 * tan(((PI / 2).toFloat() - turn) / 4) * radius
        put(0, reach, 0f)
        put(2, reach - FLAT * softness * radius, 0f)
        put(4, joinX + lead * downY, joinY - lead * downX)
        put(6, joinX, joinY)
        put(8, joinX - handle * downY, joinY + handle * downX)
        put(10, 0f, radius - handle)
        put(12, 0f, radius)
        return this
    }

    private fun put(at: Int, x: Float, y: Float) {
        curves[at] = x
        curves[at + 1] = y
    }

    companion object {
        /** The room that the softer way takes, in radii. */
        private const val SOFT = 0.45f
        /** From here on it is the circle's: measured from its top, 46 degrees. */
        private const val JOIN = 0.8f
        private const val FLAT = 0.55f
        private const val LEAD = 0.4f
        /** Its softness goes in steps, so that a capsule that grows needs few drawings of its ends. */
        private const val STEPS = 6

        fun of(width: Float, height: Float) = CapsuleEnd().fit(width, height)
    }
}

/** Adds a capsule as glass has it, for what is drawn over one. @param inset in pixels, from [area]'s sides */
fun Path.addCapsule(area: RectF, inset: Float = 0f) = add(GlassShape.Capsule, area, inset, density = 1f)

/** The outline of a capsule whose size changes from frame to frame: it makes no object for a new one. */
class CapsuleLine {
    val path = Path()
    private val end = CapsuleEnd()

    /** @param inset in pixels, from each side of a capsule that begins at 0, 0 */
    fun fit(width: Float, height: Float, inset: Float = 0f) {
        path.rewind()
        val right = width - inset
        val bottom = height - inset
        if (right > inset && bottom > inset) path.addCapsule(inset, inset, right, bottom, end.fit(right - inset, bottom - inset))
    }
}

/** Adds a capsule, or a rectangle with this shape's corners. */
internal fun Path.add(shape: GlassShape, area: RectF, inset: Float, density: Float, end: CapsuleEnd = CapsuleEnd()) {
    val left = area.left + inset
    val top = area.top + inset
    val right = area.right - inset
    val bottom = area.bottom - inset
    if (right <= left || bottom <= top) return
    if (shape is GlassShape.Rounded) {
        val corner = maxOf(0f, shape.corner(area.width(), area.height(), density) - inset)
        return addRoundRect(left, top, right, bottom, corner, corner, Path.Direction.CW)
    }
    addCapsule(left, top, right, bottom, end.fit(right - left, bottom - top))
}

private fun Path.addCapsule(left: Float, top: Float, right: Float, bottom: Float, end: CapsuleEnd) {
    val c = end.curves
    fun corner(x: Float, y: Float, across: Int, down: Int, isBack: Boolean) {
        fun px(at: Int) = x + across * c[at]
        fun py(at: Int) = y + down * c[at + 1]
        if (isBack) {
            lineTo(px(12), py(12))
            cubicTo(px(10), py(10), px(8), py(8), px(6), py(6))
            cubicTo(px(4), py(4), px(2), py(2), px(0), py(0))
        } else {
            lineTo(px(0), py(0))
            cubicTo(px(2), py(2), px(4), py(4), px(6), py(6))
            cubicTo(px(8), py(8), px(10), py(10), px(12), py(12))
        }
    }
    moveTo(left, top + end.radius)
    corner(left, top, 1, 1, isBack = true)
    corner(right, top, -1, 1, isBack = false)
    corner(right, bottom, -1, -1, isBack = true)
    corner(left, bottom, 1, -1, isBack = false)
    close()
}
