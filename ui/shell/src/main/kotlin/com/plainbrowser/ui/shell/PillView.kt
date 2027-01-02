package com.plainbrowser.ui.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.text.Layout
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import com.plainbrowser.core.browsercore.ChromeGeometry
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageAppearanceIndicator
import com.plainbrowser.core.browsercore.PillCut
import com.plainbrowser.core.browsercore.PillFace
import com.plainbrowser.core.browsercore.PillFit
import com.plainbrowser.core.browsercore.PillGlyphs
import com.plainbrowser.core.browsercore.PillLead
import com.plainbrowser.core.browsercore.PillPage
import com.plainbrowser.core.browsercore.PillReloadFace
import com.plainbrowser.core.browsercore.PillWords
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.BarButton
import com.plainbrowser.ui.designsystem.BarInk
import com.plainbrowser.ui.designsystem.ChromeScrim
import com.plainbrowser.ui.designsystem.GlassView
import com.plainbrowser.ui.designsystem.Glyph
import com.plainbrowser.ui.designsystem.GlyphSize
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.ProgressBarView
import com.plainbrowser.ui.designsystem.addCapsule
import com.plainbrowser.ui.designsystem.followLook
import kotlin.math.floor
import kotlin.math.roundToInt

/** What the resting pill is told. A new one is the start screen's. */
internal data class PillModel(
    val page: PillPage = PillPage(),
    val reload: PillReloadFace = PillReloadFace.Hidden,
    val hasGrabber: Boolean = false,
    val isLoading: Boolean = false,
    /** What TalkBack says after the address: how many tabs are open. Null: nothing. */
    val tabs: String? = null,
    val appearance: PageAppearanceIndicator = PageAppearanceIndicator.Hidden,
    /** What [appearance] says is the site's own choice, not the one for all sites. */
    val isAppearanceOwn: Boolean = false,
)

/**
 * The address pill at rest (ShellUI/AddressPill.swift): a paper-tinted glass capsule with the page's host, Page Appearance, Reload or Stop, the load's line and the grabber. What it
 * shows is `PillFit`'s; here it is drawn. The field that a tap opens is not in it.
 *
 * TalkBack finds one control, the address, with Page Appearance and Reload beside it.
 */
@SuppressLint("ViewConstructor")
internal class PillView(context: Context) : ViewGroup(context) {
    private val density = resources.displayMetrics.density
    private val lettering = PillLettering(context)
    private val fit = PillFit(
        PillWords(
            context.getString(Words.string.s_search_or_enter_address_2384f43d), context.getString(Words.string.s_private_c63eb672),
        ) { context.getString(Words.string.s_521f3e0b, context.getString(it.wordInPhonesLanguage)) },
        lettering::width,
    )
    private val scrim = ChromeScrim(context, FixedChoices.chromeGlowFeather, FixedChoices.chromeGlowInset, FixedChoices.chromeGlowOpacity)
    private val glass = GlassView(context)
    private val whole = RectF()

    // Made when a page first needs them: the start screen has neither.
    private var reload: BarButton? = null
    private var appearance: BarButton? = null
    private var line: ProgressBarView? = null

    private var model = PillModel()

    /** Where the last finger came down, as a share of the width from the left. */
    private var touched = 0.5

