package com.plainbrowser.ui.designsystem

import com.plainbrowser.core.browsercore.HapticKind
import com.plainbrowser.core.browsercore.ToastPlace
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/** What [ToastTurns] moves. Shares run from 0 to 1, and a spring that bounces passes them by a little. */
internal interface ToastPaper {
    /** Takes a toast's words and button. The paper keeps the shape it has until [setShape] says how far it is on its way to the new one. */
    fun fill(toast: Toast)
    fun setVisible(isVisible: Boolean)
    fun setInk(ink: Float)
    /** How far under its place the paper is, in dp. */
    fun setLift(lift: Float)
    fun setWords(ink: Float)
    fun setShape(share: Float)
    fun crossfade(change: () -> Unit)
    fun feel(haptic: HapticKind)
    /** What TalkBack finds on the paper, null for nothing yet. [isAloud]: it says it now, unasked. */
    fun say(words: String?, isAloud: Boolean)
    /** The toast is gone: nothing of it is kept, its act and what that holds above all. */
    fun clear()
}

/**
 * One toast on its way through its place, from the act that shows it until it is over; one that is put aside and comes back is the same. All that began
 * on it is its own and ends with it: a finger, a key, a menu, what is still to be said. So nothing meant for one toast ever reaches the next.
 *
 * @property isHeard it was felt and heard, or had nothing to say
 */
internal class Showing(val toast: Toast) {
    var isHeard = false
}

/** What a finger on a toast is for. */
internal enum class ToastHit { None, Paper, Button }

/**
 * A toast's comings and goings (`ToastView` in DesignSystem/Toast.swift): what a touch, a clock or the app does to it, and how the paper moves. What
 * it shows and what waits to come back is [ToastPlace]'s. Nothing runs at rest but the one clock that ends it.
 *
 * Whoever presses says on what: [met] is the toast whose words a person sees or hears, and only while that is the one that is up does a press, a swipe, a
 * menu or a dismissal do anything ([owns]). A finger, and a key that is held, keep the one they came down on.
 *
 * @param lasting how long the phone wants a toast to stay that asked for so long. It may lengthen the time, never shorten it.
 */
