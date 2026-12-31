package com.plainbrowser.spike.sheet

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Insets
import android.graphics.Outline
import android.graphics.Rect
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.runtime.mutableIntStateOf
import com.plainbrowser.ui.designsystem.Look
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.Palette
import com.plainbrowser.ui.designsystem.Paper
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage
import kotlin.math.abs

/** Our sheet, as small as it can be and still answer the question: one paper view that moves by `translationY`, a scrim, and the content laid out once. */
@SuppressLint("ViewConstructor")
class SpikeSheet(context: Context, private val isTall: Boolean) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val scrim = View(context).apply { setBackgroundColor(Palette.sheetScrim[Look.of(context)]); alpha = 0f }
    private val panel = FrameLayout(context)
    private val driver = SpringDriver(Motion.content, restDistance = 0.5 * density)
    private val stage = ViewStage(this, panel, scrim)
    /** What the keyboard covers of the sheet, in pixels, set once for each move of it. */
    val foot = mutableIntStateOf(0)
    var closed: () -> Unit = {}

    private var hidden = 0f
    private var medium = 0f
    private var large = 0f
    private var rest = 0f
    val place get() = panel.translationY

    init {
        Paper.applyTo(panel)
        panel.clipToOutline = true
        panel.outlineProvider = object : ViewOutlineProvider() {
            // The rounding goes on under the foot, so only the head shows it.
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height + (CORNER * density).toInt(), CORNER * density)
        }
        addView(scrim)
        addView(panel)
        scrim.setOnClickListener { close(0f) }
        setWindowInsetsAnimationCallback(Keyboard())
    }

    fun open(content: View, isLate: Boolean) {
        val room = (parent as View)
        val bars = room.rootWindowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        hidden = room.height.toFloat()
        val top = bars.top + 10 * density
        val most = room.height - top.toInt()
        if (!isLate) panel.addView(content)
        // Here and now: a fitted sheet needs its height before it can move.
        panel.measure(MeasureSpec.makeMeasureSpec(room.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(most, if (isTall) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST))
        val high = if (isTall || isLate) most else panel.measuredHeight
        (panel.layoutParams as LayoutParams).height = high
        large = hidden - high
        medium = if (isTall) hidden * 0.5f else large
        rest = medium
        // The spring began when the finger left: the first frame that shows the sheet has it a frame of 60 Hz on its way, not at its beginning.
        val way = (medium - hidden).toDouble()
        val ahead = hidden + Motion.content.value(way, 0.0, 1 / 60.0)
        driver.jump(ahead)
        show(ahead.toFloat())
        move(medium, Motion.content.velocity(way, 0.0, 1 / 60.0).toFloat())
        if (isLate) viewTreeObserver.registerFrameCommitCallback { post { panel.addView(content) } }
        findOnBackInvokedDispatcher()!!.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
    }

    private fun show(at: Float) {
        panel.translationY = at
        scrim.alpha = ((hidden - at) / (hidden - medium)).coerceIn(0f, 1f)
    }

    private fun move(to: Float, speed: Float, then: (() -> Unit)? = null) {
        rest = to
        driver.animate(to.toDouble(), stage, velocity = speed.toDouble(), completion = then) { show(it.toFloat()) }
    }

    private fun close(speed: Float) {
        findOnBackInvokedDispatcher()?.unregisterOnBackInvokedCallback(back)
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        move(hidden, speed) { closed() }
    }

    private fun settle(speed: Float) {
        val at = place + speed * 0.12f
        val to = listOf(large, medium, hidden).minBy { abs(it - at) }
        if (to == hidden) close(speed) else move(to, speed)
    }

    // --- A finger on the paper, and a list in it that has come to its end ---

    private var downY = 0f
    private var grabbed = 0f
    private var drags = false
    private var speeds: VelocityTracker? = null

    private fun drag(to: Float) {
        val at = if (to < large) large - (large - to) * 0.2f else to
        driver.jump(at.toDouble())
        show(at)
    }

    private fun track(event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { speeds?.recycle(); speeds = VelocityTracker.obtain() }
        speeds?.addMovement(event)
    }

    private fun speed(): Float = speeds?.run { computeCurrentVelocity(1000); yVelocity } ?: 0f

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        track(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downY = event.y; grabbed = place; drags = false }
            // The content asked first (a list takes what is its own and says so), so this is a drag of the paper.
            MotionEvent.ACTION_MOVE -> if (abs(event.y - downY) > slop && downY - place < HEAD * density) { begin(event.y); return true }
        }
        return false
    }

    private fun begin(y: Float) {
        drags = true
        downY = y
        grabbed = driver.stop().toFloat()
        stage.began()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        track(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (drags) drag(grabbed + event.y - downY) else if (abs(event.y - downY) > slop) begin(event.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (drags) { drags = false; stage.ended(); settle(speed()) }
        }
        return true
    }

    private var isPulled = false

    override fun onStartNestedScroll(child: View, target: View, axes: Int) = axes and SCROLL_AXIS_VERTICAL != 0
    override fun onNestedPreScroll(target: View, dx: Int, dy: Int, consumed: IntArray) {
        // Up: first the sheet to its large stop, then the list. Down again: what was pulled goes back first.
        val room = place - large
        if (dy > 0 && room > 0) { val by = minOf(dy.toFloat(), room); pull(-by); consumed[1] = by.toInt() }
    }
    override fun onNestedScroll(target: View, dxConsumed: Int, dyConsumed: Int, dxUnconsumed: Int, dyUnconsumed: Int) { if (dyUnconsumed < 0) pull(-dyUnconsumed.toFloat()) }
    override fun onNestedPreFling(target: View, velocityX: Float, velocityY: Float): Boolean {
        if (!isPulled) return false
        isPulled = false
        settle(-velocityY)
        return true
    }
    override fun onStopNestedScroll(child: View) { if (isPulled) { isPulled = false; settle(0f) } }

    private fun pull(by: Float) {
        isPulled = true
        drag(place + by)
    }

    // --- Back ---

    private var backs = 0
    private var far = 0f
    private val back = object : OnBackAnimationCallback {
        override fun onBackStarted(event: BackEvent) { backs = 0; far = 0f; driver.stop() }
        override fun onBackProgressed(event: BackEvent) {
            backs++
            far = maxOf(far, event.progress)
            val at = rest + event.progress * 0.25f * (hidden - rest)
            driver.jump(at.toDouble())
            show(at)
        }
        override fun onBackCancelled() { Meter.say("back cancelled events=$backs far=$far moved=${place - rest}"); move(rest, 0f) }
        override fun onBackInvoked() { Meter.say("back done events=$backs far=$far moved=${place - rest}"); close(0f) }
    }

    // --- The keyboard ---

    private inner class Keyboard : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
        override fun onStart(animation: WindowInsetsAnimation, bounds: WindowInsetsAnimation.Bounds): WindowInsetsAnimation.Bounds {
            if (animation.typeMask and WindowInsets.Type.ime() != 0) {
                // The end of this move is known: the content gets its room once, and the sheet goes to its large stop with the keyboard.
                val covers = rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom
                foot.intValue = covers
                if (covers > 0 && rest != large) move(large, 0f)
            }
            return bounds
        }
        override fun onProgress(insets: WindowInsets, running: MutableList<WindowInsetsAnimation>) = insets
    }

    fun report() {
        val seen = Rect()
        findFocus()?.getGlobalVisibleRect(seen)
        Meter.say("sheet at=$place large=$large medium=$medium rest=$rest foot=${foot.intValue} ime=${rootWindowInsets.getInsets(WindowInsets.Type.ime()) != Insets.NONE}")
    }

    private companion object {
        const val CORNER = 28f
        const val HEAD = 80f
    }
}
