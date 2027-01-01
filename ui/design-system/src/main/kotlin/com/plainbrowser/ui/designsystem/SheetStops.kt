package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.FixedChoices
import kotlin.math.abs
import kotlin.math.roundToInt

/** Where a sheet can rest. */
enum class SheetStop {
    /** Half of the window. */
    Medium,
    /** All of its room. */
    Large,
    /** As high as its content. */
    Fitted,
}

/**
 * The places of a sheet's top edge, in pixels from the top of the window, and where it goes from a finger (docs/plan/03, 2.6 item 2).
 *
 * @param top the highest place a sheet may have
 * @param content the height of a fitted sheet, its foot included
 * @param isCard a card in the middle of a wide window: it has one place, [top], and is as high as [content]
 * @param gap what it keeps free under its foot where it rests
 */
internal class SheetStops(private val window: Float, private val top: Float, private val kinds: List<SheetStop>, content: Float?, private val density: Float, private val isCard: Boolean = false,
    private val form: SheetForm = SheetForm.Edge, private val gap: Float = 0f,
) {
    private val fitted = maxOf(top, window - gap - (content ?: window))
    /** Its highest place. */
    val highest = kinds.minOf(::place)
    private val lowest = kinds.maxOf(::place)

    /** The content is laid out this high, whichever stop it is at. */
    val height = if (isCard) content ?: (window - top) else window - gap - highest

    /** How much of a floating one's paper shows with its edge [at] a place. Its foot never leaves its rest upward: pulled past its height it grows. */
    fun shown(at: Float) = maxOf(height, window - gap - at)

    /** A whole pixel: between two, every line and letter in the sheet would be blurred. */
    fun place(stop: SheetStop): Float = (if (isCard) top else when (stop) {
        SheetStop.Medium -> maxOf(top, window * MEDIUM)
        SheetStop.Large -> top
        SheetStop.Fitted -> fitted
    }).roundToInt().toFloat()

    /** How much of the content lies under the window's edge at [stop]. */
    fun under(stop: SheetStop) = if (isCard) 0f else place(stop) - highest

    /** Only what a finger throws bounces. */
    fun spring(speed: Float) = Motion.sidePaneSettle(isFlick(speed))

    fun isFlick(speed: Float) = abs(speed) >= FixedChoices.searchSheetFlickVelocity * density

    /**
     * The finger lets go with the edge [at] a place, at a [speed] in pixels a second, down being more. A flick goes on to the next stop its way; a slow one
     * goes to the nearest.
     *
     * @return null: it closes
     */
    fun release(at: Float, speed: Float, canClose: Boolean): SheetStop? {
        val nearest = kinds.minBy { abs(place(it) - at) }
        val lowestStop = kinds.maxBy(::place)
        val to = when {
            speed >= STRONG * density -> null
            isFlick(speed) && speed > 0 -> kinds.filter { place(it) > at }.minByOrNull(::place)
            isFlick(speed) -> kinds.filter { place(it) < at }.maxByOrNull(::place) ?: nearest
            at > (lowest + window) / 2 -> null
            else -> nearest
        }
        return to ?: if (canClose) null else lowestStop
    }

    /**
     * How far past an end a spring has the edge [at] a place that no finger could pull it to; up is less than 0, and 0 is within a finger's reach. Caught there
     * it has its end there for that finger: it stays, comes back with the finger, and resists from there on.
     */
    fun farOut(at: Float, canClose: Boolean): Float {
        val most = resisted(window)
        return if (highest - at > most) at - highest else if (at - lowest > most && !canClose) at - lowest else 0f
    }

    private fun upper(out: Float) = highest + minOf(out, 0f)
    private fun lower(out: Float) = lowest + maxOf(out, 0f)

    /** Where the edge goes when the finger would have it at [to]: past an end it follows less and less. [out]: [farOut] of where it was caught. */
    fun follow(to: Float, canClose: Boolean, out: Float = 0f): Float = when {
        to < upper(out) -> upper(out) - resisted(upper(out) - to)
        to > lower(out) && !canClose -> lower(out) + resisted(to - lower(out))
        else -> to
    }

    /** What the finger wants of an edge that is [at] a place: [follow] turned round. A sheet that is caught past an end stays where it is. */
    fun wanted(at: Float, canClose: Boolean, out: Float = 0f): Float = when {
        at < upper(out) -> upper(out) - unresisted(upper(out) - at)
        at > lower(out) && !canClose -> lower(out) + unresisted(at - lower(out))
        else -> at
    }

    /** How fast the paper goes under a finger of this [speed] that wants the edge at [to]: past an end it is the slower one. */
    fun speed(to: Float, speed: Float, canClose: Boolean, out: Float = 0f): Float {
        val past = if (to < upper(out)) upper(out) - to else if (to > lower(out) && !canClose) to - lower(out) else return speed
        return speed * soft * give / ((past + soft) * (past + soft))
    }

    private val give = form.give * density
    private val soft = give * form.stiffness

    private fun resisted(by: Float): Float = give * by / (by + soft)

    private fun unresisted(by: Float): Float = soft * by / (give - by)

    /** A finger finds the same ends, and the same give past them. */
    fun endsAs(other: SheetStops) = highest == other.highest && lowest == other.lowest && give == other.give && soft == other.soft

    /** From the one stop to the other it moves. All stops of a card are one place. */
    fun differs(one: SheetStop, other: SheetStop) = one in kinds && other in kinds && place(one) != place(other)

    /** The share of its whole ink that the scrim has. */
    fun dim(at: Float) = ((window - at) / (window - lowest)).coerceIn(0f, 1f)

    /** Under a Back that is held: down from [rest] by at most a quarter of what shows of it. */
    fun back(rest: Float, progress: Float) = rest + progress * BACK * minOf(height, window - rest)

    companion object {
        /** In dp: what a sheet at its highest leaves free under the system's bar. */
        const val TOP_GAP = 10f
        private const val MEDIUM = 0.5f
        private const val BACK = 0.25f
        /** In dp a second. From here on the finger throws it out of the window, past any stop. */
        private const val STRONG = 4000f
    }
}