    /** For the border of the field that this touch opens. Without a finger it comes from the middle. */
    fun takeTouched() = touched.also { touched = 0.5 }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && width > 0) touched = (event.x / width.toDouble()).coerceIn(0.0, 1.0)
        return super.dispatchTouchEvent(event)
    }
    /** The width that the text is fitted to, in dp: where the pill comes to rest, not where a spring has it now. */
    private var restWidth = 0.0
    private var face: PillFace? = null
    private var letters: Layout? = null
    private var look = Look.Day
    private val grabber = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fade = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }

    var onReload: (() -> Unit)? = null
    var onStop: (() -> Unit)? = null

    // --- The small pill ---

    /** In pixels past the pill's own sides, before its scale. */
    private var outset = 0f
    /** How far it has widened to the row: 0 as it rests between the capsules, 1 the small pill. */
    private var widening = 0.0
    private var rowWidth = 0.0
    /** What the small pill says, fitted once, and drawn in each frame. */
    private var wide: PillFace? = null
    private var wideLetters: Layout? = null
    /** How much of the pill is seen on its way off the screen. */
    private var sunk = 1f

    /** The bar is small, or on its way there: a tap brings it back, and nothing in the pill is a button. */
    var isSmall = false
        private set(value) {
            if (field == value) return
            field = value
            speakButtons(appearance)
            speakButtons(reload)
        }

    private fun speakButtons(button: BarButton?) {
        button?.importantForAccessibility = if (isSmall) IMPORTANT_FOR_ACCESSIBILITY_NO else IMPORTANT_FOR_ACCESSIBILITY_AUTO
        button?.isFocusable = !isSmall
    }

    /** Made before the first frame that needs it, as the finger comes: letters are laid out once, and not in a frame of the scroll. */
    fun fitSmall(rowWidth: Double) {
        if (wide != null && rowWidth == this.rowWidth || rowWidth <= 0) return
        this.rowWidth = rowWidth
        val made = fit.face(model.page, rowWidth, PillGlyphs(), PillReloadFace.Hidden)
        wide = made
        wideLetters = lettering.line(made, look)
    }

    /**
     * With the bar's way ([ChromeGeometry]): opacities, and the glass drawn wider than the view. Its place and its scale are the bar's to set.
     *
     * @param outset in dp, before the scale
     * @param glyphs how much of Page Appearance and Reload shows
     * @param seen how much of all of it does
     */
    fun collapse(isSmall: Boolean, outset: Double, widening: Double, rowWidth: Double, glyphs: Float, seen: Float) {
        this.isSmall = isSmall
        reload?.alpha = glyphs
        appearance?.alpha = glyphs
        if (widening > 0) fitSmall(rowWidth)
        // Whole pixels, for the glass and the glow under it stand on them.
        val past = (outset * density).roundToInt()
        if (past.toFloat() == this.outset && widening == this.widening && seen == sunk) return
        this.outset = past.toFloat()
        this.widening = widening
        sunk = seen
        glass.outset = past.toFloat()
        scrim.outset = past
        putLine(width, height)
        inks()
        invalidate()
    }

    /** Where it is drawn, in its own pixels: a finger meets that, and not the view. */
    fun isDrawnAt(x: Float, y: Float) = y >= 0 && y < height && x >= -outset && x < width + outset

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (outset == 0f) return
        info.getBoundsInScreen(spoken)
        spoken.inset((-outset * scaleX).roundToInt(), 0)
        info.setBoundsInScreen(spoken)
    }
    private val spoken = Rect()

    /** A long press on Reload, or TalkBack's action: Reload Without Cache. Stop has none. */
    var onReloadMenu: ((BarButton) -> Unit)? = null
    var onReloadFromOrigin: (() -> Unit)? = null

    /** A tap or a long press on Page Appearance. */
    var onAppearanceMenu: ((BarButton) -> Unit)? = null

    /** The control under a finger at [x], for the large label; null over the address, whose long press is the page sheet's. */
    fun labelled(x: Float): BarButton? = appearance.at(x) ?: reload.at(x)
    private fun BarButton?.at(x: Float) = this?.takeIf { it.visibility == VISIBLE && x >= it.left && x < it.right }

    init {
        id = R.id.browserAddress
        clipChildren = false
        isClickable = true
        isFocusable = true
        defaultFocusHighlightEnabled = false
        glass.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(scrim)
        addView(glass)
        followLook {
            look = it
            // The sheet grabber's quiet ink on paper; the private glyphs' dimmed light on Coal.
            grabber.color = BarInk.grabber[it]
            letter()
        }
        contentDescription = context.getString(if (look.isPrivate) Words.string.s_private_address_ff9114d3 else Words.string.s_address_56ef8f20)
        speak()
    }

    /** See [GlassView.isOverDark]. */
    var isOverDark by glass::isOverDark

    /** @param restWidth where a spring brings the pill, in dp */
    fun show(next: PillModel, restWidth: Double) {
        if (next == model && restWidth == this.restWidth && face != null) return
        val was = model
        model = next
        this.restWidth = restWidth
        val made = fit.face(next.page, restWidth, PillGlyphs(appearance = next.appearance != PageAppearanceIndicator.Hidden), next.reload)
        if (made != face) {
            face = made
            letter()
        }
        showAppearance(made.glyphs.appearance)
        showReload(made.showsReload)
        showLoad(was)
        if (next.page != was.page || next.tabs != was.tabs) speak()
        if (next.hasGrabber != was.hasGrabber) invalidate()
    }

    private fun letter() {
        letters = face?.let { lettering.line(it, look) }
        wide = null
        if (widening > 0) fitSmall(rowWidth)
        invalidate()
    }

    /** The whole address, whichever form of it has room, as on the iPhone; before it what the page is, for the sign alone says nothing to TalkBack. */
    private fun speak() {
        val page = model.page
        val address = page.address?.take(MOST_SPOKEN)
        val lead = if (address == null) null else page.lead?.let { context.getString(it.wordInPhonesLanguage) }
        stateDescription = listOfNotNull(lead, address, model.tabs).joinToString(", ").ifEmpty { null }
    }

    // --- Page Appearance ---

    private fun showAppearance(isShown: Boolean) {
        val (glyph, word) = when (model.appearance) {
            PageAppearanceIndicator.Dark -> Glyph.DarkPage to Words.string.s_dark_60acc53f
            PageAppearanceIndicator.Light -> Glyph.LightPage to Words.string.s_light_dbcd5e7b
            PageAppearanceIndicator.Off, PageAppearanceIndicator.Hidden -> Glyph.PageAsMade to Words.string.s_off_ca7981b4
        }
        if (isShown) (appearance ?: makeAppearance(glyph)).let {
            it.show(glyph, it.contentDescription)
            // In the accent while Plain changes the page.
            it.ink = if (model.appearance == PageAppearanceIndicator.Off) Palette.textPrimary else Palette.accentOnGlass
            it.stateDescription = context.getString(if (model.isAppearanceOwn) Words.string.s_this_site_99344126 else Words.string.s_all_sites_4fa08c11, context.getString(word))
        }
        val seen = if (isShown) VISIBLE else GONE
        appearance?.let { if (it.visibility != seen) it.visibility = seen }
    }

    private fun makeAppearance(glyph: Glyph) = BarButton(context, glyph, GlyphSize.PillPage, context.getString(Words.string.s_page_appearance_950e8f6a)).also {
        it.id = R.id.browserPageAppearance
        it.setOnClickListener { _ -> onAppearanceMenu?.invoke(it) }
        it.opensMenu = { onAppearanceMenu?.invoke(it) }
        it.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, context.getString(Words.string.s_shows_dark_light_and_off_for_this_site_3500ebf3)))
            }
        }
        appearance = it
        addView(it)
    }

    // --- Reload and Stop share one place ---

    private fun showReload(isShown: Boolean) {
        val stops = model.reload == PillReloadFace.Stop
        val name = context.getString(if (stops) Words.string.s_stop_cae7d57b else Words.string.s_reload_bdc090ec)
        val glyph = if (stops) Glyph.Close else Glyph.Retry
        if (isShown) (reload ?: makeReload(glyph, name)).let {
            it.show(glyph, name)
            it.opensMenu = if (stops) null else ({ onReloadMenu?.invoke(it) })
        }
        val seen = if (isShown) VISIBLE else GONE
        reload?.let { if (it.visibility != seen) it.visibility = seen }
    }

    private fun makeReload(glyph: Glyph, name: String) = BarButton(context, glyph, GlyphSize.PillControl, name).also {
        it.id = R.id.browserReload
        it.setOnClickListener { if (model.reload == PillReloadFace.Stop) onStop?.invoke() else onReload?.invoke() }
        it.accessibilityDelegate = object : AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                if (model.reload != PillReloadFace.Reload) return
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.pillReloadFromOrigin, context.getString(Words.string.s_reload_without_cache_82a443c1)))
            }

            override fun performAccessibilityAction(host: View, action: Int, args: Bundle?): Boolean {
                if (action != R.id.pillReloadFromOrigin) return super.performAccessibilityAction(host, action, args)
                // The page may have begun to load since the action was offered.
                if (model.reload != PillReloadFace.Reload) return false
                onReloadFromOrigin?.invoke()
                return true
            }
        }
        reload = it
        addView(it)
    }

    // --- The load ---

    private fun showLoad(was: PillModel) {
        val isNew = model.isLoading && (!was.isLoading || was.page.address != model.page.address)
        if (isNew) {
            val line = line ?: ProgressBarView.pageLoad(context).also {
                line = it
                addView(it)
            }
            line.begin()
            line.setProgress(LOAD_BEGINS)
        } else if (was.isLoading && !model.isLoading) {
            if (model.page.address == null) line?.reset() else line?.finish()
        }
    }

    /** How much of the page is there, from 0 to 1. Nothing outside a load: its end is the model's to say. */
    fun progress(value: Double) { if (model.isLoading) line?.setProgress(maxOf(LOAD_BEGINS, value)) }

    /**
     * The field that covers it as the search opens is opaque once [share] is 0. Its glow reaches past that field, so it goes on the way.
     *
     * @param comesBack the search closes: its words stand on the field from the first frame, and only its glass waits for [share]
     */
    fun giveWay(share: Double, comesBack: Boolean) {
        glow = share.toFloat()
        ink = if (comesBack) share.toFloat() else 1f
        alpha = if (share > 0 || comesBack) 1f else 0f
        inks()
    }

    // What the search leaves of the glow and the glass.
    private var glow = 1f
    private var ink = 1f

    private fun inks() {
        scrim.alpha = glow * sunk
        glass.ink = ink * sunk
    }

    /** What its glass will draw at this size, for another thread to make. */
    fun ahead(area: RectF) = listOfNotNull(glass.ahead(area), scrim.ahead(area))

    // --- Its place ---

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = put(w, h)

    /** Every frame of a spring comes through here: no pass of the window's layout. */
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) = put(right - left, bottom - top)

    private fun put(width: Int, height: Int) {
        val reach = scrim.reach
        whole.set(reach.toFloat(), reach.toFloat(), (reach + width).toFloat(), (reach + height).toFloat())
        scrim.layout(-reach, -reach, width + reach, height + reach)
        scrim.shapes = listOf(whole)
        glass.layout(0, 0, width, height)
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        reload?.let {
            // From the pill's end to where the text may begin: wider than a finger needs, and nothing else is there.
            val room = (PillFit.RELOAD_ROOM * density).roundToInt()
            it.layout(if (isRtl) 0 else width - room, 0, if (isRtl) room else width, height)
            val fromEnd = (PillFit.GLYPH_INSET + PillFit.GLYPH / 2).toFloat() * density
            it.glyphX = if (isRtl) fromEnd else room - fromEnd
        }
        appearance?.let {
            val room = ((PillFit.GLYPH_INSET + PillFit.GLYPH) * density).roundToInt()
            it.layout(if (isRtl) width - room else 0, 0, if (isRtl) width else room, height)
            val fromStart = (PillFit.GLYPH_INSET + PillFit.GLYPH / 2).toFloat() * density
            it.glyphX = if (isRtl) room - fromStart else fromStart
        }
        putLine(width, height)
    }

    private fun putLine(width: Int, height: Int) {
        val line = line ?: return
        // Inside the capsule's straight part, and a little into its curves.
        val side = ((ChromeGeometry.barHeight / 2 - LINE_INTO_CURVE) * density).roundToInt() - outset.roundToInt()
        val bottom = height - (LINE_ABOVE_EDGE * density).roundToInt()
        line.layout(side, bottom - (LINE_HEIGHT * density).roundToInt(), maxOf(side, width - side), bottom)
    }

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        // At once: the layout that it asks for comes back here only when the pill's own size changes.
        if (width > 0) put(width, height)
    }

    override fun onRtlPropertiesChanged(layoutDirection: Int) {
        super.onRtlPropertiesChanged(layoutDirection)
        if (width > 0) put(width, height)
        invalidate()
    }

    // --- What it draws ---

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        drawState(canvas)
        // On its way to more room the pill is narrower than what it was fitted to.
        val saved = canvas.save()
        canvas.clipRect(-outset, 0f, width + outset, height.toFloat())
        if (sunk < 1f) canvas.saveLayerAlpha(-outset, 0f, width + outset, height.toFloat(), (sunk * 255).roundToInt())
        if (widening > 0) drawWidening(canvas) else drawText(canvas)
        canvas.restoreToCount(saved)
        drawGrabber(canvas)
    }

    private val state = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun drawState(canvas: Canvas) {
        if (isHovered || isPressed) {
            state.style = Paint.Style.FILL
            state.color = Palette.pressed[look]
            canvas.drawPath(outline(0f), state)
        }
        if (!isFocused || isInTouchMode) return
        val ring = RING * density
        state.style = Paint.Style.STROKE
        state.strokeWidth = ring
        state.color = Palette.accentOnGlass[look]
        canvas.drawPath(outline(ring / 2), state)
    }

    // Drawn anew with every step of a load and of a spring.
    private val capsule = Path()
    private val area = RectF()
    private fun outline(inset: Float) = capsule.apply {
        rewind()
        area.set(-outset, 0f, this@PillView.width + outset, this@PillView.height.toFloat())
        addCapsule(area, inset)
    }

    private var fadeFrom = Float.NaN

    /** The text keeps its distance from the pill's middle while a spring has the pill at another width. */
    private fun drawText(canvas: Canvas) {
        val face = face ?: return
        val letters = letters ?: return
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        // Words that are cut are as wide as their room.
        val offMiddle = (face.textStart + minOf(face.textWidth, face.room) / 2 - restWidth / 2).toFloat() * density * (if (isRtl) -1 else 1)
        val scale = face.scale.toFloat()
        val wide = letters.width * scale
        val top = (height - letters.height * scale) / 2
        if (!face.fades) {
            val left = width / 2f + offMiddle - wide / 2
            canvas.save()
            // Whole pixels: letters between two are soft.
            canvas.translate(left.roundToInt().toFloat(), top.roundToInt().toFloat())
            canvas.scale(scale, scale)
            letters.draw(canvas)
            canvas.restore()
            return
        }
        // The end of the host, which says whose page this is, stands at the end of its room; its head goes into nothing. A host is read from the left in every language.
        val room = face.room.toFloat() * density
        val fromEnd = (restWidth - face.roomStart - face.room).toFloat() * density
        val right = if (isRtl) width - face.roomStart.toFloat() * density else width - fromEnd
        val left = right - room
        // What stands before the host, the private mark or a sign, stays whole at the room's start. The seam is on a whole pixel: in one that both sides share,
        // the host's first column would show at full strength.
        val from = floor(left + minOf(face.leadWidth.toFloat() * density, room))
        if (from > left) {
            canvas.save()
            canvas.clipRect(left, 0f, from, height.toFloat())
            canvas.translate(left, top)
            canvas.scale(scale, scale)
            letters.draw(canvas)
            canvas.restore()
        }
        val layer = canvas.saveLayer(from, 0f, right, height.toFloat(), null)
        canvas.save()
        canvas.translate(right - wide, top)
        canvas.scale(scale, scale)
        letters.draw(canvas)
        canvas.restore()
        val soft = FixedChoices.pillHostFadeWidth.toFloat() * density
        if (from != fadeFrom) {
            fadeFrom = from
            fade.shader = LinearGradient(from, 0f, from + soft, 0f, 0, 0xFF shl 24, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(from, 0f, right, height.toFloat(), fade)
        canvas.restoreToCount(layer)
    }

    /**
     * The host between the two rests. The ends of both lines stand together and their letters have one size, so what they share lies on itself and the site's name never
     * jumps. Where the small pill says more, one line goes and the other comes, and one of the two is always whole.
     */
    private fun drawWidening(canvas: Canvas) {
        val from = face ?: return
        val to = wide ?: return
        val first = letters ?: return
        val second = wideLetters ?: return
        val share = widening
        val size = from.scale + (to.scale - from.scale) * share
        // From the pill's middle, in dp, as read.
        val half = width / 2.0 / density + outset / density
        val fromEnd = from.textStart + minOf(from.textWidth, if (from.fades) Double.MAX_VALUE else from.room) - restWidth / 2
        val toEnd = to.textStart + minOf(to.textWidth, if (to.fades) Double.MAX_VALUE else to.room) - rowWidth / 2
        val end = minOf(fromEnd + (toEnd - fromEnd) * share, half - PillFit.END)
        val edge = -half + from.roomStart + (to.roomStart - from.roomStart) * share
        if (from.text == to.text && from.cut == PillCut.HostFades) return drawLine(canvas, second, maxOf(from.lead, to.lead), size, edge, end, 1.0)
        drawLine(canvas, first, from.lead, size, edge, end, minOf(1.0, 2 * (1 - share)))
        drawLine(canvas, second, to.lead, size, edge, end, minOf(1.0, 2 * share))
    }

    /** What stands before the host, at full size. */
    private val PillFace.lead get() = leadWidth / scale

    /** One line that ends at [end], with its head cut at [edge], both from the pill's middle in dp as read. */
    private fun drawLine(canvas: Canvas, line: Layout, lead: Double, size: Double, edge: Double, end: Double, ink: Double) {
        if (ink <= 0) return
        val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val scale = size.toFloat()
        val wide = line.width * scale
        // A host is read from the left in every language, so where the row runs the other way its room is the mirrored one.
        val near = (width / 2f + (if (isRtl) -end else edge) * density).toFloat()
        val far = (width / 2f + (if (isRtl) -edge else end) * density).toFloat()
        // One that has room ends where its end is, and that is its left side there.
        val left = if (isRtl && wide <= far - near) near else far - wide
        val top = (height - line.height * scale) / 2
        val hidden = near - left
        val all = canvas.save()
        if (ink < 1) canvas.saveLayerAlpha(minOf(near, left), 0f, far, height.toFloat(), (ink * 255).roundToInt())
        if (hidden <= HAIR) {
            canvas.translate(left, top)
            canvas.scale(scale, scale)
            line.draw(canvas)
            return canvas.restoreToCount(all)
        }
        val from = floor(near + minOf((lead * size * density).toFloat(), far - near))
        if (from > near) {
            canvas.save()
            canvas.clipRect(near, 0f, from, height.toFloat())
            canvas.translate(near, top)
            canvas.scale(scale, scale)
            line.draw(canvas)
            canvas.restore()
        }
        canvas.saveLayer(from, 0f, far, height.toFloat(), null)
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(scale, scale)
        line.draw(canvas)
        canvas.restore()
        // Narrower as the last of the head comes in, so that the line turns from cut to whole without a step.
        val soft = minOf(FixedChoices.pillHostFadeWidth.toFloat() * density, hidden)
        canvas.translate(from, 0f)
        canvas.scale(soft / (FixedChoices.pillHostFadeWidth.toFloat() * density), 1f)
        canvas.drawRect(0f, 0f, (far - from) * (FixedChoices.pillHostFadeWidth.toFloat() * density) / soft, height.toFloat(), head)
        canvas.restoreToCount(all)
    }

    /** As [fade], from 0. */
    private val head = Paint().apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        shader = LinearGradient(0f, 0f, FixedChoices.pillHostFadeWidth.toFloat() * density, 0f, 0, 0xFF shl 24, Shader.TileMode.CLAMP)
    }

    private fun drawGrabber(canvas: Canvas) {
        if (!model.hasGrabber) return
        val wide = FixedChoices.pillGrabberWidth.toFloat() * density
        val high = FixedChoices.pillGrabberHeight.toFloat() * density
        val top = FixedChoices.pillGrabberInset.toFloat() * density
        // Never against the text.
        if ((height - lettering.height) / 2 - (top + high) < FixedChoices.pillGrabberClearance * density) return
        canvas.drawRoundRect((width - wide) / 2, top, (width + wide) / 2, top + high, high / 2, high / 2, grabber)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    private companion object {
        /** A page can be its own address, of any length, and this goes to another process. */
        const val MOST_SPOKEN = 2_000
        const val LINE_HEIGHT = 2.5
        const val LINE_ABOVE_EDGE = 2.0
        const val LINE_INTO_CURVE = 4.0
        const val RING = 2f
        /** Less of a line than this, in pixels, is not cut off. */
        const val HAIR = 0.5f
        /** A load that was asked for shows at once. */
        const val LOAD_BEGINS = 0.1
    }
}

private val PillLead.wordInPhonesLanguage
    get() = when (this) {
        PillLead.Private -> Words.string.s_private_c63eb672
        PillLead.Reader -> Words.string.s_reader_d8554253
        PillLead.PostView -> Words.string.s_post_view_ba7c2495
        PillLead.Translated -> Words.string.s_translated_abbc13c1
        PillLead.NotSecure -> Words.string.s_not_secure_b819a647
    }
