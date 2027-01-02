package com.plainbrowser.core.browsercore

/**
 * Whether a pull may load the page again, which only the page can say (`overscroll-behavior: none`), and its answer takes a moment. The page goes with the finger
 * meanwhile; only the arrow waits.
 *
 * The question is the page's and not the pull's: every pull of it waits for the same answer, and for [FixedChoices.pullAnswerLongest] once. One that was let go while
 * armed has its load coming until then, whatever the next finger does. Another page ends all of it ([ended]).
 */
class PullConsent {
    enum class Act {
        None,

        /** The arrow goes back, and nothing loads. */
        Leave,
        Reload,
    }

    private var mayReload: Boolean? = null
    private var isAsked = false
    private var isDown = false

    /** It was let go while armed, before the answer. */
    private var isOwed = false

    /** The arrow is seen. */
    val isGiven get() = isDown && mayReload == true
    val isAwaited get() = mayReload == null

    /**
     * @param known what the page has said before
     * @return its time begins now, and [waited] is due at the end of it
     */
    fun began(known: Boolean?): Boolean {
        isDown = true
        if (known != null) mayReload = known
        if (!isAwaited || isAsked) return false
        isAsked = true
        return true
    }

    /** The page's answer. One that says no counts as long as the finger is there, also after [waited]. */
    fun answered(mayReload: Boolean): Act {
        val isNews = this.mayReload != mayReload
        this.mayReload = mayReload
        val isDue = isOwed
        isOwed = false
        return when {
            mayReload -> if (isDue) loads() else Act.None
            isNews && (isDown || isDue) -> Act.Leave
            else -> Act.None
        }
    }

    /** It took too long: that counts as a yes. */
    fun waited(): Act = if (isAsked && isAwaited) answered(mayReload = true) else Act.None

    fun lifted(isArmed: Boolean): Act {
        if (!isDown) return Act.None
        isDown = false
        return when {
            mayReload == false -> Act.Leave
            !isArmed -> if (isOwed) Act.None else Act.Leave
            mayReload == true -> loads()
            else -> Act.None.also { isOwed = true }
        }
    }

    /** A finger that is there has had its load with that. */
    private fun loads(): Act {
        isDown = false
        return Act.Reload
    }

    /** Another page, or another tab. */
    fun ended() {
        mayReload = null
        isAsked = false
        isDown = false
        isOwed = false
    }
}
