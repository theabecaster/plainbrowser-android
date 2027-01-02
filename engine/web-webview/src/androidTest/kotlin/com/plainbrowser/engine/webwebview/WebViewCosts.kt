package com.plainbrowser.engine.webwebview

import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PressedElement
import com.plainbrowser.core.browsercore.rewarmDelay
import com.plainbrowser.core.browsercore.SitePermission
import com.plainbrowser.engine.web.DownloadWish
import com.plainbrowser.engine.web.EnginePool
import com.plainbrowser.engine.web.EngineTab
import com.plainbrowser.engine.web.MainLater
import com.plainbrowser.engine.web.PageQuestion
import com.plainbrowser.engine.web.PageWord
import com.plainbrowser.engine.web.PhoneAccess
import com.plainbrowser.engine.web.PopupNotice
import com.plainbrowser.engine.web.SiteAnswers
import com.plainbrowser.engine.web.SiteList
import com.plainbrowser.engine.web.SiteLists
import com.plainbrowser.engine.web.SitePermissions
import com.plainbrowser.engine.web.TabShell
import com.plainbrowser.engine.web.scripts.PageScript
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.engine.webwebview.WebViewContractTests.Companion.asset
import com.plainbrowser.engine.webwebview.WebViewContractTests.Companion.scripts
import com.plainbrowser.engine.webwebview.scripts.BridgeTexts
import com.plainbrowser.platform.android.SystemFeature
import com.plainbrowser.testing.webcontract.ContractActivity
import com.plainbrowser.testing.webcontract.ContractCosts
import com.plainbrowser.testing.webcontract.ContractTab
import com.plainbrowser.testing.webcontract.CostVariant
import com.plainbrowser.testing.webcontract.FramesServer
import com.plainbrowser.testing.webcontract.Ground
import com.plainbrowser.testing.webcontract.inWindow
import com.plainbrowser.testing.webcontract.tell
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Test

/** What the page scripts cost on System WebView. No pass or fail but for a page that was not drawn: the numbers are for a decision. */
class WebViewCosts {
    private val phone get() = InstrumentationRegistry.getInstrumentation()
    private val engine = WebViewEngine(scripts, phone::tell)
    private val quiet = object : ScriptMessages {}
    private fun prepared(activity: ContractActivity) = runBlocking { withContext(Dispatchers.Main) { engine.prepare(activity) } }

    /** What the scripts add to a page, against a page without any. */
    @Test fun ofAPage() = phone.inWindow { activity ->
        prepared(activity)
        val all = scripts.of(TabScripts.REGULAR)
        fun stays(name: String, view: ScriptView, own: List<PageScript>, hasScripts: Boolean): CostVariant {
            var tab: ContractTab? = null
            return CostVariant(name, hasScripts) { tab ?: engine.Tab(activity, view, TabScripts.REGULAR, quiet, own).also { tab = it } }
        }
        val variants = listOf(
            stays("no scripts", ScriptView.PREVIEW, emptyList(), false),
            stays("no scripts, once more", ScriptView.PREVIEW, emptyList(), false),
            stays("one world of ours and no script", ScriptView.READER, emptyList(), false),
            stays("every world and no script", ScriptView.TAB, emptyList(), false),
            stays("all", ScriptView.TAB, all, true),
        )
        ContractCosts(variants, ::asset, phone::tell).use { it.run(activity) }
    }

