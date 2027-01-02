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
import com.plainbrowser.core.browsercore.PrivateLockRules
import com.plainbrowser.core.browsercore.RecentsCover
import com.plainbrowser.platform.strings.R as Words
import com.plainbrowser.platform.strings.localizedString
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.MotionPolicy
import com.plainbrowser.ui.designsystem.PrivateCoverView
import com.plainbrowser.ui.designsystem.plainWindow
import com.plainbrowser.ui.designsystem.withPrivateLook

/**
 * What lies over a private window while Recents shows it, and while the private tabs are locked. [rule] says when Recents does; here it is put over the whole
 * window, and the keyboard and the window's own dialogs go with it, for each of them is a window of its own that is seen too.
 *
 * @param locks the window shows private tabs, and they are locked
 */
internal class PrivateCover(private val activity: BrowserActivity, private val locks: () -> Boolean, private val unlock: () -> Unit, private val leave: () -> Unit, private val changed: () -> Unit) {
    private enum class Face { None, Covered, Locked }

    private val decor get() = activity.window.decorView as ViewGroup
    val rule = RecentsCover({ time, act -> decor.postDelayed(act, time.inWholeMilliseconds) }) { look(moves = false) }

    private var isPrivate = false
    private var view: PrivateCoverView? = null
    private var face = Face.None
    val isUp get() = face != Face.None

    val isLocked get() = isPrivate && locks()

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
        if (this.isPrivate != isPrivate) {
            this.isPrivate = isPrivate
            if (isPrivate) activity.firstFrame.after(::prepare) else end()
        }
        look(moves = false)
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

    /** Its words or sizes of text are others. */
    fun remake() {
        val old = view ?: return
        decor.removeView(old)
        view = null
        face.let { if (it != Face.None) show(it, moves = false) else if (isPrivate) cover() }
    }

    private fun cover() = view ?: PrivateCoverView(
        activity.withPrivateLook(true),
        PrivateCoverView.Words(
            activity.getString(Words.string.s_private_tabs_hidden_a8ee1c12), activity.getString(Words.string.s_private_browsing_is_locked_b9c89fe9),
            activity.getString(Words.string.s_unlock_4ac709aa), activity.getString(Words.string.s_leave_private_c4c0f447),
        ),
    ).also {
        it.onUnlock = unlock
        it.onLeave = leave
        it.isAsking(isAsking)
        decor.addView(it, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view = it
    }

    /** @param moves somebody looks at the window: the locked screen comes with a fade of its words */
    fun look(moves: Boolean) {
        // Asked first: it may tell of a lock that has just ended, and that comes back here.
        val isLocked = isLocked
        val now = if (isLocked) Face.Locked else if (rule.isUp && isPrivate) Face.Covered else Face.None
        if (now == face) {
            hideOthers()
            return if (isLocked) show(now, moves = false) else Unit
        }
        val before = face
        face = now
        // The picture of a crossfade may be a private page's, and lies over everything.
        MotionPolicy.holdCrossfades(Motion.privateShieldLeaving)
        if (now == Face.None) {
            view?.uncover()
            // What was open over a private page is not given back over an ordinary one, nor as the last private tab goes: the window turns ordinary next.
            if (isPrivate && (before == Face.Covered || activity.privateTabs > 0)) for ((other, was) in hidden) was.giveTo(other)
            hidden.clear()
            changed()
            return giveKeyboard()
        }
        if (before == Face.None) isTyping = decor.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        // Also one that is still on its way up when it locks.
        if (isTyping || isLocked) decor.windowInsetsController?.hide(WindowInsets.Type.ime())
        // Nothing is typed under the locked screen, nor after it.
        if (isLocked) isTyping = false
        hideOthers()
        show(now, moves)
        changed()
    }

    /** Also one that opens while this stands. It is heard of when it takes the keys: Plain has no window that takes none. */
    private fun hideOthers() {
        if (isUp) for (other in ownWindows()) if (other !== decor) hidden.getOrPut(other) { Shown(other) }.hide(other, isDeaf = face == Face.Locked)
    }

    private fun show(face: Face, moves: Boolean) {
        if (face == Face.Covered) return cover().cover()
        val count = activity.privateTabs
        cover().lock(if (count == 0) null else PrivateLockRules.hiddenTabs(count).read(activity::localizedString), moves)
    }

    /** The owner is being asked: a second tap has nothing to do. */
    fun isAsking(isOn: Boolean) {
        isAsking = isOn
        view?.isAsking(isOn)
        // One that opened under the system's question took no keys from this window.
        hideOthers()
    }

    private var isAsking = false

    /** A window of ours over this one, as it was before it was hidden. */
    private inner class Shown(other: View) {
        private val alpha = other.alpha
        private val importance = other.importantForAccessibility
        private val flags = (other.layoutParams as LayoutParams).flags and DEAF

        /** @param isDeaf it lies over the locked screen's buttons: touches and keys go past it */
        fun hide(other: View, isDeaf: Boolean) {
            other.alpha = 0f
            other.importantForAccessibility = if (isDeaf) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else importance
            set(other, if (isDeaf) DEAF else flags)
        }

        fun giveTo(other: View) {
            other.alpha = alpha
            other.importantForAccessibility = importance
            set(other, flags)
        }

        private fun set(other: View, flags: Int) {
            val now = other.layoutParams as LayoutParams
            if (!other.isAttachedToWindow || now.flags and DEAF == flags) return
            now.flags = now.flags and DEAF.inv() or flags
            activity.windowManager.updateViewLayout(other, now)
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

    private val hidden = HashMap<View, Shown>()
    private var heard = emptyList<View>()
    private val focus = OnWindowFocusChangeListener { hasFocus -> rule.focus(hasFocus) }

    private fun ownWindows() = WindowInspector.getGlobalWindowViews().filter { it === decor || it.context.plainWindow === activity }
    private val View.takesKeys get() = (layoutParams as LayoutParams).flags and LayoutParams.FLAG_NOT_FOCUSABLE == 0

    /** A dialog has its place among the windows before this one hears that the keys are gone. */
    fun windowFocus(hasFocus: Boolean) {
        if (!isPrivate) return rule.focus(hasFocus)
        rule.focus(hasFocus || ownWindows().any { it !== decor && it.takesKeys })
        hideOthers()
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

    private companion object { const val DEAF = LayoutParams.FLAG_NOT_TOUCHABLE or LayoutParams.FLAG_NOT_FOCUSABLE }
}
