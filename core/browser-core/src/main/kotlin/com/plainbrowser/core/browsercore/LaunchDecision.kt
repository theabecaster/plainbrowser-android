package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/**
 * The one decision of a launch (docs/plan/03, 2.9.5): who shows a splash, how long the system's own may stay, and when the keyboard comes. Asked
 * once, as the window is made. iOS spreads it over LaunchSplash.swift (`LaunchSplashPlan`), `BrowserViewController+Launch.swift` and
 * `LaunchKeyboardHold`.
 */
data class LaunchDecision(
    val splash: Splash,
    val systemSplash: SystemSplash,
    /** The longest the first frame waits for the last tab's picture. Later it fades in. */
    val pictureWait: Duration,
    /** Null: this launch opens on a page. */
    val keyboard: Keyboard?,
    val firstFrame: FirstFrame,
    /** What keeps the keyboard down, taken before the first frame. */
    val holds: Set<LaunchKeyboardHolds.Hold> = emptySet(),
) {
    /** 1. Plain's splash. */
    enum class Splash {
        None,

        /** Press, burst, fold, dive. */
        Dive,

        /** Press, burst, fold, then the intro opens round the mark. */
        Intro,

        /** Animations are removed: the mark stands still, already folded, then a short crossfade. */
        Still,

        /** The intro's own first frame, with its paper and the mark at rest. */
        IntroAtRest,
    }

    /** 2. When the system's splash goes. */
    sealed interface SystemSplash {
        data object AtFirstFrame : SystemSplash

        /** Held until the splash's pictures are ready, or for this long at most; then the launch is decided again. */
        data class ForPictures(val atMost: Duration) : SystemSplash
    }

    /** 4. When the keyboard is asked for. The field has the focus before the first frame, whenever that is. */
    enum class Keyboard {
        AtFirstFrame,

        /** [LaunchKeyboardHolds]: the last hold goes. */
        WhenHoldsGo,

        /** The intro ends. */
        AfterIntro,
    }

    /** 5. What `launch.firstFrame` ends on. */
    enum class FirstFrame { Splash, Intro, LastTabPicture, LastTabPaper, Page, Field }

    /** The start as the window finds it. */
    data class Launch(
        /** The first window of a cold start, from the launcher. False for a link, a tile, a widget, a shortcut, a share and every other window. */
        val isFromLauncher: Boolean,
        /** The intro has not been done on this device. */
        val isFirstRun: Boolean = false,
        val splashPictures: Pictures = Pictures.Missing,
        /** It opens on the search field, not on the last tab. */
        val opensToSearch: Boolean = false,
        /** The last tab's picture is on disk. */
        val hasLastTabPicture: Boolean = false,
        val removesAnimations: Boolean = false,
        /** An update intro may be due. */
        val updateIntroMayShow: Boolean = false,
        /** Since the process started. */
        val age: Duration = Duration.ZERO,
        /** One frame of this screen. */
        val frame: Duration,
    )

    enum class Pictures {
        /** In the cache, or made in time. */
        Ready,

        /** They are being drawn. */
        Missing,

        /** They did not come in time, or could not be drawn. */
        TooLate,
    }

    companion object {
        /** The first row that fits wins. */
        fun of(launch: Launch): LaunchDecision {
            if (!launch.isFromLauncher) return withoutSplash(launch, pictureWait = Duration.ZERO)
            val hasSplash = launch.splashPictures == Pictures.Ready
            val decision = when {
                launch.isFirstRun && hasSplash -> firstRun(if (launch.removesAnimations) Splash.Still else Splash.Intro)
                launch.isFirstRun -> firstRunWithoutPictures(launch)
                hasSplash -> LaunchDecision(
                    if (launch.removesAnimations) Splash.Still else Splash.Dive, SystemSplash.AtFirstFrame, pictureWait = Duration.ZERO,
                    keyboard = Keyboard.WhenHoldsGo.takeIf { launch.opensToSearch }, firstFrame = FirstFrame.Splash
                )
                else -> withoutSplash(launch, pictureWait = FixedChoices.launchPictureWait)
            }
            if (decision.keyboard != Keyboard.WhenHoldsGo) return decision
            return decision.copy(holds = buildSet {
                if (decision.splash != Splash.None) add(LaunchKeyboardHolds.Hold.Splash)
                if (launch.updateIntroMayShow) add(LaunchKeyboardHolds.Hold.UpdateIntro)
            })
        }

        private fun firstRun(splash: Splash) = LaunchDecision(
            splash, SystemSplash.AtFirstFrame, Duration.ZERO, Keyboard.AfterIntro,
            if (splash == Splash.IntroAtRest) FirstFrame.Intro else FirstFrame.Splash
        )

        private fun firstRunWithoutPictures(launch: Launch): LaunchDecision {
            // A launch whose mark stands still never waits.
            val wait = if (launch.removesAnimations) Duration.ZERO else firstRunWait(launch.age, launch.frame)
            if (launch.splashPictures == Pictures.TooLate || wait == Duration.ZERO) return firstRun(Splash.IntroAtRest)
            return firstRun(Splash.Intro).copy(systemSplash = SystemSplash.ForPictures(wait))
        }

        private fun withoutSplash(launch: Launch, pictureWait: Duration): LaunchDecision {
            val keyboard = when {
                !launch.opensToSearch -> null
                launch.updateIntroMayShow && launch.isFromLauncher -> Keyboard.WhenHoldsGo
                else -> Keyboard.AtFirstFrame
            }
            val firstFrame = when {
                launch.opensToSearch -> FirstFrame.Field
                !launch.isFromLauncher -> FirstFrame.Page
                else -> if (launch.hasLastTabPicture) FirstFrame.LastTabPicture else FirstFrame.LastTabPaper
            }
            val wait = if (firstFrame == FirstFrame.LastTabPicture) pictureWait else Duration.ZERO
            return LaunchDecision(Splash.None, SystemSplash.AtFirstFrame, wait, keyboard, firstFrame)
        }

        /**
         * How long a first run may wait for its pictures: [FixedChoices.splashFirstRunWait], or what is left of the launch's limit less one frame,
         * whichever is shorter. Android counts a launch from the start of the process, iOS from its own first code.
         */
        fun firstRunWait(age: Duration, frame: Duration): Duration =
            minOf(FixedChoices.splashFirstRunWait, FixedChoices.launchFirstFrameLimit - age - frame).coerceAtLeast(Duration.ZERO)
    }
}

