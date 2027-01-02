package com.plainbrowser.engine.webwebview.scripts

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.annotation.MainThread
import androidx.webkit.Navigation
import androidx.webkit.NavigationListener
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import com.plainbrowser.engine.web.PageKept
import com.plainbrowser.engine.web.scripts.FrameBook
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.HeldPopup
import com.plainbrowser.engine.web.scripts.OpenCalls
import com.plainbrowser.engine.web.scripts.OpenReplies
import com.plainbrowser.engine.web.scripts.PageScript
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptAnswer.Why
import com.plainbrowser.engine.web.scripts.ScriptHost
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ScriptText
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.web.scripts.WaitingActs
import java.security.SecureRandom
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope

/** Plain's own five texts and the handlers of each world, read once from the app's files for all web views. */
class BridgeTexts(val isolated: String, val page: String, val fields: String, val kept: String, val wide: String, val handlers: Map<ScriptWorld, Map<String, Boolean>>)

/**
 * Plain's scripts in one `WebView` (docs/plan/02, 2.3). Made before its first load: a script reaches only documents that begin later. The
 * preparation of the engine has asked for the features it needs.
 *
 * WebView makes a world in every frame of every page from the start or not at all: a listener reaches only documents that begin later. So the worlds
 * that stand apart from the anchor (`ScriptView.home`) are there and stay silent until their first word or the app's first call, and AutoFill's script
 * comes only into a document with a field. Third parties share one of them (docs/decisions.md, "Page scripts").
 */