    /** The renderer's own time for each text, by the page's clock, and the trips to the app. */
    @Test fun ofEachScript() = phone.inWindow { activity ->
        prepared(activity)
        fun timed(name: String, text: String) =
            "{ const began = performance.now();\n$text\n(globalThis.__own ??= {})['$name'] = performance.now() - began; }"
        val texts = BridgeTexts(
            timed("bridge", engine.texts.isolated.replace("port.postMessage(", "(globalThis.__trips = (globalThis.__trips || 0) + 1, port).postMessage(")),
            timed("page.js with its scripts", engine.texts.page), timed("fields", engine.texts.fields), engine.texts.kept, engine.texts.wide, engine.texts.handlers,
        )
        val all = scripts.of(TabScripts.REGULAR).map { PageScript(it.name, it.world, it.atEnd, it.mainFrameOnly, if (it.world == ScriptWorld.PAGE) it.source else timed(it.name, it.source)) }
        runBlocking {
            withContext(Dispatchers.Main) {
                withTimeout(60.seconds) {
                    FramesServer { asset("frames/$it") }.use { server ->
                        val tab = engine.Tab(activity, ScriptView.TAB, TabScripts.REGULAR, quiet, all, texts)
                        val times = LinkedHashMap<String, MutableList<Double>>()
                        val trips = LinkedHashMap<String, MutableSet<Int>>()
                        repeat(LOADS + 5) { number ->
                            val address = "${server.origin}/cost.html?2&$number"
                            tab.load(address)
                            while (!tab.title.startsWith("cost?2&$number ") || tab.scripts.documents.size != 3) delay(10.milliseconds)
                            if (number < 5) return@repeat
                            val documents = tab.scripts.documents.take(2)
                            for (document in documents) for (world in listOf(ScriptWorld.ENGINE, ScriptWorld.PAGE)) {
                                val where = if (document.isMainFrame) "page" else "frame"
                                val said = tab.scripts.evaluate(document, world, "JSON.stringify({ own: globalThis.__own ?? {}, trips: globalThis.__trips ?? 0 })", 5.seconds)
                                val read = JSONObject(JSONTokener((said as ScriptAnswer.Value).json).nextValue() as String)
                                val own = read.getJSONObject("own")
                                for (name in own.keys()) times.getOrPut("$where, $name") { mutableListOf() } += own.getDouble(name)
                                if (world == ScriptWorld.ENGINE) trips.getOrPut(where) { mutableSetOf() } += read.getInt("trips")
                            }
                        }
                        for ((name, list) in times) phone.tell("own time in a $name: %.2f ms on average of ${list.size}, at most %.1f".format(java.util.Locale.ROOT, list.average(), list.max()))
                        phone.tell("trips to the app in each: $trips")
                        tab.close()
                    }
                }
            }
        }
    }

    /** The bad case of `ground.js`: a page of 3000 elements that changes a class of its root at every frame, and every element inherits from it. */
    @Test fun ofAGroundThatChangesAtEveryFrame() = phone.inWindow { activity ->
        prepared(activity)
        val page = "<!doctype html><style>:root { --ink: #111 } .b { --ink: #333; background: #222 } i { color: var(--ink) }</style>" + "<p><i>word</i>".repeat(1500) +
            "<script>let last = performance.now(); globalThis.gaps = []; const step = (now) => { gaps.push(now - last); last = now; document.documentElement.classList.toggle('b'); requestAnimationFrame(step); };" +
            " requestAnimationFrame(step)</script>"
        fun changed(text: String, old: String, new: String) = text.also { check(old in it) { "ground.js has no $old" } }.replace(old, new)
        fun timed(name: String, act: String) = "() => { const began = performance.now(); $act; (globalThis.__$name ??= []).push(performance.now() - began); }"
        val without = scripts.of(TabScripts.REGULAR).filter { it.name != "ground" }
        val ground = scripts.of(TabScripts.REGULAR).single { it.name == "ground" }.let {
            PageScript(it.name, it.world, it.atEnd, it.mainFrameOnly, changed(changed(it.source, "requestIdleCallback(read,", "requestIdleCallback(${timed("reads", "read()")},"), "MutationObserver(() => want())", "MutationObserver(${timed("heard", "want()")})"))
        }
        runBlocking {
            withContext(Dispatchers.Main) {
                withTimeout(120.seconds) {
                    // As fast as this screen goes: the more frames, the more changes.
                    val display = activity.display
                    val fastest = display.supportedModes.filter { it.physicalWidth == display.mode.physicalWidth }.maxBy { it.refreshRate }
                    activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = fastest.modeId }
                    TestSite { page }.use { site ->
                        repeat(4) { round ->
                            for ((name, own) in listOf("without ground.js" to without, "with it" to without + ground)) {
                                val tab = engine.Tab(activity, ScriptView.TAB, TabScripts.REGULAR, quiet, own)
                                tab.load("http://localhost:${site.port}/$round")
                                delay(8.seconds)
                                val document = tab.scripts.mainFrame!!
                                suspend fun ask(world: ScriptWorld, script: String) = JSONTokener((tab.scripts.evaluate(document, world, script, 5.seconds) as ScriptAnswer.Value).json).nextValue()
                                val sum = "(list = []) => [list.length, Math.round(list.reduce((a, b) => a + b, 0) * 100) / 100, Math.max(0, ...list)].join(' / ')"
                                val frames = ask(ScriptWorld.PAGE, "(() => { const all = gaps.slice(10).sort((a, b) => a - b); return [all.length, all[all.length >> 1], all[Math.floor(all.length * 0.95)]].map((n) => Math.round(n * 10) / 10).join(' / '); })()")
                                phone.tell("$name: frames, median and 95th gap in ms: $frames; looks, ms in all, longest: ${ask(ScriptWorld.ENGINE, "($sum)(globalThis.__reads)")}; changes heard, ms in all, longest: ${ask(ScriptWorld.ENGINE, "($sum)(globalThis.__heard)")}")
                                tab.close()
                            }
                        }
                    }
                    phone.tell("the screen: ${display.refreshRate} Hz, asked for ${fastest.refreshRate}")
                }
            }
        }
    }

    /**
     * The engine's part of a new tab: from its making until its view is in the window. By turns with the view that was made ahead and with one of its own, and always after the
     * same rest: right behind another tab the processor is still fast, and the numbers say something else. For numbers that count, build the tests against the release
     * build (`-Pplain.releaseTests=true`). It is not shrunk.
     */
    @Test fun ofANewTab() = phone.inWindow { activity ->
        runBlocking {
            withContext(Dispatchers.Main) {
                withTimeout(120.seconds) {
                    val factory = WebViewFactory(activity.applicationContext, this)
                    val pool = EnginePool(factory, MainLater(), NoShell, factory.testGate())
                    suspendCancellableCoroutine { on -> pool.prepare { on.resume(Unit) } }
                    val window = pool.window(Ground(activity)).also { it.isSeen = true }
                    val times = listOf(mutableListOf<Double>(), mutableListOf())
                    repeat(40) { round ->
                        val isAhead = round % 2 == 0
                        // Without this the pool would make the next view by itself in a second.
                        pool.giveBackMemory()
                        if (isAhead) pool.warmUp()
                        // No wait for something: the tab of a person comes later than the second in which the pool makes the next view.
                        delay(FixedChoices.rewarmDelay + 200.milliseconds)
                        lateinit var tab: EngineTab
                        times[if (isAhead) 0 else 1] += measureTime {
                            tab = pool.makeTab()
                            tab.load("data:text/html,<title>Heron</title>")
                            window.show(listOf(tab))
                        }.inWholeMicroseconds / 1000.0
                        check(pool.pageCount == 1) { "${pool.pageCount} pages" }
                        window.show(emptyList())
                        pool.close(tab)
                    }
                    for ((name, list) in listOf("a view made ahead", "a view of its own") zip times) {
                        val sorted = list.sorted()
                        phone.tell("a new tab with $name, ms: median ${sorted[sorted.size / 2]}, 95th ${sorted[sorted.size * 19 / 20]}, all $list")
                    }
                }
            }
        }
    }

    private companion object {
        const val LOADS = 30
    }
}

