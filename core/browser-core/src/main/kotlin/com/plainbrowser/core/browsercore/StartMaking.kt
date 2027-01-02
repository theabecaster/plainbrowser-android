package com.plainbrowser.core.browsercore

import kotlin.time.Duration

/** Whether a start screen that comes is made in front of the person: blank paper, its parts pressed up out of it. The shell fills in what it sees. */
enum class StartMaking {
    /** The start screen is simply there. */
    Plain,
    Made,
    /** Made first, the keyboard up at once; the search comes over it `FixedChoices.newTabSheetDelay` later, or at the first input. */
    MadeThenSearch;

    enum class Door {
        /** New Tab by hand, or by a command while Plain is open. */
        NewTab,
        /** The swipe past the last tab: the card that slid in already shows it finished. */
        Swipe,
        /** New Tab where an untouched start screen is already on screen. */
        TakesFallback,
        /** The last tab closed: no field opens. */
        LastTabClosed,
        /** Launch, the intro's end, a restored or synced tab, another profile, a page on its way. */
        Other,
    }

    companion object {
        /**
         * @param canPlay nothing asks for less motion (the system's animations off, the battery saver, a hot phone, TalkBack)
         * @param searchCoversIt the open search covers the place from its first frame whatever the order: a wide window, where the field's card hangs
         * from the top bar
         * @param pours private's ink rises over the window, or drains from it: one motion at a time, and the search comes at once under it
         * @param sinceLast the time since the last one was made; null for never
         */
        fun decide(door: Door, canPlay: Boolean, searchCoversIt: Boolean, pours: Boolean = false, sinceLast: Duration?): StartMaking = when {
            !canPlay || pours -> Plain
            sinceLast != null && sinceLast < FixedChoices.startMakingRest -> Plain
            door == Door.NewTab -> if (searchCoversIt) Plain else MadeThenSearch
            door == Door.LastTabClosed -> Made
            else -> Plain
        }
    }
}