@MainThread
@SuppressLint("RequiresFeature")
class WebViewScriptHost(
    private val webView: WebView,
    private val view: ScriptView,
    private val texts: BridgeTexts,
    scripts: List<PageScript>,
    private val messages: ScriptMessages,
    /** Of the main thread, and over when the view is. */
    scope: CoroutineScope,
) : ScriptHost {
    private val places = view.worlds.mapNotNull(::homeOf).distinct()
    private val calls = OpenCalls()
    /** What waits for a world of a document to say hello. */
    private val waiting = WaitingActs<Pair<FrameDocument, ScriptWorld>>()
    private val replies = OpenReplies(scope)

    /** The documents in which AutoFill's script runs. */
    private val filling = HashSet<FrameDocument>()
    private val book = FrameBook<WorldChannel>(view, messages::began, ended = {
        filling -= it
        calls.end(it)
        for (place in places) waiting.end(it to place)
        replies.end(it)
        messages.ended(it)
    })
    private var fillScript = ""
    private var ownNames = emptyList<String>()

    override val mainFrame get() = book.mainFrame
    override val documents get() = book.documents

    private val navigations = object : NavigationListener {
        override fun onNavigationStarted(navigation: Navigation) { if (!navigation.isSameDocument) book.started(navigation) }
        override fun onNavigationCompleted(navigation: Navigation) {
            if (navigation.isSameDocument) return
            // The same object each time (`getOrCreatePeer`).
            if (navigation.didCommit()) book.committed(navigation, navigation.url) else book.cancelled(navigation)
        }
    }

    init {
        if (view.anchor != null) install(scripts)
    }

    private fun install(scripts: List<PageScript>) {
        // New for each view: a page that learned one of them in another tab knows nothing here.
        val names = places.associateWith { randomName() }
        val asks = if (ScriptWorld.PAGE in places) randomName() else ""
        val offers = randomName()
        for ((place, name) in names) {
            WebViewCompat.addWebMessageListener(webView, name, EVERYWHERE, worldOf(place)) { _, message, origin, isMainFrame, proxy ->
                val channel = WorldChannel(proxy)
                val text = message.data.orEmpty()
                for (word in if (place == ScriptWorld.PAGE) listOf(text) else BridgeWord.split(text)) heard(place, word, origin.toString(), isMainFrame, channel)
            }
        }
        require(scripts.all { it.world in view.worlds }) { "a script of a world that a $view has not got" }
        require(scripts.none { it.world == ScriptWorld.PAGE && it.atEnd }) { "a script of the page's world runs at the start" }
        // One text for each place and moment. A script that fails takes no other along, and the page's own console hears nothing of it.
        fun texts(place: ScriptWorld, atEnd: Boolean): String {
            val (inMain, everywhere) = scripts.filter { homeOf(it.world) == place && it.atEnd == atEnd }.partition { it.mainFrameOnly }
            fun joined(scripts: List<PageScript>) = scripts.joinToString("\n") { "try {\n${it.source}\n} catch (e) { ${if (place == ScriptWorld.PAGE) "" else "console.error(e);"} }" }
            return listOfNotNull(joined(everywhere), if (inMain.isEmpty()) null else "if (window.top === window) {\n${joined(inMain)}\n}").filter { it.isNotEmpty() }.joinToString("\n")
        }
        val anchor = view.anchor!!
        fillScript = texts(ScriptWorld.AUTO_FILL, false)
        // Between Plain's own worlds: names that the page's never hears of.
        val tokenAsks = randomName()
        val tokenOffers = randomName()
        val wakes = places.filter { it != anchor && it != ScriptWorld.PAGE }.associateWith { randomName() }
        ownNames = listOf(tokenAsks, tokenOffers) + wakes.values + names.filterKeys { it != ScriptWorld.PAGE }.values
        fun bridge(place: ScriptWorld) = texts.isolated.fill(
            "object" to names[place], "asks" to asks, "offers" to offers, "token_asks" to tokenAsks, "token_offers" to tokenOffers,
            "others" to if (place == anchor) wakes.mapKeys { it.key.title } else emptyMap(), "wake" to wakes[place].orEmpty(), "handlers" to view.handlers(place, texts.handlers),
        )
        // The page's world first: the anchor's bridge asks it for its key once. One text: no global of the page ever holds what they send with.
        if (ScriptWorld.PAGE in places) run(texts.page.fill("object" to names[ScriptWorld.PAGE], "asks" to asks, "offers" to offers).replace("/*{{scripts}}*/", texts(ScriptWorld.PAGE, false)), ScriptWorld.PAGE)
        run(listOf(bridge(anchor), if (fillScript.isEmpty()) "" else texts.fields, texts(anchor, false)).joinToString("\n"), anchor)
        for (place in wakes.keys) run(bridge(place), place)
        for (place in places) if (place != ScriptWorld.PAGE) texts(place, true).let { if (it.isNotEmpty()) run(it, place, atEnd = true) }
        WebViewCompat.addNavigationListener(webView, navigations)
    }

    private fun String.fill(vararg slots: Pair<String, Any?>) = slots.fold(this) { text, (name, value) -> text.replace("{{$name}}", ScriptText.literal(value)) }

    /** Runs before the scripts of the next page of that one site, until its handler takes it away. */
    fun giveBack(kept: PageKept): ScriptHandler? {
        val origin = kept.origin ?: return null
        return WebViewCompat.addJavaScriptOnEvent(webView, texts.kept.fill("kept" to kept.script()), WebViewCompat.INJECTION_EVENT_DOCUMENT_START, setOf(origin), worldOf(view.anchor!!))
    }

    /** Runs before the scripts of each page that begins from now on, until its handler takes it away. */
    fun widen(): ScriptHandler = WebViewCompat.addJavaScriptOnEvent(webView, texts.wide, WebViewCompat.INJECTION_EVENT_DOCUMENT_START, EVERYWHERE, worldOf(view.anchor!!))

    /** Runs in the pages of these origins from their start, and in none of their frames, until its handler takes it away. */
    fun startWith(script: String, origins: Set<String>): ScriptHandler =
        WebViewCompat.addJavaScriptOnEvent(webView, "if (window.top === window) {\n$script\n}", WebViewCompat.INJECTION_EVENT_DOCUMENT_START, origins, worldOf(view.anchor!!))

    private fun run(script: String, world: ScriptWorld, atEnd: Boolean = false) {
        val event = if (atEnd) WebViewCompat.INJECTION_EVENT_DOCUMENT_END else WebViewCompat.INJECTION_EVENT_DOCUMENT_START
        WebViewCompat.addJavaScriptOnEvent(webView, script, event, EVERYWHERE, worldOf(world))
    }

    private fun homeOf(world: ScriptWorld) = view.home(world)
    private fun worldOf(world: ScriptWorld) =
        WebViewCompat.getExecutionWorld(webView, if (world == ScriptWorld.PAGE) androidx.webkit.JavaScriptExecutionWorld.PAGE_WORLD_NAME else world.title)

    private fun heard(place: ScriptWorld, text: String, origin: String, isMainFrame: Boolean, channel: WorldChannel) {
        val word = BridgeWord.read(text, isPage = place == ScriptWorld.PAGE) ?: return
        if (word is BridgeWord.Hello) {
            val document = book.hello(place, word.token, origin, isMainFrame, channel, word.key) ?: return
            waiting.run(document to place)
            return
        }
        val document = book.document(word.token, place, origin, isMainFrame)
        if (document == null) {
            // The last words of a page that went: a form that was sent.
            if (word !is BridgeWord.Message) return
            book.left(word.token, place)?.takeIf { it.origin == origin && it.isMainFrame == isMainFrame }?.let { received(it, place, word, channel) }
            return
        }
        when (word) {
            is BridgeWord.Goodbye -> if (place == view.anchor) book.drop(document)
            is BridgeWord.Field -> if (place == view.anchor && fillScript.isNotEmpty()) inWorld(document, ScriptWorld.AUTO_FILL) {}
            is BridgeWord.Message -> received(document, place, word, channel)
            is BridgeWord.Answer ->
                calls.answer(word.call, document, place, if (word.isGood) ScriptAnswer.Value(word.text) else ScriptAnswer.Failed(Why.THREW, word.text))
            is BridgeWord.Popup -> if (place == view.anchor && book.countsPopup(document)) HeldPopup.read(word.url, word.features)?.let { messages.heldBack(document, it) }
            is BridgeWord.Hello -> Unit
        }
    }

    private fun received(document: FrameDocument, place: ScriptWorld, message: BridgeWord.Message, channel: WorldChannel) {
        val answers = view.handlers(place, texts.handlers)[message.handler] ?: return
        val id = message.id
        if (answers != (id != null)) return
        if (id == null) return messages.received(document, message.handler, message.json)
        if (document !in book) return replies.begin(document) { messages.reply(document, message.handler, message.json) }
        replies.start(document, { messages.reply(document, message.handler, message.json) }) { answer ->
            // Nothing goes to a document that is gone or in the cache: a message there would throw it out.
            if (document in book) channel.post(if (answer != null) "$id\n1\n$answer" else "$id\n0\nthe app has no answer")
        }
    }

    override suspend fun evaluate(document: FrameDocument, world: ScriptWorld, script: String, within: Duration): ScriptAnswer {
        val place = placeOf(document, world) ?: return failed(document)
        // What the page's world says is the page's own word, and there it cannot be told whether it threw.
        if (place == ScriptWorld.PAGE) return calls.ask(document, place, within, waiting::over) { id -> inWorld(document, place, id) { execute(document, place, script, id, ::evaluated) } }
        return calls.ask(document, place, within, waiting::over) { id ->
            // A declaration at the end leaves the script's own value as the last one. It is not reached by a script that threw.
            inWorld(document, place, id) {
                execute(document, place, "$script\n;var __plainRan = __plain.ran($id);", id) { result ->
                    val answer = evaluated(result)
                    if (answer != ScriptAnswer.Value("null")) answer else {
                        execute(document, place, "__plain.hasRun($id)", id) { if (it == "true") answer else ScriptAnswer.Failed(Why.THREW) }
                        null
                    }
                }
            }
        }
    }

    override suspend fun callAsync(document: FrameDocument, world: ScriptWorld, body: String, arguments: Map<String, Any?>, within: Duration?): ScriptAnswer {
        require(world != ScriptWorld.PAGE) { "a call with arguments runs in a world of Plain's" }
        val place = placeOf(document, world) ?: return failed(document)
        val token = ScriptText.literal(book.token(document))
        val (function, values) = ScriptText.function(body, arguments)
        return calls.ask(document, place, within, waiting::over) { id ->
            inWorld(document, place, id) {
                execute(document, place, "globalThis.__plain.run($token,$id,$function,$values)", id) { refusedCall(it) }
            }
        }
    }

    /** At once, or as soon as that world of the document has said hello, if the [call] is still open then. AutoFill's gets its script first. */
    private fun inWorld(document: FrameDocument, place: ScriptWorld, call: Long? = null, act: () -> Unit) {
        val channel = book.channel(document, place)
        if (channel != null) {
            if (place == ScriptWorld.AUTO_FILL && filling.add(document)) channel.run(fillScript, failed = { _, _ -> }) {}
            return act()
        }
        if (waiting.add(document to place, call) { inWorld(document, place, act = act) }) book.channel(document, view.anchor!!)?.run("__plain.ask(${ScriptText.literal(place.title)})", failed = { isGone, _ -> if (isGone) book.drop(document) }) {}
    }

    /** Null when the document has not got that world, or is gone. */
    private fun placeOf(document: FrameDocument, world: ScriptWorld) = homeOf(world).takeIf { document in book && (it != ScriptWorld.PAGE || book.hasPage(document)) }
    private fun failed(document: FrameDocument) = ScriptAnswer.Failed(if (document in book) Why.NO_WORLD else Why.GONE)

    private fun execute(document: FrameDocument, place: ScriptWorld, script: String, id: Long, read: (String?) -> ScriptAnswer?) {
        val channel = book.channel(document, place) ?: return
        channel.run(script, failed = { isGone, told ->
            calls.answer(id, document, place, ScriptAnswer.Failed(if (isGone) Why.GONE else Why.THREW, told))
            if (isGone) book.drop(document)
        }) { result -> read(result)?.let { calls.answer(id, document, place, it) } }
    }

    /** What no page may ever read: the document's token, and every name that only Plain's own worlds know. For the tests that attack them. */
    internal fun secretsOf(document: FrameDocument) = listOfNotNull(book.token(document)) + ownNames

    /** The renderer is gone: every open call ends. */
    fun rendererGone() = book.gone()

    /** The view is about to go. */
    fun close() = book.close()

    private companion object {
        val EVERYWHERE = setOf("*")
        val random = SecureRandom()

        /** A name no page guesses. It begins with a letter: a listener object has to be a JavaScript name. */
        fun randomName() = "p" + ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