/** No page here leads out of Plain. */
internal object NoShell : TabShell {
    override fun isInFront(tab: EngineTab) = true
    override fun privateSessionEnded() = Unit
    override fun tell(tab: EngineTab, word: PageWord) = Unit
    override fun openOutside(tab: EngineTab, address: String) = false
    override fun followOwn(tab: EngineTab, address: String) = Unit
    override fun brings(tab: EngineTab, file: DownloadWish, mayAsk: Boolean) = Unit
    override fun pressed(tab: EngineTab, element: PressedElement) = Unit
    override val searchEngine = null
    override fun openInApp(tab: EngineTab, address: String) = false
    override val permissions = SitePermissions(CoroutineScope(Dispatchers.Unconfined), object : SiteAnswers {
        override suspend fun clears() = error("no page asks here")
        override suspend fun of(site: String) = error("no page asks here")
        override suspend fun remember(isAllowed: Boolean, permissions: Collection<SitePermission>, site: String, clears: Int) = Unit
    }, object : PhoneAccess {
        override suspend fun state(tab: EngineTab, feature: SystemFeature) = error("no page asks here")
        override fun mayAsk(tab: EngineTab) = true
        override suspend fun untilItMayAsk(tab: EngineTab) = true
        override suspend fun ask(tab: EngineTab, features: List<SystemFeature>) = Unit
    }) { _, _ -> false }
    override fun <A> ask(tab: EngineTab, question: PageQuestion<A>, answer: (A) -> Unit): () -> Unit = {}.also { answer(question.unasked) }
    override fun opened(tab: EngineTab, from: EngineTab) = false
    override fun wantsToClose(tab: EngineTab) = Unit
    override val popupSites = SiteLists(object : SiteList {
        override fun contains(site: String) = false
        override fun set(site: String, isIn: Boolean) = Unit
    })
    override fun heldBack(tab: EngineTab, notice: PopupNotice) = null
}