internal class ToastTurns(
    private val paper: ToastPaper, private val stage: MotionStage, private val later: Later, private val voice: ToastVoice,
    private val lasting: (Toast, Duration) -> Duration,
) {
    private enum class Phase { Hidden, Up, Leaving }

    private val place = ToastPlace<Showing>()
    private var phase = Phase.Hidden
    /** The one on screen, also while it leaves. */
    private var showing: Showing? = null
    val toast get() = showing?.toast
    /** The one whose words and button are on the paper: while they change, still the one before. */
    var met: Showing? = null
        private set
    private var stopClock: (() -> Unit)? = null
    private var goesAt = 0L
    private var isTouched = false
    /** Whose menu is open. */
    private var menu: Showing? = null
    /** A touch can still bring a leaving toast back: its time ran out, nobody sent it away. */
    private var canComeBack = false
    /** Its place is free once it is gone: nothing came over it. */
    private var givesWay = false
    /** The old words are on their way out. */
    private var isChangingWords = false
    /** What waits may come once somebody can see it. */
    private var owesNext = false

    /** Its window is on the screen. In the background nothing counts down, nothing is felt or heard, and what waits stays where it is. */
    var isSeen = true
        set(value) {
            if (field == value) return
            field = value
            runClock()
            if (!value) return voice.drop()
            speakUp()
            if (!owesNext) return
            owesNext = false
            didLeave?.invoke()
        }

    /** TalkBack stands on it. */
    var isFocused = false
        set(value) {
            if (field == value) return
            field = value
            runClock()
        }

    private val ink = SpringDriver(Motion.reflow, restDistance = LEAST_INK)
    private val inkFade = CurveDriver()
    private val lift = SpringDriver(Motion.reflow, restDistance = LEAST_LIFT)
    private val shape = SpringDriver(Motion.reflow, value = 1.0, restDistance = LEAST_INK)
    private val wordsFade = CurveDriver()
    private var words = 1.0

    /** Runs as a toast starts to show. */
    var willShow: (() -> Unit)? = null
    /** Runs as a toast starts to show and once it is gone, so the host ties the place to the keyboard only meanwhile. */
    var placementChanged: (() -> Unit)? = null
    /** Runs once a toast is gone and its place is free (not after [hide]): what waits may come. */
    var didLeave: (() -> Unit)? = null

    val isShowing get() = phase == Phase.Up
    val isOnScreen get() = phase != Phase.Hidden
    val message get() = if (isShowing) toast?.text else null
    /** When it goes by itself, on the stage's clock; null when none is up, when it stays, and when its moment has come. One that waits has its whole time before it. */
    val ends: Long? get() {
        val toast = toast?.takeIf { isShowing } ?: return null
        return (if (stopClock == null) endOf(toast) else goesAt)?.takeIf { it > stage.clock.now() }
    }
    val isFree get() = phase == Phase.Hidden && place.isFree
    val isBusy get() = place.isBusy

    // --- Showing ---

    fun show(toast: Toast, animated: Boolean = true) {
        val next = Showing(toast)
        hold(next)
        present(next, animated)
    }

    private fun hold(showing: Showing) = place.show(ToastPlace.Toast(showing, showing.toast.id, showing.toast.stays))

    /** What waits may come ([ToastPlace.goOn]). One that was put aside was heard and felt the first time. */
    fun goOn(isCovered: Boolean, isSearchOpen: Boolean, next: () -> Boolean) {
        if (!isSeen) {
            owesNext = true
            return
        }
        ToastPlace.goOn(place, isCovered, isSearchOpen, next)?.let { present(it.element, animated = true) }
    }

    private fun present(next: Showing, animated: Boolean) {
        willShow?.invoke()
        val before = phase
        val ended = if (before == Phase.Up) toast?.ended else null
        voice.drop()
        showing = next
        phase = Phase.Up
        ended?.invoke()
        // The end of the one before has shown another, or taken this one down.
        if (!isUp(next)) return
        paper.say(null, isAloud = false)
        placementChanged?.invoke()
        runClock()
        if (before == Phase.Up) changeWords() else come(next, before, animated)
        speakUp()
    }

    private fun isUp(it: Showing?) = it != null && it === showing && phase == Phase.Up

    private fun come(next: Showing, before: Phase, animated: Boolean) {
        dropChange()
        fill(next)
        paper.setShape(1f)
        if (before == Phase.Hidden) {
            setInk(0.0)
            setLift(next.toast.away(ARRIVES_FROM))
            paper.setVisible(true)
        }
        if (animated) arrive() else stand()
    }

    private fun fill(next: Showing) {
        met = next
        paper.fill(next.toast)
    }

    /** Says the one that is up, once: after whoever speaks, and where somebody can see it. TalkBack finds one that was heard before without a word. */
    private fun speakUp() {
        val own = showing ?: return
        if (phase != Phase.Up || !isSeen) return
        val words = own.toast.announcement ?: own.toast.text
        if (own.isHeard) return paper.say(words, isAloud = false)
        voice.speak(words) {
            own.isHeard = true
            own.toast.haptic?.let(paper::feel)
            // Whoever feels it may show another.
            if (!isUp(own)) return@speak
            paper.say(words, isAloud = true)
            if (stopClock == null) runClock()
        }
    }

    /** Below its place, or above it for one that hangs under a bar. */
    private fun Toast.away(distance: Double) = if (hangsUnderBar) -distance else distance

    private fun arrive() = move(1.0, 0.0, Motion.reflow, completion = null)

    private fun stand() {
        inkFade.stop()
        setInk(1.0)
        setLift(0.0)
    }

    /** Where the person asked for less movement the paper stands still, and only its ink comes and goes. */
    private fun move(toInk: Double, toLift: Double, spring: Spring, completion: (() -> Unit)?) {
        if (stage.reducesMotion) {
            val from = ink.stop()
            setLift(0.0)
            val fade = Motion.crossfade
            return inkFade.run(fade.duration, fade.curve, stage, completion) { setInk(from + (toInk - from) * it) }
        }
        inkFade.stop()
        lift.animate(toLift, stage, spring = spring) { paper.setLift(it.toFloat()) }
        ink.animate(toInk, stage, spring = spring, completion = completion) { paper.setInk(it.toFloat()) }
    }

    private fun setInk(to: Double) {
        ink.jump(to)
        paper.setInk(to.toFloat())
    }

    private fun setLift(to: Double) {
        lift.jump(to)
        paper.setLift(to.toFloat())
    }

    private fun setWords(to: Double) {
        words = to
        paper.setWords(to.toFloat())
    }

    /** Never two texts at once: the old words go, the paper takes its new shape, the new words come. A third toast meanwhile only changes which words. */
    private fun changeWords() {
        if (isChangingWords) return
        isChangingWords = true
        val from = words
        wordsFade.run(Motion.stepFadeOut, Curve.Linear, stage, completion = ::bringWords) { setWords(from * (1 - it)) }
    }

    private fun bringWords() {
        isChangingWords = false
        val next = showing ?: return
        val stands = stage.reducesMotion
        if (stands) {
            shape.jump(1.0)
            paper.crossfade {
                fill(next)
                paper.setShape(1f)
            }
        } else {
            shape.jump(0.0)
            fill(next)
            paper.setShape(0f)
            shape.animate(1.0, stage) { paper.setShape(it.toFloat()) }
        }
        val wait = if (stands) Duration.ZERO else Motion.selectionLabelInDelay
        val whole = wait + Motion.selectionLabelIn
        val waits = wait / whole
        wordsFade.run(whole, Curve.Linear, stage) { setWords(((it - waits) / (1 - waits)).coerceAtLeast(0.0)) }
    }

    /** No words are on their way: they stand as they are filled in. */
    private fun dropChange() {
        isChangingWords = false
        wordsFade.stop()
        shape.jump(1.0)
        setWords(1.0)
    }

    // --- Leaving ---

    private fun stopClock() {
        stopClock?.invoke()
        stopClock = null
    }

    /** A finger, TalkBack or its open menu is on it, nobody can see it, or somebody has yet to hear it. */
    private fun waits(own: Showing) = isTouched || isFocused || menu != null || !isSeen || (voice.isRead && !own.isHeard)

    /** Gone after its time, from now. What it waits for gives it its whole time again. */
    private fun runClock() {
        stopClock()
        val own = showing ?: return
        if (phase != Phase.Up || waits(own)) return
        goesAt = endOf(own.toast) ?: return
        stopClock = later.after((goesAt - stage.clock.now()).coerceAtLeast(0).nanoseconds) {
            stopClock = null
            place.left()
            go(animated = true, comesBack = true, next = true)
        }
    }

    /** When [toast] goes, if its time begins now. */
    private fun endOf(toast: Toast) = when (val stay = toast.stay) {
        is Toast.Stay.Timed -> stage.clock.now() + maxOf(stay.duration, lasting(toast, stay.duration)).inWholeNanoseconds
        is Toast.Stay.Until -> stay.end
        else -> null
    }

    /** The app takes it down (a screen comes over it). One that stays is put aside until [goOn]. */
    fun hide(animated: Boolean) {
        place.hide()
        go(animated, comesBack = false, next = false)
    }

    /** The offer of an earlier act goes; a toast that stays is nobody's offer. */
    fun hideOffer() { if (isBusy) leave() }

    /** Takes down the toast about [id], wherever it waits. */
    fun remove(id: String) { if (place.remove(id)) leave() }

    /** Done with, for good: what waited comes next. */
    private fun leave() {
        place.left()
        go(animated = true, comesBack = false, next = true)
    }

    private fun go(animated: Boolean, comesBack: Boolean, next: Boolean) {
        stopClock()
        voice.drop()
        val leaving = showing
        val ended = if (phase == Phase.Up) leaving?.toast?.ended else null
        when {
            phase == Phase.Hidden -> return
            !animated -> {
                gone()
                ended?.invoke()
            }
            phase == Phase.Leaving -> {
                canComeBack = canComeBack && comesBack
                givesWay = givesWay && next
            }
            else -> {
                phase = Phase.Leaving
                canComeBack = comesBack
                givesWay = next
                // Before the way out, which is none where nobody sees it. It may show the next one, and then this one is not on its way any more.
                ended?.invoke()
                if (phase != Phase.Leaving || showing !== leaving) return
                move(0.0, toast?.away(LEAVES_TO) ?: 0.0, Motion.quick) {
                    gone()
                    if (givesWay) didLeave?.invoke()
                }
            }
        }
    }

    private fun gone() {
        phase = Phase.Hidden
        showing = null
        met = null
        menu = null
        isTouched = false
        isFocused = false
        inkFade.stop()
        dropChange()
        setInk(0.0)
        setLift(0.0)
        paper.setVisible(false)
        paper.say(null, isAloud = false)
        paper.clear()
        placementChanged?.invoke()
    }

    // --- Touches ---

    /**
     * Only the paper takes a finger; around it the page is under it. As the toast leaves it still holds its place, so a tap meant for it never lands on
     * the page.
     */
    fun hit(isOnPaper: Boolean, isOnButton: Boolean): ToastHit {
        val toast = toast ?: return ToastHit.None
        val answers = phase == Phase.Up || canComeBack
        return when {
            isOnButton && toast.button != null && met === showing && answers -> ToastHit.Button
            isOnPaper && !toast.takesOnlyItsButton -> ToastHit.Paper
            else -> ToastHit.None
        }
    }

    /** Whether what a person does to [on] still does anything: it is up, with its own words on the paper. The one rule of every press ([met]). */
    fun owns(on: Showing?) = isUp(on) && met === on

    /** A finger on it: it waits, or comes back. */
    fun touchDown(on: Showing?) {
        isTouched = true
        runClock()
        if (on == null || on !== showing || phase != Phase.Leaving || !canComeBack) return
        phase = Phase.Up
        hold(on)
        arrive()
        if (!on.isHeard) speakUp()
    }

    fun touchUp(on: Showing?) {
        isTouched = false
        if (owns(on) && on?.toast?.stay == Toast.Stay.UntilTouched) leave() else runClock()
    }

    fun touchCancelled() {
        isTouched = false
        runClock()
    }

    fun press(on: Showing?) {
        isTouched = false
        if (!owns(on)) return runClock()
        leave()
        on?.toast?.action?.invoke()
    }

    /** The choices of its menu, which holds it until [menuClosed]; null when there is nothing to open. */
    fun openMenu(on: Showing?): List<Toast.Choice>? {
        if (!owns(on)) return null
        isTouched = false
        menu = on
        runClock()
        return on?.toast?.menu
    }

    fun menuClosed(on: Showing?) {
        if (menu !== on) return
        menu = null
        runClock()
    }

    /** A choice of a button's menu: its toast goes, then the choice happens. */
    fun choose(choice: Toast.Choice) {
        menu = null
        if (isShowing && toast?.menu.orEmpty().any { it === choice }) leave() else runClock()
        choice.action()
    }

    fun swipedDown(on: Showing?) {
        isTouched = false
        if (!owns(on)) return runClock()
        on?.toast?.swiped?.invoke()
        if (owns(on)) leave()
    }

    fun dismiss(on: Showing?): Boolean {
        if (!owns(on)) return false
        leave()
        return true
    }

    /** Escape is meant for whichever is up. */
    /** False when there is nothing to close. */
    fun escape(): Boolean {
        if (phase != Phase.Up) return false
        leave()
        return true
    }

    private companion object {
        const val ARRIVES_FROM = 12.0
        const val LEAVES_TO = 8.0
        const val LEAST_INK = 0.002
        const val LEAST_LIFT = 0.1
    }
}
