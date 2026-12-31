package com.plainbrowser.testing.webcontract

import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptAnswer.Why
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.testing.webcontract.Stage.Companion.LIMIT
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.json.JSONObject

private const val ROUNDS = 20

/** What the frame case set of docs/plan/02, 2.3, asks for beyond `frameCases`: F1 to F7 of docs/research/engine-frames-2026-12-28.md. */
val openCases = listOf(
    ContractCase("order at start: everything stands before the page's first script and its first picture") {
        withStandIns {
            for (kind in kindsWithPasskeys()) {
                val tab = if (kind == null) tab() else tab(kind = kind)
                var good = 0
                var isVoid = 0
                var least = Long.MAX_VALUE
                while (good < ROUNDS) {
                    val main = tab.show("/order.html")
                    val order = order(tab, main)
                    sees(order, isPage = true, hasNoPasskeys = kind != null && hasOptional)
                    val first = order.getLong("at")
                    // The last eight signs of a document's name are the time at which the real script of dark pages ran.
                    val dark = (read(tab.eval(main, "__plainDarkPages.doc", ScriptWorld.ENGINE)) as String).takeLast(8).toLong(36)
                    val start = mark(tab, main, "start")
                    val end = mark(tab, main, "end")
                    holds(isBefore(dark, first)) { "dark pages began ${dark - first} ms after the page's first script" }
                    holds(isBefore(start, first)) { "the stand-in began ${start - first} ms after the page's first script" }
                    holds(!isBefore(end, first)) { "the control passed: a script of the end counts as one before the page's first" }
                    until("the page has a picture") { tab.eval(main, "performance.getEntriesByType('paint').length > 0") == "true" }
                    val painted = (read(tab.eval(main, "String(Math.round(performance.timeOrigin + performance.getEntriesByType('paint')[0].startTime))")) as String).toLong()
                    tab.eval(main, "sessionStorage.clear(); 0")
                    // Without a picture before the document's end nothing is proved about pictures.
                    if (isBefore(end, painted)) {
                        holds(++isVoid <= ROUNDS / 2) { "void: $isVoid loads had no picture before their end, $good had one" }
                        continue
                    }
                    holds(isBefore(maxOf(dark, start), painted)) { "a script of the start came ${maxOf(dark, start) - painted} ms after the first picture" }
                    least = minOf(least, painted - maxOf(dark, start))
                    good++
                }
                fact("${kind ?: "the usual tab"}: $good loads, void $isVoid, the first picture at least $least ms after the scripts")
            }
        }
    },
    ContractCase("order in frames: what belongs to all frames is there first, what belongs to the page is not") {
        withStandIns {
            for (kind in kindsWithPasskeys()) {
                val tab = if (kind == null) tab() else tab(kind = kind)
                val main = tab.show("/plain.html")
                tab.eval(main, "for (const src of ['/order.html?same', '${server.otherOrigin}/order.html?other']) document.body.append(Object.assign(document.createElement('iframe'), { src })); 0")
                for (name in listOf("?same", "?other")) {
                    val frame = tab.frame("/order.html$name")
                    val order = order(tab, frame)
                    sees(order, isPage = false, hasNoPasskeys = kind != null && hasOptional, sharesStorage = name == "?same")
                    // A frame of the page's origin shares its storage.
                    if (name == "?other") same(true, order.getJSONObject("seen").isNull("storedAtStart"), "a stored value in a frame of another origin")
                    holds(isBefore(mark(tab, frame, "start"), order.getLong("at"))) { "the stand-in began after the first script of $name" }
                    holds(!isBefore(mark(tab, frame, "end"), order.getLong("at"))) { "the control passed in $name" }
                }
            }
        }
    },
    ContractCase("silent world: one that never says hello fails its calls, and the others answer") {
        // AutoFill's: it speaks only on a page with a field. The world of the consent engine speaks by itself at the start.
        val tab = tab()
        val main = tab.show("/plain.html")
        same("\"function\"", tab.eval(main, "typeof __plain.ask", ScriptWorld.ENGINE), "what asks a world to say hello")
        // The page's world is asked too, so it has said hello before.
        same("1", tab.eval(main, "1"), "the page's world")
        tab.eval(main, "globalThis.kept = __plain.ask; __plain.ask = () => {}; 0", ScriptWorld.ENGINE)
        val limit = 700.milliseconds
        val start = TimeSource.Monotonic.markNow()
        same(Why.LATE, (tab.scripts.evaluate(main, ScriptWorld.AUTO_FILL, "1", limit) as? ScriptAnswer.Failed)?.why, "evaluate in a silent world")
        same(Why.LATE, (tab.scripts.callAsync(main, ScriptWorld.AUTO_FILL, "return 1", emptyMap(), limit) as? ScriptAnswer.Failed)?.why, "a call into a silent world")
        holds(start.elapsedNow() < limit * 2 + 1.seconds) { "both took ${start.elapsedNow()}" }
        for (world in listOf(ScriptWorld.ENGINE, ScriptWorld.PAGE)) same("1", tab.eval(main, "1", world), "$world beside a silent world")
        // The control: as soon as it is asked, it answers.
        tab.eval(main, "__plain.ask = kept; delete globalThis.kept; 0", ScriptWorld.ENGINE)
        same("\"/plain.html\"", tab.eval(main, "location.pathname", ScriptWorld.AUTO_FILL), "the same world, once it was asked")
    },
    ContractCase("stale call: one for the document before does nothing in the next") {
        val tab = tab()
        val first = tab.show("/plain.html")
        val leaves = "globalThis.trace = (globalThis.trace || 0) + 1; return trace"
        same("1", tab.call(first, leaves), "the call into the document that is there")
        // WebView's calls carry the document's token: the wrong one is refused inside the page's process too.
        tab.secretsOf(first).firstOrNull()?.let { token ->
            fun run(token: String) = "__plain.run('$token', 0, () => { globalThis.byToken = '$token'.length; }, [])"
            same("false", tab.eval(first, run("0".repeat(32)), ScriptWorld.ENGINE), "a call with another document's token")
            same("\"undefined\"", tab.eval(first, "typeof globalThis.byToken", ScriptWorld.ENGINE), "what it left")
            same("true", tab.eval(first, run(token), ScriptWorld.ENGINE), "a call with the right token")
            until("the right one leaves its trace") { tab.eval(first, "globalThis.byToken", ScriptWorld.ENGINE) == "32" }
        }
        val second = tab.show("/child.html")
        same(Why.GONE, (tab.scripts.callAsync(first, ScriptWorld.ENGINE, leaves, emptyMap(), LIMIT) as? ScriptAnswer.Failed)?.why, "a call into the document before")
        same("\"undefined\"", tab.eval(second, "typeof globalThis.trace", ScriptWorld.ENGINE), "its trace in the next document")
        tab.back()
        until("the first page is back") { tab.scripts.mainFrame.let { it != null && it !== second } }
        val back = checkNotNull(tab.scripts.mainFrame)
        if (tab.eval(back, "window.wasCached === true") == "true") same("1", tab.eval(back, "globalThis.trace", ScriptWorld.ENGINE), "its trace in the document that came back")
        else fact("the first page was loaded again, so its own trace could not be looked for")
    },
    ContractCase("moves with something open: a player, a field and a held window outlive a move in the page") {
        val heard = Heard()
        val tab = tab(heard)
        tab.view.requestFocus()
        val main = moves(tab)
        tab.eval(main, "window.open('/held?1'); 0")
        until("the held window") { heard.popups.size == 1 }
        tab.tap(main, "play")
        plays(tab, main, heard)
        tab.tap(main, "name")
        fun offers() = heard.said.filter { it.handler == "plainAutoFill" }.map { JSONObject(it.json) }
        until("the field is offered") { offers().any { it.getString("t") == "focus" } }
        suspend fun allIsThere(what: String) {
            holds(tab.scripts.mainFrame === main && heard.ended.none { it === main }) { "$what: the page is another document" }
            same("true", tab.eval(main, "__plainMediaHeard()", ScriptWorld.ENGINE), "$what: the player is heard")
            val at = tab.eval(main, "sound.currentTime").toDouble()
            until("$what: the player goes on") { tab.eval(main, "sound.currentTime").toDouble() > at }
            same("focus", offers().last { it.getString("t") in listOf("focus", "blur") }.getString("t"), "$what: the last word about the field")
            // AutoFill tells of a change only in the field that it has offered.
            val edits = offers().count { it.getString("t") == "edit" }
            tab.type("a")
            until("$what: AutoFill still follows its field") { offers().count { it.getString("t") == "edit" } > edits }
            holds(heard.popups.single().first === tab.scripts.mainFrame) { "$what: the held window belongs to another document" }
            same("2", tab.call(main, "return 1 + 1"), "$what: a call")
        }
        allIsThere("before")
        for ((what, move, happened) in listOf(
            Triple("pushState", "history.pushState(1, '', '/moved')", "location.pathname === '/moved'"), Triple("a fragment", "location.hash = 'there'", "location.hash === '#there'"),
            Triple("Back", "history.back()", "location.hash === ''"), Triple("Forward", "history.forward()", "location.hash === '#there'"),
        )) {
            tab.eval(main, "$move; 0")
            until(what) { tab.eval(main, happened) == "true" }
            allIsThere(what)
        }
        // The control: a real move takes all of it away.
        val next = tab.show("/plain.html")
        holds(heard.ended.any { it === main } && heard.popups.single().first !== next) { "a real move left the page's things" }
        same("false", tab.eval(next, "__plainMediaHeard()", ScriptWorld.ENGINE), "a player in the next page")
    },
    ContractCase("frames at once: a consent check, a real player and a held window, each from its own frame") {
        val heard = Heard()
        val tab = tab(heard)
        val main = moves(tab)
        val frames = listOf("?yes", "?no").associateWith { tab.frame("/child.html$it") }
        tab.tap(main, "play")
        plays(tab, main, heard)
        // While a finger still counts, a window opens instead of being held.
        until("the finger is spent", 15.seconds) { tab.eval(main, "navigator.userActivation.isActive") == "false" }
        fun players(document: FrameDocument) = heard.said.filter { it.handler == "plainMedia" && it.document === document }.map { JSONObject(it.json) }
        for (frame in frames.values) until("both frames play") { players(frame).lastOrNull()?.getBoolean("playing") == true }
        val ids = frames.mapValues { players(it.value).last().getString("id") }
        same(2, ids.values.toSet().size, "players with names of their own")
        fun check(round: Int, answers: Map<String, String>, owners: Map<String, FrameDocument>) {
            for ((search, document) in owners) {
                same("${search == "?yes"}", answers[search], "round $round: consent of $search")
                same(document, heard.popups.single { it.second.url == "${server.origin}/from$search&$round" }.first, "round $round: the window of $search")
                same(setOf(ids[search]), players(document).map { it.getString("id") }.toSet(), "round $round: the player of $search")
            }
        }
        for (round in 1..ROUNDS) {
            val before = frames.mapValues { players(it.value).size }
            val start = TimeSource.Monotonic.markNow()
            val answers = coroutineScope {
                frames.map { (search, document) ->
                    async { search to tab.eval(document, "(() => { window.open('/from' + location.search + '&$round'); if (sound.paused) sound.play(); else sound.pause(); return !!window.consent; })()") }
                }.associate { it.await() }
            }
            until("round $round: both windows and both players") { frames.all { (search, document) -> heard.popups.any { it.second.url == "${server.origin}/from$search&$round" } && players(document).size > before.getValue(search) } }
            holds(start.elapsedNow() < 1.seconds) { "void: round $round took ${start.elapsedNow()}, so it was not all at once" }
            check(round, answers, frames)
            if (round == 1) holds(runCatching { check(round, answers, mapOf("?yes" to frames.getValue("?no"), "?no" to frames.getValue("?yes"))) }.exceptionOrNull() is AssertionError) { "the control passed: exchanged frames look right" }
        }
        fact("$ROUNDS rounds, ${heard.popups.size} windows, ${heard.said.count { it.handler == "plainMedia" }} words of players")
    },
)

