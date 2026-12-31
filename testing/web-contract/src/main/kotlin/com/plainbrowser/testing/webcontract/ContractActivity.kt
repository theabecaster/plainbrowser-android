package com.plainbrowser.testing.webcontract

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * The window that the engine's views stand in: a page that nobody could see gets no layout, few frames and slow timers. Each case has one of its
 * own: AndroidX Test finishes every activity when a test starts and when it ends (`ActivityFinisherRunListener`), whoever started it.
 */
class ContractActivity : Activity() {
    lateinit var ground: FrameLayout
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Fingers and keys go to the view itself: no keyboard moves it.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        ground = FrameLayout(this)
        // The phone is a person's: its own password store shall neither offer anything here nor keep what a case types.
        ground.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setContentView(ground)
    }
}
