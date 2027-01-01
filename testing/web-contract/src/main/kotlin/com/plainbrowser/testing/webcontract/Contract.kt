package com.plainbrowser.testing.webcontract

import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptHost
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.web.scripts.TabScripts
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONTokener

/** The engine, as the test of its module gives it: no case names a WebView. All on the main thread. */
interface ContractEngine {
    /** Whether the engine has what Plain can do without: the cache for Back, and passkeys. */
    val hasOptional: Boolean

    suspend fun prepare(activity: ContractActivity)

    /** Whether documents that begin from now on get the two scripts of `assets/stand-ins`, one at their start and one at their end. */
    suspend fun standIns(areOn: Boolean)

    fun open(activity: ContractActivity, view: ScriptView, kind: TabScripts, messages: ScriptMessages): ContractTab
}

interface ContractTab {
    /** Not there in a bare view. */
    val scripts: ScriptHost

    /** What stands in the window. */
    val view: View
    fun load(address: String)
    fun back()
    fun forward()
    fun stop()

    fun close()

    /** What nobody may hold after [close], by its name. */
    val parts: Map<String, Any> get() = mapOf("its host" to scripts, "its view" to view)

    /** What a page must never read, as the engine module's own code has it. Empty where there is no such thing. */
    fun secretsOf(document: FrameDocument): List<String> = emptyList()

    /** The page's title as the engine tells it. */
    val title: String

    /** How many loads of the main frame ended with nothing. */
    fun loadsWithNothing(): Int

    /** What the engine told, in its order, for the word of a case that fails: addresses, places in the history, documents. */
    val trail: MutableList<String>
}

/** What the app heard from a tab's scripts. */
class Heard : ScriptMessages {
    class Said(val document: FrameDocument, val handler: String, val json: String)

    val said = mutableListOf<Said>()
    val popups = mutableListOf<Pair<FrameDocument, HeldPopup>>()
    val ended = mutableListOf<FrameDocument>()
    /** The one of its tab. */
    var trail = mutableListOf<String>()
    var answer: (String) -> String = { throw IllegalStateException("no answer") }

    override fun received(document: FrameDocument, handler: String, json: String) { said += Said(document, handler, json) }
    override suspend fun reply(document: FrameDocument, handler: String, json: String): String {
        said += Said(document, handler, json)
        return answer(json)
    }
    override fun heldBack(document: FrameDocument, popup: HeldPopup) { popups += document to popup }
    override fun began(document: FrameDocument) { trail += "began ${short(document)}" }
    override fun ended(document: FrameDocument) {
        ended += document
        trail += "ended ${short(document)}"
    }

    private fun short(document: FrameDocument) = (if (document.isMainFrame) "page" else "frame") + " of ${document.number}"
}