private fun isBefore(one: Long, other: Long) = one <= other

/** Null is the usual tab. The other is one of a build without passkeys. */
private fun Stage.kindsWithPasskeys(): List<TabScripts?> =
    listOf(null, if (usual.isPrivate) TabScripts.PRIVATE_WITHOUT_PASSKEYS else TabScripts.REGULAR_WITHOUT_PASSKEYS)

private suspend fun Stage.withStandIns(act: suspend () -> Unit) {
    standIns(true)
    try { act() } finally { standIns(false) }
}

/** When a stand-in ran in this document. */
private suspend fun Stage.mark(tab: ContractTab, document: FrameDocument, name: String): Long {
    until("the stand-in of the $name ran") { tab.eval(document, "document.documentElement.hasAttribute('data-stand-in-$name')") == "true" }
    return (read(tab.eval(document, "document.documentElement.getAttribute('data-stand-in-$name')")) as String).toLong()
}

private suspend fun Stage.order(tab: ContractTab, document: FrameDocument): JSONObject {
    until("the page's first script") { tab.eval(document, "!!window.order") == "true" }
    return JSONObject(read(tab.eval(document, "JSON.stringify(window.order)")) as String)
}

/** What the first script of a page or a frame has to see. The stand-in of the end is the control for each way of looking. */
private fun sees(order: JSONObject, isPage: Boolean, hasNoPasskeys: Boolean, sharesStorage: Boolean = false) {
    val seen = order.getJSONObject("seen")
    same(false, seen.getBoolean("nothing"), "a sheet that nobody made")
    same(false, seen.getBoolean("end"), "the sheet of the end")
    // In a frame that shares the page's storage it is the page's own, from long before.
    if (!sharesStorage) same(true, seen.isNull("storedAtEnd"), "the stored value of the end")
    same(true, seen.getBoolean("start"), "the stand-in's sheet")
    same(true, seen.getBoolean("window"), "window.open was watched")
    same(isPage, seen.getBoolean("banner"), "the banner was hidden")
    same(if (isPage) 1.25 else 1.0, seen.getDouble("zoom"), "the zoom")
    if (isPage) same("kept", seen.optString("storedAtStart"), "the stored value")
    if (hasNoPasskeys) same(true, seen.opt("passkey"), "the passkey call was Plain's")
}

/** The page with a player, a field and two frames that have one each. */
private suspend fun Stage.moves(tab: ContractTab): FrameDocument {
    val main = tab.show("/moves.html", frames = 2)
    until("the page is loaded") { tab.eval(main, "window.isLoaded === true") == "true" }
    return main
}

private suspend fun Stage.plays(tab: ContractTab, main: FrameDocument, heard: Heard) {
    var state = "nothing"
    until({ "the player is told: $state" }) {
        state = tab.eval(main, "JSON.stringify(window.started)")
        heard.said.any { it.handler == "plainMedia" && it.document === main && JSONObject(it.json).let { said -> said.getBoolean("playing") && said.getBoolean("audible") } }
    }
}
