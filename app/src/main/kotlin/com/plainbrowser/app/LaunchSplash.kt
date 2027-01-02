package com.plainbrowser.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams
import com.plainbrowser.core.browsercore.AppIconChoice
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.LaunchDecision
import com.plainbrowser.core.browsercore.LaunchKeyboardHolds
import com.plainbrowser.core.browsercore.LayoutSize
import com.plainbrowser.core.browsercore.SplashLayout
import com.plainbrowser.core.browsercore.SplashTheme
import com.plainbrowser.core.browsercore.TestIsolation
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.PaperAnswer
import com.plainbrowser.ui.designsystem.SplashCover
import com.plainbrowser.ui.designsystem.SplashEnding
import com.plainbrowser.ui.designsystem.SplashPictures
import com.plainbrowser.ui.shell.BrowserScreen
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Why the first window of a process has no splash on its first frame. */
internal enum class NoSplash {
    /** It came with a command, or not from the launcher. */
    NotForIt,
    /** A link, a key or its end came before the first frame. */
    Ended,
    /** Somebody has the screen read out. */
    ReadOut,
    NoSize,
    /** Still being read from the disk. */
    PicturesLate,
    /** Not on the disk, or not to be read there. */
    PicturesMissing,
    /** They are of another size than the window. */
    OtherSize,
}

/** The splash's pictures, and that only the first window of a process has a splash. */
internal class Splashes(context: Context) {
    // A test's are its own, which its next launch finds.
    private val pictures = SplashPictures({ context.cacheDir.resolve(if (TestIsolation.isActive) "splash-of-a-test" else "splash") })
    private var hasDecided = false
    /** What the next start finds on the disk. */
    private var kept: Measure? = null
    /** Null while nobody has decided, and when there is one. */
    var none: NoSplash? = null
        private set
    /** Every picture of this launch has come from the disk, in time or not. */
    internal val hasAllPictures get() = pictures.state == LaunchDecision.Pictures.Ready

    /**
     * Null: this window has no splash. Only the first one of the process can, and only one that the launcher started: who comes with a link wants the page.
     * It never meets the locked screen: no start brings private tabs back. Whoever lets one do that ends the splash as the lock closes.
     *
     * @param launch null: the window comes with a command, or is not its process's first
     */
    fun of(window: BrowserActivity, launch: LaunchScreen<*>?): LaunchSplash? {
        if (hasDecided) return null
        hasDecided = true
        if (TestIsolation.isActive && !TestLaunch.showsSplash) return null
        val mayShow = launch != null && (TestIsolation.isActive || window.intent.isLaunchers)
        // There is no intro yet, so nothing waits for the pictures of a first run.
        if (mayShow) {
            val request = request(window) ?: return null.also { none = NoSplash.NoSize }
            pictures.begin(request, isFirstRun = false)
            return LaunchSplash(window, request, pictures, launch.opensToSearch, launch.hint != null, { none = it }) {
                whenIdle {
                    pictures.atIdle()
                    // What this launch did not find is there for the next.
                    if (window.isDestroyed) pictures.prepare(request) else window.firstFrame.after { pictures.prepare(request) }
                }
            }
        }
        none = NoSplash.NotForIt
        // Who wants the page does not wait for the sums of the next start's picture either.
        window.firstFrame.after { whenIdle { request(window)?.let(pictures::prepare) } }
        return null
    }

    /** Whether a window was measured for a picture. */
    internal val hasMeasured get() = kept != null

    private val Intent.isLaunchers get() = action == Intent.ACTION_MAIN && hasCategory(Intent.CATEGORY_LAUNCHER)

    private fun whenIdle(act: () -> Unit) = Looper.myQueue().addIdleHandler { false.also { act() } }

    /** The window goes out of sight: if it has another size now, its next start's pictures are made while nobody waits. */
    fun left(window: BrowserActivity) {
        if (kept == null || kept == Measure.of(window)) return
        request(window)?.let(pictures::prepare)
    }

    private fun request(window: Activity): SplashPictures.Request? {
        val measure = Measure.of(window) ?: return null
        kept = measure
        // The request outlives its window.
        val app = window.applicationContext
        return SplashPictures.Request(AppIconChoice.Dawn, SplashLayout(measure.size, measure.scale), measure.isStill) { MotionPolicy.playsPaper(app) }
    }

    private data class Measure(val size: LayoutSize, val scale: Double, val isStill: Boolean) {
        companion object {
            fun of(window: Activity): Measure? {
                val scale = window.resources.displayMetrics.density.toDouble()
                val bounds = window.windowManager.currentWindowMetrics.bounds
                return if (bounds.isEmpty) null else Measure(LayoutSize(bounds.width() / scale, bounds.height() / scale), scale, isStill = MotionPolicy.reduces)
            }
        }
    }
}