/**
 * The room under a sheet's content for the keyboard, in pixels (`KeyboardFittingSheet` in FeatureUI/KeyboardReveal.swift). The content is laid out once
 * for each move of the keyboard, and never under a finger that drags the sheet: that is one picture that moves.
 */
internal class SheetFoot(private val set: (Int) -> Unit) {
    private var now = 0
    private var next = 0

    var isDragged = false
        set(value) {
            field = value
            settle()
        }

    /** What the keyboard will cover once its move is over. */
    fun keyboard(covers: Int) {
        next = covers
        settle()
    }

    /** The sheet leaves: no keyboard, no finger, and nothing is set for it. */
    fun end() {
        next = 0
        now = 0
        isDragged = false
    }

    private fun settle() {
        if (isDragged || next == now) return
        now = next
        set(next)
    }
}

/**
 * How far the finger went and nothing has followed yet, in pixels, down being more. A list says by itself how much it hands on to its sheet, and that can
 * be wrong: under touches without a source Android's `ScrollView` counted the sheet's own way again at each event, and sent it ten screens down. So the
 * sheet takes no more than this. What the list scrolled by itself is taken off too.
 */
internal class FingerTravel {
    private var at = 0f
    private var left = 0f

    fun down(y: Float) {
        at = y
        left = 0f
    }

    fun moved(y: Float) {
        val by = y - at
        at = y
        left = if (by * left < 0) by else left + by
    }

    /** Another finger is the first now, and stands at [y]. */
    fun goesOnAt(y: Float) { at = y }

    fun lifted() { left = 0f }

    /** @return how much of [by] the finger went */
    fun spend(by: Float): Float {
        val given = if (by > 0) by.coerceIn(0f, maxOf(left, 0f)) else by.coerceIn(minOf(left, 0f), 0f)
        left -= given
        return given
    }

    /** What the sheet goes up, and how many whole pixels the list may not have. */
    class Rise(val way: Float, val taken: Int)

    /**
     * A list asks its sheet first as the finger goes up by [asked], and the sheet has [room] to rise. While that is enough the list gets none of it: it counts
     * whole pixels from its own top, which moves with the sheet, so it asks for a little more than the finger went, and would creep by that.
     */
    fun rise(asked: Int, room: Float) = Rise(-spend(-minOf(asked.toFloat(), room)), if (asked <= room) asked else room.roundToInt())
}
