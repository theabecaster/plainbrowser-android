package com.plainbrowser.core.browsercore

/**
 * Whether this window's picture may be taken for Recents (docs/plan/03, 2.7 item 1): not while anything private is or was just on screen. Each
 * thing that draws private content is an [Owner] of its own: it joins before its first frame and leaves after it is off the screen. One that never
 * leaves keeps the picture off: that shows an empty card in Recents, and the other way round would show what is private.
 *
 * This is the picture that Android keeps once the window was left. While Recents is open over it the card is the window itself, and [RecentsCover] hides that.
 *
 * @param setPictureEnabled `Activity.setRecentsScreenshotEnabled`
 */
class PrivatePixels(private val setPictureEnabled: (Boolean) -> Unit) {
    /** One thing on the screen, known by itself and not by its [source]: two stickers are two owners. Make one for each time something shows. */
    class Owner(val source: Source)

    enum class Source {
        PrivateMode, LockShield,

        /** The picture of the fold into private or out of it. */
        FoldPicture,
        Crossfade,

        /** Bars held in their private look. */
        HeldBars,

        /** The switcher's private side and its cards. */
        Switcher,
        Toast, Sticker,

        /** A sheet over a private page. */
        Sheet,
        BackPreview,
    }

    private val owners = mutableSetOf<Owner>()
    private var framesLeft = 0
    private var isInFront = true

    /** The system may take the window's picture. */
    var isPictureEnabled = true
        private set

    /** [owner] is about to draw. The picture is off when this returns, so a frame made after it is safe. Again by the same one is no other. */
    fun join(owner: Owner) {
        owners += owner
        framesLeft = 0
        if (isPictureEnabled) set(false)
    }

    /** [owner] is off the screen. Returns true when the frames without private content are to be reported ([frameCommitted]). */
    fun leave(owner: Owner): Boolean {
        if (!owners.remove(owner) || owners.isNotEmpty()) return false
        framesLeft = CLEAN_FRAMES
        return isInFront
    }

    /**
     * A whole frame that was drawn after the last [leave] was handed to the system. The second one lifts the ban: the first may not be visible yet.
     * True: report the next one too.
     */
    fun frameCommitted(): Boolean {
        if (!isInFront || framesLeft == 0) return false
        framesLeft -= 1
        if (framesLeft == 0) set(true)
        return framesLeft > 0
    }

    /** The window leaves the front, or is back. The ban never goes while it is away. Returns true when frames are to be reported again. */
    fun windowIsInFront(isInFront: Boolean): Boolean {
        this.isInFront = isInFront
        if (!isInFront || isPictureEnabled || owners.isNotEmpty()) return false
        framesLeft = CLEAN_FRAMES
        return true
    }

    private fun set(isEnabled: Boolean) {
        isPictureEnabled = isEnabled
        setPictureEnabled(isEnabled)
    }

    private companion object {
        const val CLEAN_FRAMES = 2
    }
}
