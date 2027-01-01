package com.plainbrowser.testing.webcontract

import android.os.Build
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.testing.webcontract.Stage.Companion.LIMIT
import com.plainbrowser.testing.webcontract.Stage.Companion.isText
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Plain's own scripts, one of each kind, the watch over windows, and what a page may try. [script] gives a shipped text by its name. */
fun scriptCases(script: (String) -> String, handlers: Map<ScriptWorld, Map<String, Boolean>>): List<ContractCase> = listOf(
    ContractCase("messages: every handler of both kinds, from its own world") {
        val heard = Heard()
        val covered = mutableSetOf<String>()
        val said = ScriptView.entries.flatMap { view -> (view.worlds - ScriptWorld.PAGE).flatMap { world -> handlers[world].orEmpty().map { Triple(view, world, it) } } }
        val tabs = said.map { it.first }.distinct().associateWith { view -> tab(heard, view).let { it to it.show("/plain.html", world = view.worlds.first()) } }
        for ((view, world, handler) in said) {
            val (name, replies) = handler
            val (tab, main) = tabs.getValue(view)
            covered += name
            heard.said.clear()
            heard.answer = { """{"heard":$it}""" }
            val answer = tab.call(main, "return await webkit.messageHandlers.$name.postMessage({ a: ['ü', 1, null], b: '\\n\\u2028' })", world = world)
            until("$name was heard") { heard.said.any { it.handler == name && "ü" in it.json } }
val expected = if (replies) """{"heard":{"a":["ü",1,null],"b":"\n\u2028"}}""" else "null"
            same(read(expected).toString(), read(answer).toString(), "the answer of $name")
            if (replies) {
                heard.answer = { throw IllegalStateException("no") }
                same("\"rejected\"", tab.call(main, "try { await webkit.messageHandlers.$name.postMessage(1); return 'answered'; } catch (e) { return 'rejected'; }", world = world), "$name without an answer")
            }
            same("true", tab.eval(main, "webkit.messageHandlers === window.webkit.messageHandlers", world), "one bridge in $world")
            if (ScriptWorld.PAGE in view.worlds) same("\"undefined\"", tab.eval(main, "typeof window.webkit"), "the bridge in the page")
        }
        // Not covered: these belong to no kind of view yet (the embed probe: step 7.20 of the plan).
        same(setOf("plainEmbedProbe"), handlers.filterKeys { it != ScriptWorld.PAGE }.values.flatMap { it.keys }.toSet() - covered, "handlers without a view")
    },
    ContractCase("post: the shipped bridge of an embed speaks from its frame's page") {
        val heard = Heard()
        val tab = tab(heard, ScriptView.POST)
        val main = tab.show("/plain.html", world = ScriptWorld.EMBED)
        val add = "const frame = document.createElement('iframe'); frame.id = 'embed'; document.body.append(frame)"
        tab.call(main, add, world = ScriptWorld.EMBED)
        tab.eval(main, script("embed-bridge-youtube") + "\n;0", ScriptWorld.EMBED)
        tab.call(main, "document.getElementById('embed').src = '/child.html'", world = ScriptWorld.EMBED)
        until("the bridge tells of the frame's load") { heard.said.any { it.handler == "plainEmbed" && it.document === main && JSONObject(it.json).getString("kind") == "frameLoad" } }
    },
    ContractCase("scripts: document start, document end, evaluate and body answer") {
        val heard = Heard()
        val tab = tab(heard)
        val main = tab.show("/article.html")
        // Document end, both kinds of handler.
        until("the language") { heard.said.any { it.handler == "plainTranslate" && it.document === main } }
        until("the reader's check") { heard.said.any { it.handler == "plainReaderAvailability" } }
        same("true", heard.said.first { it.handler == "plainReaderAvailability" }.json, "an article is readable")
        // Document start: the probe asked, and dark pages told what it is.
        until("the cookie probe") { heard.said.any { it.handler == "plainCookieBanners" } }
        until("dark pages") { heard.said.any { it.handler == "plainDarkPages" } }
        // Evaluate, then Body on what it left; the page's policy allows no eval.
        tab.eval(main, script("readability") + "\n;0", ScriptWorld.READER)
        val article = read(tab.call(main, script("reader-extract"), world = ScriptWorld.READER))
        holds(article.toString().contains("An article")) { "the reader's article is ${article.toString().take(200)}" }
        same("\"complete\"", tab.eval(main, script("ready-state"), ScriptWorld.BROWSE), "ready state")
        holds(tab.call(main, script("favicon-report")).contains("/icon.png")) { "no icon" }
        fact("the page after its load: ${tab.eval(main, "[innerWidth, innerHeight, document.visibilityState, document.querySelector('p').getClientRects().length].join()")}")
        tab.isLaidOut(main)
        val found = tab.call(main, script("find"), mapOf("query" to "sentence", "limit" to 100, "context" to 20, "chunk" to 1000))
        holds(found.contains("sentence")) { "find gave ${found.take(200)}" }
        fact("highlights: ${tab.eval(main, "globalThis.CSS && CSS.highlights ? CSS.highlights.size : -1", ScriptWorld.ENGINE)}")
        fact("mode-place: ${tab.scripts.callAsync(main, ScriptWorld.ENGINE, script("mode-place"), mapOf("topInset" to 0, "holds" to false), LIMIT).toString().take(160)}")
        fact("mode-verify: ${tab.call(main, script("mode-verify"))}")
        // The consent engine, as a global of its world.
        tab.eval(main, script("autoconsent") + "\n;0", ScriptWorld.COOKIE_BANNERS)
        same("true", tab.eval(main, "globalThis.__plainCookieBanners === true", ScriptWorld.COOKIE_BANNERS), "autoconsent in the next call")
    },
    ContractCase("private: a tab has its own form of two scripts") {
        for (isPrivate in listOf(false, true)) {
            val heard = Heard()
            val tab = tab(heard, kind = if (isPrivate) TabScripts.PRIVATE else TabScripts.REGULAR)
            tab.show("/article.html")
            until("the language") { heard.said.any { it.handler == "plainTranslate" } }
            val codes = JSONObject(heard.said.first { it.handler == "plainTranslate" }.json).getString("codes")
            same(!isPrivate, "1234 5678 9012" in codes, "a private tab ($isPrivate) tells of parcel numbers")
            // A page that says the tab is no private one, and listens for whoever asks.
            val forged = tab.show("/forged.html")
            until("the language of the next page") { heard.said.any { it.handler == "plainTranslate" && it.document === forged } }
            val told = JSONObject(heard.said.first { it.handler == "plainTranslate" && it.document === forged }.json).getString("codes")
            same(!isPrivate, "1234 5678 9012" in told, "a private tab ($isPrivate) tells of parcel numbers to a page that forges")
            // The worlds that come late too.
            for (world in listOf(ScriptWorld.AUTO_FILL, ScriptWorld.READER, ScriptWorld.COOKIE_BANNERS)) tab.eval(forged, "1", world)
            same("[]", read(tab.eval(forged, "JSON.stringify(asked)")), "what the page heard of Plain in a private tab ($isPrivate)")
        }
    },
    ContractCase("pop-ups: a window that was refused is told with its address, and the 101st is not") {
        val heard = Heard()
        val tab = tab(heard)
        val main = tab.show("/popups.html")
        same("0", tab.eval(main, "window.openMany(130)"), "windows that opened")
        until("100 windows") { heard.popups.size >= 100 }
        // A message sent after them, over the same frame, is behind them all.
        tab.call(main, "webkit.messageHandlers.plainMedia.postMessage(1)")
        until("the message behind them") { heard.said.any { it.handler == "plainMedia" } }
        same(100, heard.popups.size, "held windows")
        same((0 until 100).map { "${server.origin}/next?$it" }, heard.popups.map { it.second.url }, "their addresses")
        same("noopener", heard.popups.first().second.features, "what stays of the features")
        holds(heard.popups.all { it.first === main }) { "a window of another document" }
        val next = tab.show("/popups.html")
        tab.eval(next, "window.openMany(1)")
        until("a new document counts anew") { heard.popups.size == 101 }
    },
    ContractCase("attack: a page finds nothing, reads nothing and says nothing in Plain's name") {
        for (kind in listOf(TabScripts.REGULAR, TabScripts.PRIVATE)) {
            val heard = Heard()
            val tab = tab(heard, kind = kind)
            val main = tab.show("/attack.html", frames = 1)
            until("the page has tried everything") { tab.eval(main, "window.isDone === true") == "true" }
            tab.eval(main, "window.open('/real'); 0")
            until("the real window is told") { heard.popups.isNotEmpty() }
            // Traffic for a page that listens.
            repeat(5) { same("$it", tab.call(main, "return n", mapOf("n" to it)), "a call in a hostile page") }
            same("true", tab.eval(main, "1 < 2"), "evaluate in a hostile page")
            // The worlds that come late have to be as silent as the first.
            for (world in listOf(ScriptWorld.AUTO_FILL, ScriptWorld.READER, ScriptWorld.COOKIE_BANNERS)) tab.eval(main, "1", world)
            val taken = tab.eval(main, "taken.join('\\n')")
            holds(!Regex("[0-9a-f]{32}").containsMatchIn(taken)) { "the page read a token: ${Regex(".{0,60}[0-9a-f]{32}.{0,60}").find(taken)?.value}" }
            for (secret in tab.secretsOf(main)) holds(secret.takeLast(32) !in taken) { "the page read a name of Plain's own worlds" }
            for (word in listOf("plain-asks", "plain-regular", "plain-closes", "plain-offers")) same(1, taken.split("heard $word").size - 1, "times the page heard $word: its own, and nobody's else")
            same(listOf("${server.origin}/real"), heard.popups.map { it.second.url }, "windows that the app believes")
            same(emptyList<String>(), heard.said.filter { it.handler == "plainMedia" }.map { it.json }, "messages that the app believes")
            val seen = tab.eval(main, "JSON.stringify(window.seen.names)")
            same("[]", read(seen), "names of Plain in a hostile page")
            fact("raw objects a page found in fresh frames: ${tab.eval(main, "found.join('; ')")}")
            holds(tab.scripts.mainFrame === main) { "a false pagehide ended the document" }
        }
    },
    ContractCase("attack: a page that owned its frame's window before the frame's document came") {
        val heard = Heard()
        val tab = tab(heard)
        val main = tab.show("/spoiled.html", frames = 1)
        val frame = tab.frame("?spoiled")
        until("the page has used what it got") { tab.eval(main, "window.isDone === true") == "true" }
        // Nobody can keep a page from its own frame's window. What counts is what it can do with it.
        fact("a page that spoiled a frame first got: ${tab.eval(main, "taken.map((text) => text.replace(/[0-9a-f]{32}/g, '#')).join('; ')")}")
        same("7", tab.call(frame, "return 3 + n", mapOf("n" to 4)), "a call into the frame")
        same(emptyList<String>(), heard.said.filter { it.json.contains("forged") }.map { it.handler }, "messages in the name of Plain's own worlds")
        holds(heard.popups.all { it.first === frame }) { "a window told for another document" }
        val given = JSONArray(tab.eval(main, "given"))
        val later = JSONArray(tab.eval(main, "later"))
        val read = List(given.length()) { given.getString(it) } + List(later.length()) { later.getString(it) }
        val secrets = tab.secretsOf(frame) + tab.secretsOf(main)
        for (secret in secrets) holds(read.none { it in secret }) { "the page read what only Plain's own worlds know, number ${secrets.indexOf(secret)}" }
        // The name of the question for the key, that of its answer, and the key: each once for a document.
        holds(read.size <= 3) { "the page got ${given.length()} secrets and then ${later.length()} more" }
        fact("secrets the page got: ${given.length()}, after it had used them ${later.length()} more, none of the ${secrets.size} of Plain's own worlds")
        holds("the raw object" !in tab.eval(main, "taken.join()")) { "the page got hold of the sending object" }
        // That much is its own: it could as well have called window.open.
        holds(heard.popups.size <= 100) { "${heard.popups.size} windows" }
        fact("windows told by the page itself: ${heard.popups.size}")
        same("2", tab.eval(frame, "1 + 1"), "a script in the page's world of that frame")
        holds(tab.scripts.mainFrame === main && frame in tab.scripts.documents) { "a document was ended by the page" }
    },
    ContractCase("attack: a page that asks for a passkey where Plain has none") {
        val heard = Heard()
        val tab = tab(heard, kind = TabScripts.REGULAR_WITHOUT_PASSKEYS)
        val main = tab.show("/passkeys.html")
        same(if (hasOptional) "\"function\"" else "\"undefined\"", tab.eval(main, "typeof PublicKeyCredential"), "the page's passkeys, without which nothing is attacked here")
        fun told() = heard.said.filter { it.handler == "plainPasskey" }
        // Sent after whatever the page sent, over the same way.
        suspend fun allIsTold(mark: Int) {
            tab.call(main, "webkit.messageHandlers.plainMedia.postMessage(n)", mapOf("n" to mark))
            until("the message behind them") { heard.said.any { it.handler == "plainMedia" && it.json == "$mark" } }
        }
        allIsTold(1)
        same(0, told().size, "passkeys that the page made up")
        if (!hasOptional) return@ContractCase
        suspend fun ask(count: Int) {
            tab.eval(main, "window.asked = null; Promise.all(Array.from({ length: $count }, () => ask())).then((all) => { asked = [...new Set(all)].join(); }); 0")
            until("the page has its answer") { tab.eval(main, "window.asked") != "null" }
        }
        ask(1)
        same("\"NotAllowedError Passkeys are not available in this browser yet.\"", tab.eval(main, "asked"), "the page's answer")
        allIsTold(2)
        same(listOf(main to "1"), told().map { it.document to it.json }, "what the app hears of one request")
        val start = TimeSource.Monotonic.markNow()
        ask(200)
        allIsTold(3)
        val most = 2 + start.elapsedNow().inWholeSeconds
        holds(told().size <= most) { "${told().size} words for 200 requests, not $most" }
        val taken = tab.eval(main, "taken.join('\\n')")
        holds(!Regex("[0-9a-f]{32}").containsMatchIn(taken)) { "the page read a secret: ${Regex(".{0,60}[0-9a-f]{32}.{0,60}").find(taken)?.value}" }
        fact("what a page saw of a refused passkey: ${tab.eval(main, "[...new Set(taken.map((text) => text.slice(0, 60)))].join('; ')")}")
        same(0, heard.popups.size, "windows in a page without any")
    },
    ContractCase("worlds: what a person fills in and third parties stand apart from our scripts") {
        val tab = tab()
        val main = tab.show("/fields.html")
        val apart = listOf(ScriptWorld.ENGINE, ScriptWorld.AUTO_FILL, ScriptWorld.COOKIE_BANNERS)
        for (world in apart) tab.eval(main, "globalThis.mark = '$world'; Array.prototype.mark = '$world'; 0", world)
        for (world in apart) {
            same("\"$world $world\"", tab.eval(main, "[globalThis.mark, [].mark].join(' ')", world), "the globals of $world")
            val names = ScriptView.TAB.handlers(world, handlers).keys.sorted()
            holds(names.isNotEmpty()) { "$world has no handler" }
            same(names.joinToString(), read(tab.eval(main, "Object.keys(webkit.messageHandlers).sort().join(', ')", world)), "the handlers of $world")
            same("${world == ScriptWorld.AUTO_FILL}", tab.eval(main, "typeof globalThis.__plainAutoFill === 'object'", world), "AutoFill in $world")
        }
        // The consent engine and the reader's library share a world, because WebView makes every world in every frame.
        same("\"${ScriptWorld.COOKIE_BANNERS}\"", tab.eval(main, "globalThis.mark", ScriptWorld.READER), "the reader's world")
        same("\"undefined undefined\"", tab.eval(main, "[typeof globalThis.mark, typeof [].mark].join(' ')"), "marks in the page")
    },
    ContractCase("fields: AutoFill is there where a field is, from the first moment") {
        val heard = Heard()
        val tab = tab(heard)
        tab.view.requestFocus()
        fun focused() = heard.said.count { it.handler == "plainAutoFill" && JSONObject(it.json).optString("t") == "focus" }
        // A field that had the focus before AutoFill came.
        tab.show("/fields.html")
        until("the field that had the focus is told") { focused() > 0 }
        // One that comes late, and somebody is in it at once.
        val main = tab.show("/plain.html")
        val before = focused()
        val late = tab.eval(main, "(() => { const field = document.createElement('input'); field.autocomplete = 'email'; document.body.append(field); field.focus(); return document.activeElement === field; })()")
        same("true", late, "the late field has the focus")
        until("the late field is told") { focused() > before }
        // The app asks something of AutoFill in a page that has no field.
        same("\"object\"", tab.eval(tab.show("/plain.html"), "typeof __plainAutoFill", ScriptWorld.AUTO_FILL), "AutoFill for a call")
        same("\"object\"", tab.eval(tab.show("/frames.html", frames = 2), "typeof __plainAutoFill", ScriptWorld.AUTO_FILL), "AutoFill for a call beside frames")
    },
    ContractCase("fields: what is said of the keys comes in its order") {
        val heard = Heard()
        val tab = tab(heard)
        val main = tab.show("/signin.html")
        fun words() = heard.said.filter { it.handler == "plainPress" && it.json in listOf("\"field\"", "\"noField\"") }.map { it.json.trim('"') }
        tab.tap(main, "name")
        until("a field has the keys") { words() == listOf("field") }
        tab.tap(main, "password")
        until({ "the next field has them: ${words()}" }) { words() == listOf("field", "noField", "field") }
        tab.eval(main, "document.activeElement.blur(); 0")
        until({ "no field has them: ${words()}" }) { words() == listOf("field", "noField", "field", "noField") }
    },
    ContractCase("fields: a page without one has no AutoFill") {
        val tab = tab()
        val main = tab.show("/plain.html")
        same("\"undefined\"", tab.eval(main, "typeof globalThis.__plainAutoFill", ScriptWorld.ENGINE), "AutoFill beside the other scripts")
        // Only that word, or a call of the app into its world, brings it.
        same("\"undefined\"", tab.eval(main, "typeof __plain.hasField", ScriptWorld.ENGINE), "the word for it in a page without a field")
        same("\"boolean\"", tab.eval(tab.show("/fields.html"), "typeof __plain.hasField", ScriptWorld.ENGINE), "the word for it beside a field")
    },
    ContractCase("last words: a page that ends is heard, one that goes to sleep keeps quiet") {
        for ((what, address) in listOf("the same origin" to "/plain.html", "another origin" to server.otherOrigin + "/plain.html")) {
            val heard = Heard()
            val tab = tab(heard)
            val main = tab.show("/fields.html")
            // AutoFill's listener is an early one, media.js has a late one: it speaks after Plain's own script has said goodbye.
            for ((world, handler, isEarly) in listOf(Triple(ScriptWorld.AUTO_FILL, "plainAutoFill", true), Triple(ScriptWorld.ENGINE, "plainMedia", false))) {
                tab.eval(main, "addEventListener('pagehide', () => webkit.messageHandlers.$handler.postMessage({ last: true }), $isEarly); 0", world)
            }
            tab.load(if (address.startsWith("/")) server.origin + address else address)
            until("the next page") { tab.scripts.mainFrame.let { it != null && it !== main } }
            val next = checkNotNull(tab.scripts.mainFrame)
            until("$what is read") { tab.scripts.evaluate(next, ScriptWorld.ENGINE, "document.readyState", LIMIT).isText("complete") }
            fun last(handler: String) = heard.said.count { it.handler == handler && it.document === main && "last" in it.json }
            // With the cache a word would throw the page out of it: Chromium takes it for a page that is not at rest. And without it WebView loses the last words
            // before another origin: the page's frame no longer counts when they come. A WebView that has them fails here, to be told of.
            if (hasOptional || !address.startsWith("/")) {
                tab.speaks(next, heard)
                for (handler in listOf("plainAutoFill", "plainMedia")) same(0, last(handler), "words to $handler of a page that left for $what")
            } else for (handler in listOf("plainAutoFill", "plainMedia")) until("the last word to $handler before $what") { last(handler) == 1 }
            fact("last words before $what: AutoFill ${last("plainAutoFill")}, the others ${last("plainMedia")}")
        }
    },
    ContractCase("sent form: AutoFill hears of a sign-in that goes to another origin") {
        // In a private tab nothing of the form is told, and one way is enough to see it.
        for ((way, how, kind) in listOf(
            Triple("a tap", "submit", TabScripts.REGULAR), Triple("Enter", "submit", TabScripts.REGULAR), Triple("the page's own submit()", "hide", TabScripts.REGULAR),
            // What the page says as it loses the keys waits a moment (`bridge.js`). What its form holds must not wait with that.
            Triple("a field left and submit() in one step", "hide", TabScripts.REGULAR),
            Triple("a tap in a private tab", "submit", TabScripts.PRIVATE),
        )) {
            val heard = Heard()
            val tab = tab(heard, kind = kind)
            val main = tab.show("/signin.html")
            tab.eval(main, "document.getElementById('form').action = '${server.otherOrigin}/plain.html'; 0")
            fun told(kind: String) = heard.said.filter { it.handler == "plainAutoFill" }.map { JSONObject(it.json) }.filter { it.getString("t") == kind }
            var state = "nothing"
            tab.tap(main, "name")
            until({ "$way: the field is told: $state" }) {
                state = felt(tab, main)
                told("focus").isNotEmpty()
            }
            val focus = told("focus").last()
            // As the app does after it read the form: these fields it wants when the form is sent.
            tab.call(main, "__plainAutoFill.mark(key, [at])", mapOf("key" to focus.getString("key"), "at" to focus.getInt("focused")), ScriptWorld.AUTO_FILL)
            tab.type("zoeq")
            until({ "$way: the name is typed: $state" }) {
                state = felt(tab, main)
                tab.eval(main, "document.getElementById('name').value") == "\"zoeq\""
            }
            tab.tap(main, "password")
            until({ "$way: the password has the focus: $state" }) {
                state = felt(tab, main)
                tab.eval(main, "document.activeElement.id") == "\"password\""
            }
            tab.type("pass77word")
            until({ "$way: the password is typed: $state" }) {
                state = felt(tab, main)
                tab.eval(main, "document.getElementById('password').value") == "\"pass77word\""
            }
            when {
                way.startsWith("a tap") -> tab.tap(main, "send")
                way == "Enter" -> tab.type("\n")
                way.startsWith("a field left") -> tab.eval(main, "setTimeout(() => { document.activeElement.blur(); document.getElementById('form').submit(); }); 0")
                else -> tab.tap(main, "script")
            }
            until("$way: the next page") { tab.scripts.mainFrame.let { it != null && it !== main && it.origin == server.otherOrigin } }
            val next = checkNotNull(tab.scripts.mainFrame)
            until("$way: the next page is read") { tab.scripts.evaluate(next, ScriptWorld.ENGINE, "document.readyState", LIMIT).isText("complete") }
            if (kind.isPrivate) {
                // The next page's scripts have spoken. A word of the form's page takes no longer, and has some time more: the two may be two processes.
                until("$way: the next page speaks") { heard.said.any { it.document === next } }
                delay(500.milliseconds)
                same(emptyList<String>(), told("sent").map { it.getString("how") }, "what $way tells of the form")
                for (word in listOf("zoeq", "pass77word")) holds(heard.said.none { word in it.json }) { "a private tab told the app what was typed" }
                fact("$way to another origin: nothing told")
            } else {
                // Without a submit event it counts once the page has gone, in the cache for Back or for good.
                until("$way: AutoFill tells of it") { told("sent").isNotEmpty() && main in heard.ended }
                tab.speaks(next, heard)
                fact("$way to another origin: ${told("sent").joinToString { it.getString("how") }}")
                same(listOf(how to "zoeq"), told("sent").map { it.getString("how") to it.getJSONObject("vals").getString("${focus.getInt("focused")}") }, "what $way tells")
                holds(heard.said.none { "pass77word" in it.json }) { "a password went to the app" }
            }
        }
    },
    ContractCase("sent form: nothing is told while its page stays, nor when its tab closes") {
        for ((end, isLeft) in listOf("nothing" to false, "file" to false, "held" to true)) {
            val what = when (end) { "nothing" -> "a 204"; "file" -> "a download"; else -> "a tab that closes" }
            val heard = Heard()
            val tab = tab(heard)
            val main = tab.show("/signin.html")
            fun told(kind: String) = heard.said.filter { it.handler == "plainAutoFill" }.map { JSONObject(it.json) }.filter { it.getString("t") == kind }
            tab.tap(main, "name")
            until("$what: the field is told") { told("focus").isNotEmpty() }
            val focus = told("focus").last()
            tab.call(main, "__plainAutoFill.mark(key, [at])", mapOf("key" to focus.getString("key"), "at" to focus.getInt("focused")), ScriptWorld.AUTO_FILL)
            tab.type("zoeq")
            until("$what: the name is typed") { tab.eval(main, "document.getElementById('name').value") == "\"zoeq\"" }
            val before = tab.loadsWithNothing()
            tab.eval(main, "document.getElementById('form').action = '/$end'; setTimeout(() => document.getElementById('form').submit()); 0")
            if (!isLeft) {
                until("$what: the load ends with nothing") { tab.loadsWithNothing() > before }
                tab.speaks(main, heard)
                same(emptyList<String>(), told("sent").map { it.getString("how") }, "what is told after $what")
                // The page that stayed leaves later, by itself, and with what it holds then.
                tab.eval(main, "setTimeout(() => { location.href = '/plain.html'; }); 0")
                leftAndTold("$what: the page has left after all", { main in heard.ended }) { told("sent").isNotEmpty() }
                same(ifTold(listOf("hide")), told("sent").map { it.getString("how") }, "what is told once it has gone")
                close(tab)
            } else {
                // The server does not answer, so the form's word is there and its page too.
                tab.speaks(main, heard)
                same(emptyList<String>(), told("sent").map { it.getString("how") }, "what is told before the answer")
                close(tab)
                same(emptyList<String>(), told("sent").map { it.getString("how") }, "what is told of a closed tab")
            }
            fact("$what: right")
        }
    },
    ContractCase("sent form: a page that asks to stay is left all the same, and tells once") {
        val heard = Heard()
        val tab = tab(heard)
        val main = tab.show("/signin.html")
        fun told(kind: String) = heard.said.filter { it.handler == "plainAutoFill" }.map { JSONObject(it.json) }.filter { it.getString("t") == kind }
        // Only a page that somebody has touched may ask.
        tab.tap(main, "name")
        until("the field is told") { told("focus").isNotEmpty() }
        val focus = told("focus").last()
        tab.call(main, "__plainAutoFill.mark(key, [at])", mapOf("key" to focus.getString("key"), "at" to focus.getInt("focused")), ScriptWorld.AUTO_FILL)
        tab.type("zoeq")
        until("the name is typed") { tab.eval(main, "document.getElementById('name').value") == "\"zoeq\"" }
        tab.eval(main, "addEventListener('beforeunload', (event) => event.preventDefault()); setTimeout(() => { location.href = '/plain.html'; }); 0")
        leftAndTold("the page has left", { main in heard.ended }) { told("sent").isNotEmpty() }
        same(ifTold(listOf("zoeq")), told("sent").map { it.getJSONObject("vals").getString("${focus.getInt("focused")}") }, "what it held")
    },
    ContractCase("sent form: a frame that goes away tells what somebody typed in it") {
        // As a payment provider's frame: the iPhone takes its end for the sign that the page took the payment, wherever the page goes.
        val ways = listOf("the page takes it away", "the page's form to the same origin", "the page's form to another origin", "a load of the app to the same origin", "a load of the app to another origin")
        suspend fun told(way: String): List<Pair<String, String>> {
            val heard = Heard()
            val tab = tab(heard)
            val main = tab.show("/signin.html")
            addProvider(tab, main)
            val frame = tab.frame("?provider")
            fun words(kind: String) = heard.said.filter { it.handler == "plainAutoFill" && it.document === frame }.map { JSONObject(it.json) }.filter { it.getString("t") == kind }
            tab.tap(frame, "name")
            until("$way: the frame's field is told") { words("focus").isNotEmpty() }
            val focus = words("focus").last()
            tab.call(frame, "__plainAutoFill.mark(key, [at])", mapOf("key" to focus.getString("key"), "at" to focus.getInt("focused")), ScriptWorld.AUTO_FILL)
            tab.type("zoeq")
            until("$way: the name is typed") { tab.eval(frame, "document.getElementById('name').value") == "\"zoeq\"" }
            // A card's code: the app never marks it, and then no word has it.
            tab.eval(frame, "(() => { const code = document.createElement('input'); code.id = 'code'; code.autocomplete = 'cc-csc'; document.getElementById('form').append(code); })(); 0")
            tab.tap(frame, "code")
            until("$way: the code has the keys") { tab.eval(frame, "document.activeElement.id") == "\"code\"" }
            tab.type("739")
            until("$way: the code is typed") { tab.eval(frame, "document.getElementById('code').value") == "\"739\"" }
            tab.eval(main, "window.kept = 'kept'; 0")
            val target = (if ("another" in way) server.otherOrigin else server.origin) + "/plain.html"
            when {
                way == ways[0] -> tab.eval(main, "document.getElementById('provider').remove(); 0")
                "form" in way -> tab.eval(main, "document.getElementById('form').action = '$target'; setTimeout(() => document.getElementById('form').submit()); 0")
                else -> tab.load(target)
            }
            until("$way: the frame is gone") { frame in heard.ended }
            if (way != ways[0]) until("$way: the next page") { tab.scripts.mainFrame.let { it != null && it !== main } }
            // The frame's process may be another one, and a word from there has some time more. One that never comes must not end the case: the other ways count too.
            withTimeoutOrNull(2.seconds) { until("$way: the frame's word") { words("sent").isNotEmpty() } }
            tab.speaks(checkNotNull(tab.scripts.mainFrame), heard)
            val sent = words("sent").map { it.getString("how") to it.getJSONObject("vals").optString("${focus.getInt("focused")}") }
            // Read, not searched as text: the number of a document may have the same digits.
            val vals = heard.said.filter { it.handler == "plainAutoFill" }.mapNotNull { JSONObject(it.json).optJSONObject("vals") }
            holds(vals.none { each -> each.keys().asSequence().any { "739" in each.getString(it) } }) { "$way: a card's code went to the app" }
            same(emptySet<String>(), vals.flatMapTo(HashSet<String>()) { it.keys().asSequence().toList() } - "${focus.getInt("focused")}", "$way: fields that were told besides the marked one")
            var back = ""
            if (way != ways[0]) {
                val next = tab.scripts.mainFrame
                tab.back()
                until("$way: the page is back") { tab.scripts.mainFrame.let { it != null && it !== next } }
                back = ", back from the cache ${tab.eval(checkNotNull(tab.scripts.mainFrame), "window.kept === 'kept'")}"
            }
            fact("$way: ${sent.size} told, right ${sent == ifTold(listOf("hide" to "zoeq"))}$back")
            close(tab)
            return sent
        }
        val right = ifTold(listOf("hide" to "zoeq"))
        var repeats = 0
        val told = ways.associateWith { way ->
            var sent = told(way)
            // The next page may be there before the frame has answered, and then nothing is told (docs/decisions.md, "A frame with a form is asked"). A wrong word is never tried again.
            var tries = 1
            while (way != ways[0] && sent.isEmpty() && right.isNotEmpty() && tries < 3) {
                sent = told(way)
                tries++
            }
            fact("$way, tries: $tries")
            repeats += tries - 1
            sent
        }
        same(emptyList<String>(), told.filterValues { it != right }.keys.toList(), "the ways in which it is not as it should be")
        // An emulator shares its computer with others, and there the number is only said.
        val isPhone = Build.HARDWARE !in setOf("ranchu", "goldfish")
        fact("all ways, repeats: $repeats${if (isPhone) ", at most one on a phone" else ""}")
        holds(!isPhone || repeats <= 1) { "the frame's words were lost $repeats times" }
    },
    ContractCase("sent form: a frame whose page stayed tells what it holds in the end") {
        for (way in listOf("a 204", "a move that its page forbids", "a move that its page makes itself", "a jump of the app within the page", "a stop before the load has begun")) {
            val heard = Heard()
            val tab = tab(heard)
            val main = tab.show("/signin.html")
            addProvider(tab, main)
            val frame = tab.frame("?provider")
            fun words(kind: String) = heard.said.filter { it.handler == "plainAutoFill" && it.document === frame }.map { JSONObject(it.json) }.filter { it.getString("t") == kind }
            tab.tap(frame, "name")
            until("$way: the frame's field is told") { words("focus").isNotEmpty() }
            val focus = words("focus").last()
            tab.call(frame, "__plainAutoFill.mark(key, [at])", mapOf("key" to focus.getString("key"), "at" to focus.getInt("focused")), ScriptWorld.AUTO_FILL)
            tab.type("zoeq")
            until("$way: the name is typed") { tab.eval(frame, "document.getElementById('name').value") == "\"zoeq\"" }
            if (way == "a 204") {
                val before = tab.loadsWithNothing()
                tab.eval(main, "document.getElementById('form').action = '/nothing'; setTimeout(() => document.getElementById('form').submit()); 0")
                until("$way: the load ends with nothing") { tab.loadsWithNothing() > before }
            } else if ("the app" in way) {
                tab.load(server.origin + "/signin.html#nowhere")
                until("$way: the page is at its part") { tab.eval(main, "location.hash") == "\"#nowhere\"" }
            } else if ("a stop" in way) {
                tab.load(server.origin + "/plain.html")
                tab.stop()
                same("\"/signin.html\"", tab.eval(main, "location.pathname"), "$way: the page that is there")
            } else {
                val answer = if ("forbids" in way) "event.preventDefault()" else "event.intercept({ handler: async () => {}, focusReset: 'manual' })"
                tab.eval(frame, "navigation.addEventListener('navigate', (event) => { $answer; setTimeout(() => { window.stayed = 'stayed'; }, 100); }, { once: true }); setTimeout(() => { location.href = '/plain.html'; }); 0")
                until("$way: the frame has stayed") { tab.eval(frame, "window.stayed") == "\"stayed\"" }
            }
            tab.type("x")
            until("$way: one more letter is typed") { tab.eval(frame, "document.getElementById('name').value") == "\"zoeqx\"" }
            tab.eval(main, "document.getElementById('provider').remove(); 0")
            leftAndTold("$way: the frame has gone", { frame in heard.ended }) { words("sent").isNotEmpty() }
            tab.speaks(main, heard)
            same(ifTold(listOf("zoeqx")), words("sent").map { it.getJSONObject("vals").getString("${focus.getInt("focused")}") }, "$way: what counts is what it held in the end")
            fact("$way: right")
            close(tab)
        }
    },
    ContractCase("returned frame: it tells what is typed then") {
        // The engine does not keep every page with a frame of another origin (docs/decisions.md), and it is the kept one that matters.
        var isKept = false
        var tries = 0
        while (tries++ < 5 && !isKept) {
            val heard = Heard()
            val tab = tab(heard)
            val main = tab.show("/signin.html")
            addProvider(tab, main)
            fun words(of: FrameDocument, kind: String) = heard.said.filter { it.handler == "plainAutoFill" && it.document === of }.map { JSONObject(it.json) }.filter { it.getString("t") == kind }
            val first = tab.frame("?provider")
            tab.tap(first, "name")
            until("the frame's field is told") { words(first, "focus").isNotEmpty() }
            // Not marked, as when the app's answer takes longer than the person: the script says nothing of it as it goes, and remembers that somebody typed.
            tab.type("zoeq")
            until("the name is typed") { tab.eval(first, "document.getElementById('name').value") == "\"zoeq\"" }
            // A field that still has the keys when the page is back is not told anew.
            tab.eval(first, "document.activeElement.blur(); 0")
            tab.eval(main, "window.kept = 'kept'; 0")
            tab.load(server.origin + "/plain.html")
            until("the next page") { tab.scripts.mainFrame.let { it != null && it !== main } && first in heard.ended }
            val next = tab.scripts.mainFrame
            tab.back()
            until("the page is back") { tab.scripts.mainFrame.let { it != null && it !== next } }
            val again = checkNotNull(tab.scripts.mainFrame)
            isKept = tab.eval(again, "window.kept === 'kept'") == "true"
            if (!isKept) addProvider(tab, again)
            val frame = tab.frame("?provider")
            tab.tap(frame, "name")
            until("the field is told once more") { words(frame, "focus").isNotEmpty() }
            val focus = words(frame, "focus").last()
            tab.call(frame, "__plainAutoFill.mark(key, [at])", mapOf("key" to focus.getString("key"), "at" to focus.getInt("focused")), ScriptWorld.AUTO_FILL)
            val length = if (isKept) 5 else 1
            tab.type("x")
            until("one more letter is typed") { tab.eval(frame, "document.getElementById('name').value.length") == "$length" }
            val value = tab.eval(frame, "document.getElementById('name').value")
            tab.load(server.origin + "/plain.html?slow")
            until("the frame has gone") { frame in heard.ended }
            withTimeoutOrNull(2.seconds) { until("the frame's word") { words(frame, "sent").isNotEmpty() } }
            fact("try $tries, back from the cache: $isKept")
            same(ifTold(listOf(value)), words(frame, "sent").map { "\"" + it.getJSONObject("vals").getString("${focus.getInt("focused")}") + "\"" }, "what is told of the frame that came back")
            close(tab)
            if (!hasOptional) break
        }
        same("$hasOptional", "$isKept", "a page came back from the cache")
    },
    ContractCase("dark frames: a frame asks its page's own world") {
        val tab = tab()
        val main = tab.show("/frames.html", frames = 2)
        tab.eval(main, "globalThis.fromTop = 'top'; 0", ScriptWorld.ENGINE)
        // Row 11 needs it.
        same("\"top\"", tab.eval(tab.frame("?yes"), "String(window.top.fromTop)", ScriptWorld.ENGINE), "what a frame reads of its page's world")
    },
)