/**
 * The launch splash of one window (iOS `LaunchSplash`): it lies over the app, which is whole and takes every touch but the one that ends it. Until it opens, the
 * status bar is that of its picture and the keyboard stays down. Main thread.
 */
internal class LaunchSplash(
    private val activity: BrowserActivity, private val request: SplashPictures.Request, private val pictures: SplashPictures, private val opensToSearch: Boolean,
    private val hasLastTab: Boolean, private val decided: (NoSplash?) -> Unit, freed: () -> Unit,
) {
    val id: UUID = UUID.randomUUID()
    /** Null until the first frame is drawn. */
    private var decision: LaunchDecision? = null
    private val decor get() = activity.window.decorView as ViewGroup
    private val cover = SplashCover(activity, app = { activity.shownScreen }, opened = ::open, gone = ::gone, freed)
    private val softInput = activity.window.attributes.softInputMode
    private var isOpen = false

    /** Whether the status bar's signs are light for the splash's field; null once the app is seen. */
    val signsAreLight: Boolean? get() = if (isOpen) null else SplashTheme.of(request.icon).statusBarIsLight
    /** It takes the next touch, key or Back. */
    val isOn get() = cover.isOn
    /** When Android's picture of the start has to be off, on the clock of the frames. */
    val bareBy get() = cover.bareBy

    init {
        decor.addView(cover, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // Also for a start that shows a page: it may come to the search while this plays.
        val _ = activity.keyboardHolds.take(LaunchKeyboardHolds.Hold.Splash)
        // Android brings the keyboard by itself to a window whose field has the focus.
        activity.window.setSoftInputMode(softInput and LayoutParams.SOFT_INPUT_MASK_STATE.inv() or LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
    }

    /** Right before the first frame: with its pictures there is a splash, without them there is none, and none after a link that came before. Nobody waits. */
    fun decide(): LaunchDecision {
        decision?.let { return it }
        val build = Signposter.begin(Signposts.launchSplashBuild)
        // Before they are taken: they may come in this moment.
        val isLate = pictures.state == LaunchDecision.Pictures.Missing
        val set = if (cover.isUndecided && !cover.isReadOut && cover.width > 0) pictures.take() else null
        val none = when {
            !cover.isUndecided -> NoSplash.Ended
            cover.isReadOut -> NoSplash.ReadOut
            cover.width == 0 -> NoSplash.NoSize
            set == null -> if (isLate) NoSplash.PicturesLate else NoSplash.PicturesMissing
            !fits() -> NoSplash.OtherSize
            else -> null
        }
        val now = LaunchDecision.of(LaunchDecision.Launch(
            isFromLauncher = true, splashPictures = if (none == null) LaunchDecision.Pictures.Ready else LaunchDecision.Pictures.TooLate, opensToSearch = opensToSearch,
            hasLastTabPicture = hasLastTab, removesAnimations = request.isStill, age = age(), frame = 8.milliseconds,
        ))
        decision = now
        if (cover.decide(set.takeIf { now.splash != LaunchDecision.Splash.None })) activity.splashTurns()
        Signposter.end(Signposts.launchSplashBuild, build, none)
        decided(none)
        return now
    }

    private fun fits() = request.layout.run { cover.width == (size.width * scale + 0.5).toInt() && cover.height == (size.height * scale + 0.5).toInt() }

    /** The first frame has gone to the screen. */
    fun play(time: Long) = cover.play(time, age(), request.isStill)

    /** A process that was there long before its first window was not waited for. */
    private fun age() = (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()).milliseconds.takeIf { it < 60.seconds } ?: Duration.ZERO

    /** A key, Back or a link ends it, as a touch does. */
    fun end(): Boolean = cover.end()

    /** The window is not seen any more, or goes for good. */
    fun leave() = cover.leave()

    private fun open() {
        if (isOpen) return
        isOpen = true
        freeKeyboard()
        activity.splashOpens()
    }

    /** Android looks at the window's wish as the window gets the keys. Whoever ended the splash before that may want no keyboard, and the field has the focus. */
    private fun freeKeyboard() {
        val window = activity.window
        if (decor.hasWindowFocus()) return window.setSoftInputMode(softInput)
        // Android is told after this, in the same turn.
        activity.onceFocused = { val _ = decor.post { window.setSoftInputMode(softInput) } }
    }

    private fun gone(how: SplashEnding, layer: PaperAnswer) {
        TestIsolation.note("splash $how $layer")
        activity.splashGone()
    }
}
