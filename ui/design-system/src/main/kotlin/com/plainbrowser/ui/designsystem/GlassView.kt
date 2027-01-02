package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.glassBlur
import com.plainbrowser.core.browsercore.glassSaturation
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The one way to make Plain's glass (`Glass` in DesignSystem/Glass.swift; docs/plan/03, 2.5 item 1): only under floating controls, never glass on glass, and
 * never in cells that scroll. The control's content goes inside. How it is made is [GlassTier]'s, by what lies behind it and what the phone allows.
 *
 * Over a page a [ChromeScrim] lies under it, in the control. Neighbours that belong together are one piece of glass with several [shapes]: one tint, one
 * pass of the blur, and shapes that meet are one. An empty part takes no finger.
 *
 * Over a page it has a soft shadow that falls beyond it, so what holds it does not clip (`clipChildren`).
 */
@SuppressLint("ViewConstructor")
class GlassView(context: Context, private val shape: GlassShape = GlassShape.Capsule, private val tint: GlassTint = GlassTint.Control) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    /** For a frame in which what lies behind cannot be drawn: glass is then opaque, never a thin tint over a sharp picture. */
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lift = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val whole = RectF()
    private val form = Path()
    private val line = Path()
    /** Frost's drawings, one for each piece; empty where the pieces are drawn as one outline. */
    private var skins: List<Pair<RectF, GlassSkin>> = emptyList()
    /** The same pieces in the other light, while [overDark] is on its way. */
    private var otherSkins: List<Pair<RectF, GlassSkin>> = emptyList()
    /** How far the light is that of a dark page: 0 or 1 at rest. */
    private var overDark = 0.0
    private val lightFade = CurveDriver()
    private val stage by lazy { ViewStage(this) }
    /** The view and the shadow around it. */
    private val room = RectF()
    private val leavingInk = Paint()
    private val comingInk = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private var blur: BackdropBlur? = null

    /** With the scroll its size is another one in each frame. */
    private val end = CapsuleEnd()
    private var ownLook = Look.Day

    var tier = GlassTier.Opaque
        private set

    /** Private browsing's glass, with the lift and the line that make it seen on black. */
    var isPrivate = context.isPrivateLook
        set(value) {
            if (field == value) return
            field = value
            remake()
        }

    /** Private's line comes and goes with glass that does. */
    var edgeInk = 1f
        set(value) {
            if (field == value) return
            field = value
            inks()
            invalidate()
        }

    /** How much of the glass shows, with its shadow and as one picture; its content fades for itself. The layer that Android makes for a view's `alpha` ends at the view and cuts the shadow off. */
    var ink = 1f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** What lies behind is dark: then it gives the glass's edge less light, and light glass a golden one. Frost cannot see that for itself. */
    var isOverDark = false
        set(value) {
            if (field == value) return
            field = value
            fadeLight()
        }

    /** Plain's own drawing behind this glass, which is not inside it. Null over a page. */
    var backdrop: GlassBackdrop? = null
        set(value) {
            if (field === value) return
            field = value
            remake()
        }

    /** The pieces of glass in this view's pixels, capsules or with this glass's corners; empty for one as big as the view. */
    var shapes: List<RectF> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            shapeUp()
        }

    /** How far glass without [shapes] reaches past the view at its left and right, in pixels. It may change in each frame of a scroll: nothing is laid out, and Frost draws nothing anew. */
    var outset = 0f
        set(value) {
            if (field == value) return
            field = value
            extent()
            if (skins.isEmpty()) return shapeUp()
            for (at in skins.indices) light(whole, skins[at].first)
            for (at in otherSkins.indices) light(whole, otherSkins[at].first)
            invalidate()
        }

    init {
        setWillNotDraw(false)
        followLook {
            ownLook = it
            remake()
        }
    }

    private val look get() = if (isPrivate) ownLook.inPrivate else ownLook

    /** Some of it may be on the screen: only then is what lies behind kept for it. */
    private var isSeen = false
        set(value) {
            if (field == value) return
            field = value
            if (value) GlassSystem.shared.seen(this)
            remake()
        }

    /** Its window shows, whatever lies over the glass there: signing up anew takes milliseconds of the motion that uncovers it. */
    private var hears = false
        set(value) {
            if (field == value) return
            field = value
            if (value) GlassSystem.shared.add(this) else GlassSystem.shared.remove(this)
            remake()
        }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        hears = visibility == VISIBLE
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        isSeen = isVisible && isAttachedToWindow
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        isSeen = false
        hears = false
    }

    internal fun conditionsChanged() = remake()

    private fun remake() {
        tier = GlassSystem.shared.conditions.tier(backdrop != null, look.isHighContrast)
        val source = backdrop.takeIf { tier == GlassTier.Blur && isSeen }
        if (blur?.source !== source) {
            blur?.end()
            blur = source?.let { BackdropBlur(this, it, density) }
        }
        color()
    }

    private fun color() {
        val look = look
        fill.color = tint.color(tier, look)
        ground.color = tint.color(GlassTier.Opaque, look)
        edge.strokeWidth = GlassEdge.width(look, density)
        inks()
        shapeUp()
    }

    /** What comes and goes with [edgeInk]: opacity alone, no outline. */
    private fun inks() {
        val look = look
        lift.color = GlassEdge.faded(GlassEdge.lift(tier, look), edgeInk)
        edge.color = GlassEdge.faded(GlassEdge.line(look), edgeInk)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        extent()
        color()
    }

    private fun extent() {
        whole.set(-outset, 0f, width + outset, height.toFloat())
        room.set(whole)
        (ceil(GlassSkin.MARGIN * density) + ceil(GlassLight.BEYOND * density)).let { room.inset(-it, -it) }
    }

    /** The outline of all shapes, and the middle of the line along its inside. */
    private fun shapeUp() {
        outline(form, 0f)
        outline(line, edge.strokeWidth / 2)
        light()
        invalidate()
    }

    private fun light() {
        val hasLight = GlassEdge.hasLight(tier, look)
        skins = if (hasLight) skinned(isOverDark) else emptyList()
        otherSkins = if (hasLight && lightFade.isRunning) skinned(!isOverDark) else emptyList()
    }

    /** From the light it has to the one it should have; at once in glass that nobody sees, and with no frame at all where both look the same. */
    private fun fadeLight() {
        val from = overDark
        val to = if (isOverDark) 1.0 else 0.0
        if (!GlassEdge.hasLight(tier, look) || look.isPrivate) {
            lightFade.stop()
            overDark = to
            return light()
        }
        lightFade.run(Motion.crossfadeDuration, Motion.crossfade.curve, stage, completion = ::shapeUp) {
            overDark = from + (to - from) * it
            invalidate()
        }
        if (lightFade.isRunning) shapeUp()
    }

    /** Pieces that meet are one outline, which no drawing for a single piece fits. */
    private fun skinned(isOverDark: Boolean): List<Pair<RectF, GlassSkin>> {
        val pieces = shapes.ifEmpty { listOf(whole) }
        // Glass that has no place yet is not drawn, and a drawing for it would be made for nothing.
        if (pieces.any { it.isEmpty }) return emptyList()
        for ((at, piece) in pieces.withIndex()) for (other in pieces.subList(at + 1, pieces.size)) if (RectF.intersects(piece, other)) return emptyList()
        return pieces.map { piece ->
            val area = lit(piece)
            area to (GlassSkin.of(shape, fill.color, look, isOverDark, area, density) ?: return emptyList())
        }
    }

    /** A piece with the light that falls beyond it. */
    private fun lit(piece: RectF) = RectF().also { light(piece, it) }
    private fun light(piece: RectF, into: RectF) {
        val beyond = (GlassLight.BEYOND * density).roundToInt().toFloat()
        into.set(piece.left - beyond, piece.top - beyond, piece.right + beyond, piece.bottom + beyond)
    }

    /** What this glass will need once it is as big as [piece], for another thread to make while the window is made. */
    fun ahead(piece: RectF): Runnable? = if (GlassEdge.hasLight(tier, look)) GlassSkin.ahead(shape, fill.color, look, isOverDark, lit(piece), density) else null

    private fun outline(path: Path, inset: Float) {
        path.rewind()
        if (shapes.isEmpty()) return path.add(shape, whole, inset, density, end)
        val piece = Path()
        for (area in shapes) {
            piece.rewind()
            piece.add(shape, area, inset, density)
            path.op(piece, Path.Op.UNION)
        }
    }

    private fun draw(skins: List<Pair<RectF, GlassSkin>>, canvas: Canvas) {
        for (at in skins.indices) skins[at].second.draw(canvas, skins[at].first, if (look.isPrivate) edgeInk else 1f)
    }

    override fun onDraw(canvas: Canvas) {
        if (ink == 0f) return
        if (ink == 1f) return drawWhole(canvas)
        val layer = canvas.saveLayerAlpha(room, (ink * 255).roundToInt())
        drawWhole(canvas)
        canvas.restoreToCount(layer)
    }

    private fun drawWhole(canvas: Canvas) {
        if (skins.isNotEmpty()) {
            if (otherSkins.isEmpty()) return draw(skins, canvas)
            // Their inks add up to one, so no more of the page comes through on the way than at its ends.
            val share = if (isOverDark) overDark else 1 - overDark
            val whole = canvas.saveLayer(room, null)
            leavingInk.alpha = ((1 - share) * 255).roundToInt()
            comingInk.alpha = 255 - leavingInk.alpha
            canvas.saveLayer(room, leavingInk)
            draw(otherSkins, canvas)
            canvas.restore()
            canvas.saveLayer(room, comingInk)
            draw(skins, canvas)
            canvas.restoreToCount(whole)
            return
        }
        val isGround = tier == GlassTier.Blur && blur?.draw(canvas, form) != true
        canvas.drawPath(form, if (isGround) ground else fill)
        if (lift.alpha > 0) canvas.drawPath(form, lift)
        if (edge.alpha > 0) canvas.drawPath(line, edge)
    }
}

