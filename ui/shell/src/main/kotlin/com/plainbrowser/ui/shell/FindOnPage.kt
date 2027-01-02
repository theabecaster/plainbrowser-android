package com.plainbrowser.ui.shell

import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.findWaitsForKeyboard
import com.plainbrowser.core.signposts.Signposter
import com.plainbrowser.core.signposts.Signposts
import com.plainbrowser.engine.web.Found
import com.plainbrowser.engine.web.PageFind
import com.plainbrowser.ui.designsystem.Motion
import com.plainbrowser.ui.designsystem.SpringDriver
import com.plainbrowser.ui.designsystem.ViewStage
import com.plainbrowser.ui.designsystem.isPrivateLook
import com.plainbrowser.ui.designsystem.moveOrCrossfade
import java.util.UUID

/** What Find on Page needs of the screen. */
internal interface FindHost {
    /** Begins a search in the page on screen. Null: there is none that can be searched. */
    fun begin(found: (Found?) -> Unit, ended: () -> Unit): PageFind?
    val address: String?
    fun add(bar: FindBar)
    /** It has opened or closed: the rules are asked anew. */
    fun changed()
    /** How much of the page's own bar is there, from 0 to 1. */
    fun fadeBars(share: Float)
    /** It has come, or has gone. */
    fun arrived()
    /** The keyboard's place is another one. */
    fun layOut()
    /** Its field has left. */
    fun passKeysOn()
}

/**
 * Find on Page in one window (docs/plan/03, SH-165): the page's bar fades and [FindBar] takes its place, until the person, another page or another tab closes it. The page's bar always comes back.
 * Main thread.
 */
internal class FindOnPage(private val screen: ViewGroup, private val host: FindHost) : FindBarActions {
    /** Made at the first opening. */
    var bar: FindBar? = null
        private set
    private var find: PageFind? = null
    private val last = LastFound(screen.context.isPrivateLook)
    private val room = RoomForKeyboard()
    private val way = SpringDriver(Motion.quick, restDistance = 0.001)
    private val stage by lazy(LazyThreadSafetyMode.NONE) { ViewStage(bar!!) }
    private var openedOn: String? = null

    /** Each opening is another thing to Back. Null: it is closed. */
    var opening: UUID? = null
        private set
    val isOpen get() = opening != null
    /** The page's bar has faded away. */
    val isAlone get() = isOpen && way.value == 1.0
    /** What of the keyboard the pages make room for, in pixels. */
    val keyboard get() = room.height

    fun open(id: UUID, keyboard: Int, hasKeyboard: Boolean) {
        if (isOpen) return takeKeys()
        openedOn = host.address
        find = host.begin(::found, ::ended) ?: return
        opening = id
        Signposter.event(Signposts.findOnPage)
        val bar = bar ?: FindBar(screen.context, this).also {
            bar = it
            host.add(it)
        }
        val words = last.on(openedOn)
        bar.open(words)
        bar.told(hasKeyboard)
        room.told(keyboard, isRising = false)
        // The match is brought into what the keyboard leaves of the page. Where none comes, nobody says so.
        if (words.isNotEmpty()) bar.postDelayed(seeks, FixedChoices.findWaitsForKeyboard.inWholeMilliseconds)
        host.changed()
        go(1.0)
        takeKeys()
    }

    fun takeKeys() {
        val text = bar?.text ?: return
        text.requestFocus()
        text.post { if (isOpen) text.windowInsetsController?.show(WindowInsets.Type.ime()) }
    }

    fun close(animates: Boolean = true) {
        find?.close()
        leave(host.address, animates)
    }

    /** At once, also one that still leaves. */
    fun finish() {
        close(animates = false)
        if (bar?.visibility == View.VISIBLE) go(0.0, animates = false)
    }

    /** Another document: its address may be there already, and the words were not for that. */
    private fun ended() = leave(openedOn, animates = true)

    private fun leave(address: String?, animates: Boolean) {
        val bar = bar?.takeIf { isOpen } ?: return
        opening = null
        find = null
        last.keep(bar.words, address)
        bar.removeCallbacks(seeks)
        bar.windowInsetsController?.hide(WindowInsets.Type.ime())
        // The keys come to the screen and not to whatever stands first in the window: the page would answer to them.
        if (bar.hasFocus()) screen.requestFocus()
        bar.isLeaving = true
        room.end()
        host.changed()
        host.layOut()
        go(0.0, animates)
        host.passKeysOn()
    }

    private fun go(to: Double, animates: Boolean = true) {
        if (!animates) {
            way.jump(to)
            show(to)
            return arrived()
        }
        screen.moveOrCrossfade { way.animate(to, stage, completion = ::arrived) { show(it) } }
    }

    private fun show(progress: Double) {
        val share = progress.toFloat().coerceIn(0f, 1f)
        bar?.fade(share)
        host.fadeBars(1 - share)
    }

    private fun arrived() {
        if (!isOpen) bar?.run {
            visibility = View.GONE
            clear()
        }
        host.arrived()
    }

    // --- The search ---

    private val seeks = Runnable { bar?.let { find?.seek(it.words) } }

    private fun found(found: Found?) { bar?.show(found) }

    override fun typed(words: String) {
        bar?.removeCallbacks(seeks)
        find?.seek(words)
    }

    override fun step(isForward: Boolean) {
        // Words of before that still wait for the keyboard.
        seeks.run()
        find?.step(isForward)
    }

    override fun closed() = close()

    // --- The keyboard ---

    fun told(keyboard: Int, hasKeyboard: Boolean) {
        if (!isOpen) return
        bar?.told(hasKeyboard)
        if (room.told(keyboard, isRising = bar?.isRiding == true)) host.layOut()
    }

    override fun rests() {
        if (!isOpen) return
        if (room.rests()) host.layOut()
        // After that layout.
        bar?.run {
            removeCallbacks(seeks)
            post(seeks)
        }
    }
}