/** What a case works with. [facts] go into the log: numbers, and what another version of the engine may do otherwise. */
class Stage(
    private val engine: ContractEngine, private val activity: ContractActivity, val server: FramesServer,
    /** The kind of tab of every case that names none. */
    val usual: TabScripts = TabScripts.REGULAR, private val note: (String) -> Unit,
) {
    private val open = mutableListOf<ContractTab>()

    /** The tabs in whose window a frame was drawn since they came. */
    private val drawn = mutableSetOf<ContractTab>()

    /** When the last finger went up, by the clock of the events. */
    private var lastTap = 0L

    val hasOptional get() = engine.hasOptional

    suspend fun standIns(areOn: Boolean) = engine.standIns(areOn)

    /** The test app's own folder. */
    val files: File get() = activity.filesDir
    fun fact(text: String) = note(text)

    fun tab(heard: Heard = Heard(), view: ScriptView = ScriptView.TAB, kind: TabScripts = usual) = watched(engine.open(activity, view, kind, heard)).also {
        open += it
        heard.trail = it.trail
    }

    fun watched(tab: ContractTab) = tab.also { Choreographer.getInstance().postFrameCallback { _ -> drawn += tab } }

    /** Stops with a clear word when no case could work in this window. */
    suspend fun checkWindow() {
        fun state() = "finishing ${activity.isFinishing}, destroyed ${activity.isDestroyed}, in front ${activity.hasWindowFocus()}, ${numbers("ground", activity.ground)}"
        holds(!activity.isFinishing && !activity.isDestroyed) { "the window is going away before the case began: ${state()}" }
        until({ "a window with a size: ${state()}" }) { activity.ground.width > 0 && activity.ground.height > 0 }
    }

    /** What decides whether a page can have a layout. */
    fun numbers(tab: ContractTab) =
        "${numbers("view", tab.view)}, ${numbers("ground", activity.ground)}, a frame since it came ${tab in drawn}, finishing ${activity.isFinishing}, in front ${activity.hasWindowFocus()}"

    private fun numbers(name: String, view: View) = "$name ${view.width}x${view.height} laid out ${view.isLaidOut} asked for layout ${view.isLayoutRequested} " +
        "shown ${view.isShown} window ${when (view.windowVisibility) { View.VISIBLE -> "visible"; View.INVISIBLE -> "invisible"; else -> "gone" }}"

    /** As a person closes a tab. The stage forgets it too. */
    fun close(tab: ContractTab) {
        tab.close()
        open -= tab
        drawn -= tab
    }

    fun closeAll() {
        open.forEach { it.close() }
        open.clear()
    }

    /** Loads a page and waits for its document. [world] is one that the tab's view has. */
    suspend fun ContractTab.show(path: String, frames: Int = 0, world: ScriptWorld = ScriptWorld.ENGINE): FrameDocument {
        val before = scripts.mainFrame
        load(server.origin + path)
        until({ "$path with $frames frames: ${scripts.documents.size} documents, the page ${scripts.mainFrame.let { if (it == null) "is not there" else if (it === before) "is the one before" else "is there" }}, ${trail.takeLast(12).joinToString("; ")}" }) { scripts.mainFrame.let { it != null && it !== before } && scripts.documents.size > frames }
        val main = checkNotNull(scripts.mainFrame)
        until("$path is read") { scripts.evaluate(main, world, "document.readyState", LIMIT).isText("complete") }
        return main
    }

    /** For the cases that need boxes on the page. */
    suspend fun ContractTab.isLaidOut(document: FrameDocument) {
        var said = "nothing"
        until({ "the page is laid out: its width, its body's and its visibility are $said, ${numbers(this)}" }) {
            said = scripts.evaluate(document, ScriptWorld.ENGINE, "[innerWidth, document.body.getBoundingClientRect().width, document.visibilityState].join()", LIMIT).toString()
            scripts.evaluate(document, ScriptWorld.ENGINE, "innerWidth > 0 && document.body.getBoundingClientRect().width > 0", LIMIT).isTrue
        }
    }

    suspend fun until(what: String, limit: Duration = LIMIT, holds: suspend () -> Boolean) = until({ what }, limit, holds)

    suspend fun until(what: () -> String, limit: Duration = LIMIT, holds: suspend () -> Boolean) {
        val isOver = withTimeoutOrNull(limit) {
            // The interval of a bounded wait: the engine has no event for most of what is waited for.
            while (!holds()) delay(20.milliseconds)
        }
        if (isOver == null) throw AssertionError("not within $limit: ${what()}")
    }

    suspend fun ContractTab.eval(document: FrameDocument, script: String, world: ScriptWorld = ScriptWorld.PAGE): String = json(scripts.evaluate(document, world, script, LIMIT), script)

    suspend fun ContractTab.call(document: FrameDocument, body: String, arguments: Map<String, Any?> = emptyMap(), world: ScriptWorld = ScriptWorld.ENGINE): String =
        json(scripts.callAsync(document, world, body, arguments, LIMIT), body)

    private fun json(answer: ScriptAnswer, script: String) = (answer as? ScriptAnswer.Value)?.json ?: throw AssertionError("$answer for ${script.take(80)}")

    /** Until a word that this document says now has come: whatever was on its way to the app before it is there too. */
    suspend fun ContractTab.speaks(document: FrameDocument, heard: Heard) {
        val word = "after ${heard.said.size}"
        eval(document, "webkit.messageHandlers.plainPress.postMessage(${quoted(word)}); 0", ScriptWorld.ENGINE)
        until("a word of the page: $word") { heard.said.any { it.handler == "plainPress" && word in it.json } }
    }

    /** The frame that shows this address. */
    suspend fun ContractTab.frame(end: String): FrameDocument {
        lateinit var found: FrameDocument
        until("a frame at $end") {
            scripts.documents.firstOrNull { !it.isMainFrame && scripts.evaluate(it, ScriptWorld.ENGINE, "location.href.endsWith(${quoted(end)})", LIMIT).isTrue }?.also { found = it } != null
        }
        return found
    }

    /**
     * Until the page is drawn and a little older: a finger that comes sooner could have been meant for the page before. Whether WebView needs this was
     * never tried. The cases have passed with it.
     */
    private suspend fun ContractTab.takesFingers(document: FrameDocument) {
        call(document, "for (let i = 0; i < 4; i++) await new Promise((drawn) => requestAnimationFrame(drawn)); " +
            "const age = performance.now() - performance.getEntriesByType('navigation')[0].domInteractive; if (age < 150) await new Promise((old) => setTimeout(old, 150 - age))")
    }

    /** A person's finger on the element of this id. The page has to be as wide as the device. */
    suspend fun ContractTab.tap(document: FrameDocument, id: String) {
        isLaidOut(document)
        takesFingers(document)
        // Two taps near each other within this time are a double tap: WebView then leaves the caret in the first field, and keys are lost.
        val since = SystemClock.uptimeMillis() - lastTap
        val doubleTap = ViewConfiguration.getDoubleTapTimeout() + 50L
        if (since < doubleTap) delay((doubleTap - since).milliseconds)
        val at = JSONArray(eval(document, "(() => { const box = document.getElementById(${quoted(id)}).getBoundingClientRect(); return [box.x + box.width / 2, box.y + box.height / 2, innerWidth, box.width, box.height, visualViewport.scale]; })()", ScriptWorld.ENGINE))
        val scale = view.width / at.getDouble(2)
        trail += "tap on $id in the middle of ${at.getInt(3)}x${at.getInt(4)} at ${at.getInt(0)},${at.getInt(1)} of a page ${at.getInt(2)} wide, zoom ${at.getDouble(5)}, times $scale"
        val start = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            // As long as a finger rests: both at one moment are no tap for every engine.
            if (action == MotionEvent.ACTION_UP) delay(60.milliseconds)
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, (at.getDouble(0) * scale).toFloat(), (at.getDouble(1) * scale).toFloat(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        lastTap = SystemClock.uptimeMillis()
    }

    /** Keys as from a keyboard. A line break is Enter. */
    fun ContractTab.type(text: String) {
        val keys = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        for (event in checkNotNull(keys.getEvents(text.toCharArray())) { "no keys for the text" }) view.dispatchKeyEvent(event)
    }

    companion object {
        val LIMIT = 5.seconds
        fun quoted(text: String) = "'" + text.replace("'", "\\'") + "'"
        fun ScriptAnswer.isText(text: String) = this is ScriptAnswer.Value && json == "\"$text\""
    }
}

class ContractCase(val name: String, val run: suspend Stage.() -> Unit) {
    override fun toString() = name
}

fun same(expected: Any?, got: Any?, what: String) {
    if (expected != got) throw AssertionError("$what: expected $expected, got $got")
}

fun holds(isSo: Boolean, what: () -> String) {
    if (!isSo) throw AssertionError(what())
}

/** Reads JSON: a text, a number, a list, an object. */
fun read(json: String): Any = JSONTokener(json).nextValue()