/**
 * Something that Plain draws and that glass may lie over: a list of cards, the start screen. While glass lies over it, its drawing is kept in a node that the
 * glass draws once more, blurred; without glass it is a plain [FrameLayout].
 */
class GlassBackdrop(context: Context) : FrameLayout(context) {
    internal val drawing = RenderNode("backdrop")
    private val blurs = ArrayList<BackdropBlur>()

    // Android calls `draw` only of a group that says it draws.
    init { setWillNotDraw(false) }

    internal fun add(blur: BackdropBlur) {
        blurs += blur
        invalidate()
    }

    internal fun remove(blur: BackdropBlur) {
        blurs -= blur
        if (blurs.isEmpty()) drawing.discardDisplayList()
        invalidate()
    }

    override fun draw(canvas: Canvas) {
        if (blurs.isEmpty() || !canvas.isHardwareAccelerated || width == 0 || height == 0) return super.draw(canvas)
        drawing.setPosition(0, 0, width, height)
        val record = drawing.beginRecording()
        try { super.draw(record) } finally { drawing.endRecording() }
        canvas.drawRenderNode(drawing)
        for (at in blurs.indices) blurs[at].recorded()
    }

    // What changes in here changes behind the glass, in the same frame.
    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        for (at in blurs.indices) blurs[at].changed()
    }
}