/**
 * What keeps the keyboard down at a launch that opens on the search field (iOS: `LaunchKeyboardHold`; docs/plan/03, 2.9.5, "Two holds"). Both are
 * taken before the first frame. The keyboard is asked for once, when the last goes, and only if the field still has the focus.
 */
class LaunchKeyboardHolds {
    enum class Hold {
        /**
         * It goes at the first of these: [FixedChoices.splashKeyboardAt] into the dive; the start of the crossfade where there is no dive; a touch
         * or a key that ends the splash, right after it is handled; the splash gone for any other reason.
         */
        Splash,

        /** It goes when the check says that no update intro shows, or when the intro closes. One that comes late takes it again. */
        UpdateIntro,
    }

    private val held = mutableSetOf<Hold>()

    val isHeld: Boolean get() = held.isNotEmpty()

    /** True: the keyboard, if it is up, goes down; the field keeps the focus. */
    fun take(hold: Hold): Boolean = held.add(hold) && held.size == 1

    /** True: ask for the keyboard now. Releasing one that is not held does nothing. */
    fun release(hold: Hold, fieldHasFocus: Boolean): Boolean = held.remove(hold) && held.isEmpty() && fieldHasFocus
}

/** A keyboard that a field asked for. Android gives none to a window without the focus, so the wish stays until it can be granted, and is granted once. */
class OwedKeyboard {
    private var isOwed = false

    fun ask() { isOwed = true }
    fun drop() { isOwed = false }

    /** True: show it now. [isWanted]: the field is still open, and nothing lies over it. */
    fun give(isWanted: Boolean, isHeld: Boolean, hasWindowFocus: Boolean): Boolean {
        if (!isWanted) isOwed = false
        if (!isOwed || isHeld || !hasWindowFocus) return false
        isOwed = false
        return true
    }
}

/** The first key ends the splash. A letter for the field that waits under it is written all the same; any other key does nothing else, up to its release. */
class SplashKey {
    private var held: Int? = null

    /** True: nobody else gets it. [ends]: ends the splash, and says whether there was one. */
    fun takes(code: Int, isDown: Boolean, isText: Boolean, ends: () -> Boolean): Boolean {
        if (code == held) return true.also { if (!isDown) held = null }
        if (!isDown || !ends() || isText) return false
        held = code
        return true
    }
}
