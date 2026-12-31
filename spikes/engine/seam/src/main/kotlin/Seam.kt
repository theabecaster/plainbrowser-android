package com.plainbrowser.spike.engine

import android.content.Context
import android.graphics.Bitmap
import android.view.View
import java.io.InputStream

// The first, thin form of the seam of docs/plan/02, 2.14. What an engine has beyond this comes with the step that needs it:
// the script host with 7.0a, the blocker with 7.0b, bars, capture and state with the probes of 7.1.

interface EngineFactory {
    val name: String

    /** The part of the start that may run beside the first frame. Null where the engine has none. */
    val backgroundPreparation: ((Context) -> Unit)?

    /** From now on every load is asked of the gate (7.0b). After [prepare], before the first tab. */
    fun guard(gate: Gate, ready: () -> Unit)

    /** The rest of the start. On the main thread, after the first frame. [ready] is called on the main thread: a tab may be made now.
     * [note] names the engine's own steps on the way. They are no milestones: the engines answer for different work in them. */
    fun prepare(context: Context, note: (String) -> Unit, ready: (EngineFacts) -> Unit)

    /** Only after [prepare] is done. */
    fun tab(context: Context, isPrivate: Boolean, events: EngineEvents): EngineTab

    /** The regular tabs made from now on belong to the store of this profile. "": the usual one. */
    var profile: String
        get() = ""
        set(_) = Unit

    /** docs/plan/02, 2.5: every private tab is closed, and the session's data goes now. */
    fun endPrivateSession(done: (PrivateEnd) -> Unit)

    /** docs/plan/02, 2.5, "At launch": once the first page is on screen, what earlier launches left goes. */
    fun removeOldPrivateStores(done: (removed: List<String>, failed: List<String>) -> Unit)

    /** The private stores that the engine still knows by name. */
    fun privateStores(): List<String>
}

/** [how] is `done` or `failed`: the engine's word, and no proof that nothing is left. */
class PrivateEnd(val how: String, val means: String, val tries: Int)

/** Which engine this is, and whether each feature is there: the ones Plain cannot do without, and the others. */
class EngineFacts(val version: String, val floor: Map<String, Boolean>, val optional: Map<String, Boolean>)

interface EngineTab {
    val view: View
    fun load(address: String)
    fun stop()
    fun reload()
    fun goBack()
    fun goForward()
    fun close()

    /** From now on Plain's bars take up to [room] of this page's pane. The answer says for each frame where [view] goes (docs/plan/02, 2.6).
     * [growth]: for a page whose view has to change its size. */
    fun pageRoom(room: BarRoom, growth: Growth = Growth.NextRest): PageRoom

    /**
     * The finger has left, and [view] went along under it, so the engine may have lost its speed: the page goes on at [speed] pixels a second, further down
     * the page with a positive one. False from an engine that reads the finger's way itself; then nothing happened.
     */
    fun goOn(speed: Int): Boolean

    /** [then] once the page as it is now has been drawn and the next frame of the view shows it. False from an engine that has no such word. */
    fun whenDrawn(then: () -> Unit): Boolean

    /** The engine's own ways to a picture of the page as it is on the screen. Each is asked for a scale, and answers on the main thread; it may give the whole size all the same. */
    val pictures: Map<String, (Float, (Bitmap?) -> Unit) -> Unit>

    /** Whether the page is drawn into the window itself, not on a surface of its own. */
    val isInWindow: Boolean

    /** How far the main page has scrolled, in pixels of the screen, by the engine's last word. Null before the first. */
    val scrollPlace: Int?

    /** The main page goes further down by [pixels] at once, or back up with a negative number, without a motion. False from an engine that cannot. */
    fun scrollBy(pixels: Int): Boolean

    /** The main page has another scroll place. */
    var onScrolled: (() -> Unit)?

    /** The tab is off the screen, or comes back: an engine that can do less for it then does. */
    fun rest(isResting: Boolean)

    /** The page is to be drawn also while it is attached and off the screen. False from an engine without a word for that; then nothing happened. */
    fun keepDrawn(isOn: Boolean): Boolean

    /** Runs [script] in a world of Plain's own in every page that begins from now on. [heard]: its words, on the main thread.
     * Null from an engine whose host here has no such world. */
    fun inOwnWorld(script: String, heard: (String) -> Unit): OwnWorld? = null

    /** What shows where the page has drawn nothing yet. */
    fun behind(color: Int)
}

/** A script of ours in a world of its own. */
interface OwnWorld {
    /** To the page that spoke last. */
    fun say(word: String)

    /** Pages that begin from now on find [json] as `plainStart` before the script runs: what they would else ask for, and hear too late for their first picture. */
    fun startsWith(json: String)
}

/** What an engine tells. All calls come on the main thread. */
interface EngineEvents {
    fun began(address: String)
    fun committed(address: String)
    fun titled(title: String)

    /** The page on screen has something of its own to show, by the word of the engine's call [by]. The two engines' calls mean
     * different moments: they lift the ground, and are never compared. What is compared is what the eye sees on the screen. */
    fun painted(by: String)
    fun finished(isOk: Boolean)
    fun failed(address: String, reason: String)

    /** The page's process is gone. */
    fun gone(reason: String)

    /** The page shows one of its elements alone, in [view]; null when that is over. [leave] ends it from the app's side. */
    fun fullscreen(view: View?, leave: () -> Unit) = Unit
    fun download(source: DownloadSource)

    /** A value of one engine alone, for the record. Nothing is decided from it. */
    fun note(name: String, value: String)
}

/** A file that the engine gave up to the app. */
interface DownloadSource {
    val address: String
    val fileName: String

    /** True when [open] sends a request of its own. */
    val asksAgain: Boolean

    /** Off the main thread, once. */
    fun open(): SourceBody
}

/** The file, and the number that the counting server gave to the answer it comes from. */
class SourceBody(val stream: InputStream, val answer: Int?)
