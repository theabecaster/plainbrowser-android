package com.plainbrowser.testing.webcontract

import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptWorld
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.DurationUnit
import kotlin.time.TimeSource
import org.json.JSONObject

private const val ROUNDS = 12

/**
 * How often a frame's words come in time. Plain asks a frame once the next load has begun, and the old page answers only until the next one commits. So the next
 * page comes from the browser's own cache, which is the fastest there is, and the phone or the frame has other work meanwhile. Numbers for a decision, no pass or fail.
 */
internal val raceCases = listOf("idle", "cores busy", "frame busy", "untouched").flatMap { work ->
    listOf("a load of the app", "the page's own form").map { way ->
        ContractCase("race $work: $way") {
            val heard = Heard()
            val tab = tab(heard)
            val target = "${server.otherOrigin}/plain.html?kept"
            tab.load(target)
            until("the next page is known") { tab.scripts.mainFrame != null }
            val times = mutableListOf<Double>()
            var inTime = 0
            var kept = 0
            val reasons = mutableListOf<String>()
            repeat(ROUNDS) {
                val main = tab.show("/signin.html")
                tab.eval(main, "(() => { const frame = document.createElement('iframe'); frame.src = '${server.otherOrigin}/signin.html?provider'; frame.style.cssText = 'position:fixed;left:0;top:0;width:100%;height:300px;border:0;background:white'; document.body.append(frame); })(); 0")
                val frame = tab.frame("?provider")
                fun words(kind: String) = heard.said.filter { it.handler == "plainAutoFill" && it.document === frame }.map { JSONObject(it.json) }.filter { it.getString("t") == kind }
                tab.tap(frame, "name")
                until("the frame's field is told") { words("focus").isNotEmpty() }
                val focus = words("focus").last()
                tab.call(frame, "__plainAutoFill.mark(key, [at])", mapOf("key" to focus.getString("key"), "at" to focus.getInt("focused")), ScriptWorld.AUTO_FILL)
                // Without a word typed Plain asks nothing: what is lost then has another reason.
                if (work != "untouched") {
                    tab.type("zoeq")
                    until("the name is typed") { tab.eval(frame, "document.getElementById('name').value") == "\"zoeq\"" }
                }
                // Nine tenths of its time, in pieces of 45 ms.
                if (work == "frame busy") tab.eval(frame, "setInterval(() => { const since = performance.now(); while (performance.now() - since < 45); }, 50); 0")
                tab.eval(main, "window.kept = 'kept'; 0")
                val isOver = AtomicBoolean()
                if (work == "cores busy") repeat(Runtime.getRuntime().availableProcessors()) { Thread { while (!isOver.get()) Unit }.apply { isDaemon = true }.start() }
                try {
                    if (way == "a load of the app") tab.load(target) else tab.eval(main, "document.getElementById('form').action = '$target'; setTimeout(() => document.getElementById('form').submit()); 0")
                    val since = TimeSource.Monotonic.markNow()
                    until("the frame is gone") { frame in heard.ended }
                    times += since.elapsedNow().toDouble(DurationUnit.MILLISECONDS)
                    until("the next page") { tab.scripts.mainFrame.let { it != null && it !== main } }
                    tab.speaks(checkNotNull(tab.scripts.mainFrame), heard)
                } finally { isOver.set(true) }
                val sent = words("sent").map { it.getString("how") to it.getJSONObject("vals").optString("${focus.getInt("focused")}") }
                if (sent == listOf("hide" to "zoeq")) inTime++
                // A question that comes too late could cost the page its place in the cache.
                val next = tab.scripts.mainFrame
                tab.back()
                until("the page is back") { tab.scripts.mainFrame.let { it != null && it !== next } }
                val back = checkNotNull(tab.scripts.mainFrame)
                if (tab.eval(back, "window.kept === 'kept'") == "true") kept++ else reasons += whyNotKept(tab, back)
            }
            fact("$way, $work: told $inTime of $ROUNDS, back from the cache $kept $reasons; ms until the frame was gone (looked at every 20): ${times.sorted().map { it.toInt() }}")
        }
    }
}

/** Why the engine loaded a page anew at Back, in its own words. Null for one that it had kept. */
internal suspend fun Stage.whyNotKept(tab: ContractTab, page: FrameDocument) =
    tab.eval(page, "JSON.stringify(performance.getEntriesByType('navigation')[0].notRestoredReasons)").replace("\\\"", "")
