package com.plainbrowser.ui.designsystem

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.HapticCue
import com.plainbrowser.core.browsercore.SplashCues
import com.plainbrowser.core.browsercore.SplashStarts
import com.plainbrowser.core.signposts.Interval
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

/**
 * The launch splash over everything of a window (iOS `LaunchSplashView`; docs/plan/03, 2.9.5). It is there, clear, from the window's making on; with [decide]
 * the window's first frame is its first picture, and with [play] it moves. The first touch ends it and does nothing else; the next one goes to the app.
 *
 * @param app what comes to its own size as the splash opens
 * @param opened the app is seen: once, before or as it goes
 * @param gone nothing of it is left: once, however it ends, and also when it was never seen
 * @param freed its pictures are not used any more: once, after [gone]. After a driver that never comes back it never comes
 */
@SuppressLint("ViewConstructor") // Never from a layout file.
class SplashCover internal constructor(
    context: Context, private val app: () -> View, private val opened: () -> Unit, private val gone: (SplashEnding, PaperAnswer) -> Unit, freed: () -> Unit, private val faults: PaperFaults,
) : FrameLayout(context) {
    constructor(context: Context, app: () -> View, opened: () -> Unit, gone: (SplashEnding, PaperAnswer) -> Unit, freed: () -> Unit) : this(context, app, opened, gone, freed, PaperFaults())

    /** The views and the layer. */
    private val pictures = SharedByTwo(freed)

    private var set: SplashSet? = null
    private var rises = false
    /** The app's view while it is not drawn. */
    private var under: View? = null
    private var picture: SplashPicture? = null
    private var layer: PaperLayer? = null
    private var hadLayer = false
    /** On the clock of the frames: the layer comes over everything of the window then, so Android's picture of the start is off by then. Null before it plays. */
    var bareBy: Long? = null
        private set
    /** The layer is what one sees, and the views draw nothing. */
    private var isLayerShown = false
    /** The gesture that ended it is still going on. */
    private var hasTouch = false
    private var shown = Interval.None
    private var dived = Interval.None

    init {
        setWillNotDraw(false)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        isMotionEventSplittingEnabled = false
    }

    /** Right before the first frame. Without the imprint the splash opens with the mark. False: there is none, or it was ended before. */
    fun decide(set: SplashSet?): Boolean {
        if (!run.decide(shows = set != null) || set == null) return false
        this.set = set
        rises = set.imprint != null && set.fold != null
        picture = SplashPicture(set, rises)
        invalidate()
        return true
    }

    /** The first frame is on the screen. [began]: its time. [age]: of the process then. [isStill]: animations are removed. */
    fun play(began: Long, age: Duration, isStill: Boolean) {
        val set = set ?: return
        if (!isOn) return
        if (!isAttachedToWindow) return leave()
        shown = Signposter.begin(Signposts.launchSplash)
        if (!isStill) layer = PaperLayer.splash(context, set, rises, faults, run::layerEnded, pictures::letGo).also {
            hadLayer = true
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        val starts = SplashStarts.of(age.toDouble(DurationUnit.SECONDS), rises, folds = set.fold != null)
        bareBy = began + chooses(starts).inWholeNanoseconds
        run.play(starts, PaperPieces(rises, folds = set.fold != null).length.seconds, isStill, began.nanoseconds)
    }

    /** False: it is over. */
    fun end(): Boolean = run.skip()

    // Whoever listens wants the app, and hears what lies under this.
    private val assistive = context.getSystemService(AccessibilityManager::class.java)
    private val listens = AccessibilityManager.TouchExplorationStateChangeListener { if (it) run.skip() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        assistive.addTouchExplorationStateChangeListener(listens)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        assistive.removeTouchExplorationStateChangeListener(listens)
    }

    /** The window is not seen any more. */
    fun leave() = run.leave()

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        // Its pictures are made for one size. Before the first frame [decide] looks at it.
        if (oldWidth <= 0 || run.isUndecided) return
        post { val _ = end() }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) hasTouch = isOn && end()
        return hasTouch
    }

    override fun onDraw(canvas: Canvas) {
        val picture = picture?.takeIf { !isLayerShown } ?: return
        // Of another size the window is covered too, until the splash has gone.
        if (width != picture.all.width().roundToInt() || height != picture.all.height().roundToInt()) canvas.scale(width / picture.all.width(), height / picture.all.height())
        picture.draw(canvas, if (moves) time else -1.0)
    }

    // --- Where the layer cannot play ---

    private var moves = false
    private var time = 0.0
    private var from = 0L
    private val frame = Choreographer.FrameCallback(::step)

    private fun step(now: Long) {
        val picture = picture?.takeIf { moves } ?: return
        time = (now - from) / 1e9
        if (time >= picture.length) return run.viewsEnded()
        invalidate()
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private val settling = SpringDriver(Spring(FixedChoices.splashDive - SplashCues.DIVE_MOVES.seconds), value = FixedChoices.splashContentZoom)
    private val fading = CurveDriver()

    private fun sizeApp(size: Double) {
        val app = app()
        app.scaleX = size.toFloat()
        app.scaleY = size.toFloat()
    }

    private val run: SplashRun = SplashRun({ System.nanoTime().nanoseconds }, MainLater, object : SplashScene {
        override fun leaveOutApp() { under = app().apply { transitionAlpha = 0f } }

        override fun drawApp() {
            under?.transitionAlpha = 1f
            under = null
        }

        override fun layerShows() {
            isLayerShown = true
            layer?.show()
            invalidate()
        }

        override fun layerPlays(at: Duration) = layer?.play(at.inWholeNanoseconds) ?: PaperAnswer.None

        override fun viewsPlay(at: Duration) {
            layer?.giveWay()
            isLayerShown = false
            from = at.inWholeNanoseconds
            moves = true
            invalidate()
            Choreographer.getInstance().postFrameCallback(frame)
        }

        override fun fade(length: Duration, curve: Curve) = fading.run(length, curve, ViewStage(this@SplashCover)) { done ->
            val left = (1 - done).toFloat()
            // A surface does not take the opacity of the views around it, and it waits for a frame of theirs.
            if (isLayerShown) {
                layer?.fade(left)
                invalidate()
            } else alpha = left
        }

        override fun feel(cue: HapticCue, at: Duration) = Haptics.play(cue, at)
        override fun feelNoMore() = Haptics.stopCues()

        override fun growApp() {
            dived = Signposter.begin(Signposts.launchSplashDive)
            sizeApp(FixedChoices.splashContentZoom)
        }

        override fun settleApp() = settling.animate(1.0, ViewStage(app())) { sizeApp(it) }

        override fun restApp() {
            settling.stop()
            sizeApp(1.0)
        }

        override fun open() = opened()

        override fun gone(how: SplashEnding) {
            Signposter.end(Signposts.launchSplashDive, dived, how)
            if (how == SplashEnding.missed) Signposter.event(Signposts.launchSplash, how) else Signposter.end(Signposts.launchSplash, shown, how)
            moves = false
            fading.stop()
            picture = null
            set = null
            layer?.stop()
            layer = null
            // It may end right before a frame, and a view that is taken out then is missed by its parent.
            visibility = GONE
            post { (parent as? ViewGroup)?.removeView(this@SplashCover) }
            gone(how, run.answer)
            pictures.letGo()
            if (!hadLayer) pictures.letGo()
        }
    })

    /** It lies over the app and has not been ended. */
    val isOn get() = run.isOn
    /** Nothing has ended it before the first frame. */
    val isUndecided get() = run.isUndecided
    /** Somebody has the app read out, and would hear what lies under its picture. */
    val isReadOut get() = assistive.isTouchExplorationEnabled
}