/** What is told of a form in an ordinary tab. In a private one it is nothing. */
private fun <T> Stage.ifTold(words: List<T>) = if (usual.isPrivate) emptyList() else words

/** Until the document is gone and its word is there. In a private tab none may come, and it has the time in which one would. */
private suspend fun Stage.leftAndTold(what: String, isGone: () -> Boolean, isTold: () -> Boolean) {
    until(what) { isGone() && (usual.isPrivate || isTold()) }
    // No event tells of nothing.
    if (usual.isPrivate) delay(500.milliseconds)
}

/** A frame of another origin with a form, as a payment provider's. */
private suspend fun Stage.addProvider(tab: ContractTab, main: FrameDocument) {
    // In the page's own corner and as wide as it is, so that a place in the frame is the same place in the page.
    tab.eval(main, "(() => { const frame = document.createElement('iframe'); frame.id = 'provider'; frame.src = '${server.otherOrigin}/signin.html?provider'; frame.style.cssText = 'position:fixed;left:0;top:0;width:100%;height:300px;border:0;background:white'; document.body.append(frame); })(); 0")
}

/** What a page felt of fingers and keys. Lengths and names, never what was typed. */
private suspend fun Stage.felt(tab: ContractTab, document: FrameDocument) = tab.scripts.evaluate(
    document, ScriptWorld.PAGE, "[document.getElementById('name').value.length, document.getElementById('password').value.length, document.activeElement.id, document.hasFocus(), innerWidth, felt.join('; '), feltKeys()].join()", LIMIT,
).toString() + ", ${numbers(tab)}, view focused ${tab.view.hasFocus()}, ${tab.trail.takeLast(4).joinToString("; ")}"
