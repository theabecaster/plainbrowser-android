package com.plainbrowser.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.view.WindowInsetsController
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.freshStartWait
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Plain begins anew, at the person's tap and at nothing else: an engine that did not start may do so in another process alone (docs/plan/02, 2.2). Every window that is
 * seen gets a [CoverActivity] over it, so it is left as for another app, and Android has what it keeps of it. Once everything is written this process ends. The covers see
 * that and go, and Android makes the windows anew, as after any other death: a private one without its pages. If something cannot be written nothing ends: the covers go,
 * and the button is there for another try. Main thread.
 *
 * @param write returns once Android has the state of the windows and the tabs are on the disk. False: they are not
 * @param end of this process
 */
internal class FreshStart(
    private val scope: CoroutineScope, private val isAnySeen: () -> Boolean, private val cover: () -> Unit, private val uncover: () -> Unit,
    private val write: suspend () -> Boolean, private val end: () -> Unit,
) {
    private var isAsked = false
    private var ending: Job? = null

    /** A second tap does nothing: Android lays another cover over one whose process is not there yet. */
    fun begin() {
        if (isAsked) return
        isAsked = true
        cover()
    }

    /** A window can no longer be seen. */
    fun left() {
        if (!isAsked || isAnySeen()) return
        ending?.cancel()
        ending = scope.launch {
            if (write()) return@launch end()
            isAsked = false
            uncover()
        }
    }

    /** One is back while this process still lives: the person went back from the cover, and wants no new start by now. Or the cover went, before it hid anything perhaps. */
    fun cameBack() {
        isAsked = false
        ending?.cancel()
        ending = null
    }

    companion object {
        /** Ends with this process, and whoever holds it from another one hears that. */
        val life = Binder()
        const val LIFE = "plain.life"
        const val COLOR = "plain.color"
    }
}

/** The window's paper, without a word, for the moment in which Plain's process ends and begins ([FreshStart]). It lives in a process of its own. */
class CoverActivity : Activity() {
    private val ended = IBinder.DeathRecipient { runOnUiThread(::finish) }
    private val line = Handler(Looper.getMainLooper())
    private var life: IBinder? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val color = intent.getIntExtra(FreshStart.COLOR, 0)
        window.setBackgroundDrawable(ColorDrawable(color))
        // The theme is the one of the phone's day or night, and a private window is dark in both.
        // Through the decor view, which this makes: a window without content has none yet, and Android 15 fails when it is asked for the bars without one.
        window.decorView.windowInsetsController?.setSystemBarsAppearance(if (Color.luminance(color) > 0.5f) LIGHT else 0, LIGHT)
        val life = intent.extras?.getBinder(FreshStart.LIFE) ?: return finish()
        try {
            life.linkToDeath(ended, 0)
            this.life = life
            // That process did not end: the window is there again under this, with its button.
            line.postDelayed(::finish, FixedChoices.freshStartWait.inWholeMilliseconds)
        } catch (_: RemoteException) { finish() }
    }

    override fun onDestroy() {
        line.removeCallbacksAndMessages(null)
        val _ = life?.unlinkToDeath(ended, 0)
        super.onDestroy()
    }

    private companion object { const val LIGHT = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS }
}
