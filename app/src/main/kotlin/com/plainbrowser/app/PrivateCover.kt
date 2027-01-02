package com.plainbrowser.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver.OnWindowFocusChangeListener
import android.view.WindowInsets
import android.view.WindowManager.LayoutParams
import android.view.inspector.WindowInspector
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.RecentsCover
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.plainWindow
import com.plainbrowser.ui.designsystem.withPrivateLook

/**
 * The cover over a private window while Recents shows it. [rule] says when; here it is put over the whole window, and the keyboard and the window's own
 * dialogs go with it, for each of them is a window of its own that Recents shows too.
 */
internal class PrivateCover(private val activity: BrowserActivity, /** [isUp] has turned. */ private val turned: () -> Unit) {
    private val decor get() = activity.window.decorView as ViewGroup
    val rule = RecentsCover({ time, act -> decor.postDelayed(act, time.inWholeMilliseconds) }) { turn() }

    private var isPrivate = false
    private var view: PrivateCoverView? = null
    var isUp = false
        private set

    private val word = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // One of them may have lost the keys already, and tells it to nobody but its own listener.
            listen()
            rule.focus(isOurs = ownWindows().any(View::hasWindowFocus))
            rule.dialogsClose(intent.getStringExtra("reason"))
        }
    }

    /** The window shows its other mode. */
    fun follow(isPrivate: Boolean) {
        if (this.isPrivate == isPrivate) return
        this.isPrivate = isPrivate
        if (isPrivate) activity.firstFrame.after(::prepare) else end()
        turn()
    }

    private fun prepare() {
        if (!isPrivate || activity.isDestroyed) return
        cover()
        @Suppress("DEPRECATION") // Only to send it is. From other apps it is not taken: they could make the window dark.
        activity.registerReceiver(word, IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS), Context.RECEIVER_NOT_EXPORTED)
        isListening = true
    }

    private var isListening = false

    /** Also as the window goes for good. */
    fun end() {
        if (isListening) activity.unregisterReceiver(word)
        isListening = false
        forget()
    }

    private fun cover() = view ?: PrivateCoverView(activity.withPrivateLook(true)).also {
        it.contentDescription = activity.getString(Words.string.s_private_tabs_hidden_a8ee1c12)
        decor.addView(it, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view = it
    }

    private fun turn() {
        val now = rule.isUp && isPrivate
        if (now == isUp) return
        isUp = now
        turned()
        // The picture of a crossfade may be a private page's, and lies over everything.
        MotionPolicy.holdCrossfades(Motion.privateShieldLeaving)
        if (now) {
            isTyping = decor.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
            if (isTyping) decor.windowInsetsController?.hide(WindowInsets.Type.ime())
            hidden = ownWindows().filter { it !== decor }.associateWith(View::getAlpha)
            for (other in hidden.keys) other.alpha = 0f
            cover().cover()
        } else {
            view?.uncover()
            for ((other, alpha) in hidden) other.alpha = alpha
            hidden = emptyMap()
            giveKeyboard()
        }
    }

    // --- The keyboard ---

    /** The keyboard was up when the cover came. Its suggestions say what was typed. */
    private var isTyping = false

    /** Android shows a keyboard only to a window that has the keys. */
    private fun giveKeyboard() {
        if (isUp || !isTyping || !decor.hasWindowFocus()) return
        isTyping = false
        if (decor.findFocus()?.onCheckIsTextEditor() == true) decor.windowInsetsController?.show(WindowInsets.Type.ime())
    }

    // --- The keys, and the window's own dialogs ---

    private var hidden = emptyMap<View, Float>()
    private var heard = emptyList<View>()
    private val focus = OnWindowFocusChangeListener { hasFocus -> rule.focus(hasFocus) }

    private fun ownWindows() = WindowInspector.getGlobalWindowViews().filter { it === decor || it.context.plainWindow === activity }
    private val View.takesKeys get() = (layoutParams as LayoutParams).flags and LayoutParams.FLAG_NOT_FOCUSABLE == 0

    /** A dialog has its place among the windows before this one hears that the keys are gone. */
    fun windowFocus(hasFocus: Boolean) {
        if (!isPrivate) return rule.focus(hasFocus)
        rule.focus(hasFocus || ownWindows().any { it !== decor && it.takesKeys })
        giveKeyboard()
    }

    /** While a dialog has the keys, this window hears nothing of Recents, and nothing of the way back. */
    private fun listen() {
        forget()
        heard = ownWindows().filter { it !== decor && it.takesKeys }
        for (other in heard) other.viewTreeObserver.addOnWindowFocusChangeListener(focus)
    }

    private fun forget() {
        for (other in heard) if (other.viewTreeObserver.isAlive) other.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
        heard = emptyList()
    }
}