/** The blurred part of a [GlassBackdrop] under one piece of glass. */
internal class BackdropBlur(private val glass: GlassView, val source: GlassBackdrop, density: Float) : ViewTreeObserver.OnPreDrawListener {
    private val radius = FixedChoices.glassBlur.toFloat() * density
    /** What is drawn around the glass, so that its edge shows what comes in from beyond it. */
    private val margin = ceil(radius).toInt()
    private val node = RenderNode("glass").apply {
        val colors = RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(ColorMatrix(saturation(FixedChoices.glassSaturation.toFloat()))))
        setRenderEffect(RenderEffect.createChainEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP), colors))
    }
    private val here = IntArray(2)
    private val there = IntArray(2)
    private var left = 0
    private var top = 0

    init {
        source.add(this)
        glass.viewTreeObserver.addOnPreDrawListener(this)
    }

    /** The glass was drawn before there was anything to blur, and is opaque until the next frame. */
    private var isMissed = false

    fun changed() = glass.invalidate()

    fun recorded() {
        if (!isMissed) return
        isMissed = false
        glass.postInvalidateOnAnimation()
    }

    fun end() {
        source.remove(this)
        glass.viewTreeObserver.removeOnPreDrawListener(this)
        node.discardDisplayList()
    }

    /** One of the two moved: another part lies behind. It is called with a frame that is drawn anyway, and asks for none. */
    override fun onPreDraw(): Boolean {
        glass.getLocationInWindow(here)
        source.getLocationInWindow(there)
        if (left != here[0] - there[0] || top != here[1] - there[1]) {
            left = here[0] - there[0]
            top = here[1] - there[1]
            glass.invalidate()
        }
        return true
    }

    /** False when nothing could be drawn: into a picture of memory, or before what lies behind was. */
    fun draw(canvas: Canvas, form: Path): Boolean {
        if (!canvas.isHardwareAccelerated) return false
        if (!source.drawing.hasDisplayList()) {
            isMissed = true
            return false
        }
        node.setPosition(-margin, -margin, glass.width + margin, glass.height + margin)
        val record = node.beginRecording()
        record.translate((margin - left).toFloat(), (margin - top).toFloat())
        record.drawRenderNode(source.drawing)
        node.endRecording()
        val saved = canvas.save()
        canvas.clipPath(form)
        canvas.drawRenderNode(node)
        canvas.restoreToCount(saved)
        return true
    }
}
