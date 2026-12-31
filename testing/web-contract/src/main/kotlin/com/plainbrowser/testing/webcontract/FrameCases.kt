package com.plainbrowser.testing.webcontract

import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptAnswer.Why
import com.plainbrowser.engine.web.scripts.ScriptView
import com.plainbrowser.engine.web.scripts.ScriptWorld
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.testing.webcontract.Stage.Companion.LIMIT
import com.plainbrowser.testing.webcontract.Stage.Companion.isText
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

private val everyWorld = ScriptView.TAB.worlds

/** The frame case set of docs/plan/02, 2.3. */
val frameCases = listOf(
    ContractCase("order: Plain is there before the page's first script, and leaves no name") {
        val tab = tab()
        val main = tab.show("/frames.html", frames = 2)
        for (document in listOf(main, tab.frame("?yes"))) {
            val seen = JSONObject(read(tab.eval(document, "JSON.stringify(window.seen)")) as String)
            same("[]", seen["names"].toString(), "names of Plain in the page")
            same(false, seen["webkit"], "window.webkit")
            same(true, seen["wrapped"], "window.open was already watched")
            fact("sheets before the first script, main ${document.isMainFrame}: ${seen["sheets"]}")
            // A script for the main frame alone is nowhere else.
            for (name in listOf("__plainDarkPages", "__plainHidden")) same("${document.isMainFrame}", tab.eval(document, "typeof globalThis.$name === 'object'", ScriptWorld.ENGINE), "$name in the main frame ${document.isMainFrame}")
        }
    },
    ContractCase("frames: every world of every frame joins, and a call reaches its own frame") {
        val tab = tab()
        val main = tab.show("/frames.html", frames = 2)
        val yes = tab.frame("?yes")
        val no = tab.frame("?no")
        same(server.origin, yes.origin, "origin of a frame")
        for (world in everyWorld) for ((document, search) in listOf(main to "", yes to "?yes", no to "?no")) same("\"$search\"", tab.eval(document, "location.search", world), "$world")
    },
    ContractCase("frames: another origin, sandboxed, srcdoc and about:blank") {
        val tab = tab()
        val main = tab.show("/frames.html", frames = 2)
        for ((id, about) in listOf("other" to "{ src: '${server.otherOrigin}/child.html?other' }", "boxed" to "{ sandbox: 'allow-scripts', src: '/child.html?boxed' }", "doc" to "{ srcdoc: '<p>x' }", "blank" to "{ src: 'about:blank' }")) {
            val before = tab.scripts.documents.toSet()
            tab.eval(main, "window.add('$id', $about); 0")
            // No script reaches the empty document that a frame without an address keeps. A WebView that closes this gap fails here, to be told of.
            if (id == "blank") {
                until("the frame blank") { tab.eval(main, "!!document.getElementById('blank')?.contentDocument?.body") == "true" }
                // Its own functions tell whether a script ran, and not only whether its hello came.
                same("true", tab.eval(main, "/\\[native code\\]/.test(document.getElementById('blank').contentWindow.open.toString())"), "window.open of an empty frame is untouched")
                same(before, tab.scripts.documents.toSet(), "documents with an empty frame")
                continue
            }
            until("a document of $id") { tab.scripts.documents.any { it !in before } }
            val frame = tab.scripts.documents.first { it !in before }
            same(false, frame.isMainFrame, "$id is a frame")
            same(when (id) { "other" -> server.otherOrigin; "boxed" -> "null"; else -> server.origin }, frame.origin, "origin of $id")
            fact("$id: origin ${frame.origin.substringBeforeLast(':')}")
            same("2", tab.call(frame, "return 1 + n", mapOf("n" to 1)), "a call into $id")
            until("the page's world of $id") { tab.scripts.evaluate(frame, ScriptWorld.PAGE, "1 < 2", LIMIT).isTrue }
        }
    },
    ContractCase("frames: an empty one that the page writes itself") {
        val tab = tab()
        val main = tab.show("/plain.html")
        // At once, in one step of the page: the document has the page's address before any script of ours can run in it.
        tab.eval(main, """(() => {
            const frame = document.body.appendChild(document.createElement('iframe')), inside = frame.contentDocument;
            inside.open(); inside.write('<title>Written</title><input>'); inside.close();
        })(); 0""")
        same("\"Written\"", tab.eval(main, "document.querySelector('iframe').contentDocument.title"), "what the page wrote")
        fun frames() = tab.scripts.documents.filter { !it.isMainFrame }
        // Nothing says that no document comes.
        tab.call(main, "await new Promise((done) => setTimeout(done, 500))")
        fact("a frame that the page writes itself: ${frames().size} documents, at ${tab.eval(main, "document.querySelector('iframe').contentDocument.URL === document.URL")} the page's own address")
        // Whoever is told of a document can speak with it, and its scripts are there.
        for (frame in frames()) {
            same("\"object\"", tab.eval(frame, "typeof webkit.messageHandlers.plainMedia", ScriptWorld.ENGINE), "our scripts in a frame that the page wrote")
            same("1", tab.call(frame, "return document.querySelectorAll('input').length"), "a call into it")
        }
    },
    ContractCase("frames: one is replaced and one removed while a call is open") {
        val heard = Heard()
        val tab = tab(heard)
        val main = tab.show("/frames.html", frames = 2)
        coroutineScope {
            for ((end, act) in listOf("?yes" to "document.getElementById('yes').src = '/child.html?new'; 0", "?no" to "document.getElementById('no').remove(); 0")) {
                val frame = tab.frame(end)
                val open = async(start = CoroutineStart.UNDISPATCHED) { tab.scripts.callAsync(frame, ScriptWorld.ENGINE, "await new Promise(() => {})", emptyMap(), LIMIT) }
                tab.eval(main, act)
                same(Why.GONE, (open.await() as? ScriptAnswer.Failed)?.why, "the open call into $end")
                same(Why.GONE, (tab.scripts.evaluate(frame, ScriptWorld.PAGE, "1", LIMIT) as? ScriptAnswer.Failed)?.why, "a later call into $end")
                holds(frame in heard.ended) { "the app did not hear that $end ended" }
            }
        }
        same("\"?new\"", tab.eval(tab.frame("?new"), "location.search"), "the frame that came")
    },
    ContractCase("hosts: each kind of view has its own anchor") {
        for ((view, world) in listOf(ScriptView.READER to ScriptWorld.TRANSLATE, ScriptView.POST to ScriptWorld.EMBED, ScriptView.HIDDEN to ScriptWorld.BROWSE)) {
            val tab = tab(view = view)
            tab.load(server.origin + "/plain.html")
            until("$view") { tab.scripts.mainFrame != null }
            val main = tab.scripts.mainFrame!!
            until("$view has its page") { tab.scripts.callAsync(main, world, "return document.title", emptyMap(), LIMIT) == ScriptAnswer.Value("\"Plain page\"") }
            same(Why.NO_WORLD, (tab.scripts.evaluate(main, ScriptWorld.AUTO_FILL, "1", LIMIT) as? ScriptAnswer.Failed)?.why, "a world that $view has not got")
        }
        same("\"complete\"", tab(view = ScriptView.HIDDEN).run {
            load(server.origin + "/plain.html")
            until("the second world of a hidden view") { scripts.mainFrame?.let { scripts.evaluate(it, ScriptWorld.READER, "document.readyState", LIMIT) } == ScriptAnswer.Value("\"complete\"") }
            eval(scripts.mainFrame!!, "document.readyState", ScriptWorld.BROWSE)
        }, "ready state")
    },
    ContractCase("evaluate: two frames of one origin at the same moment") {
        val tab = tab()
        tab.show("/frames.html", frames = 2)
        val yes = tab.frame("?yes")
        val no = tab.frame("?no")
        val script = "(() => { try { return !!(window.consent); } catch (e) { return false; } })()"
        coroutineScope {
            val answers = (1..20).flatMap { listOf(async { true to tab.eval(yes, script) }, async { false to tab.eval(no, script) }) }.map { it.await() }
            for ((expected, got) in answers) same("$expected", got, "consent")
        }
    },
    ContractCase("evaluate: what a script may end with") {
        val tab = tab()
        val main = tab.show("/article.html")
        // How the engine writes each, for whoever reads it (docs/decisions.md).
        for ((script, json) in listOf("1 < 2" to "true", "'text'" to "\"text\"", "'a \"quote\" and\\nmore \\u2028'" to "\"a \\\"quote\\\" and\\nmore \\u2028\"", "['a', 'b']" to "[\"a\",\"b\"]", "[]" to "[]", "null" to "null", "undefined" to "null", "globalThis.__plainExport" to "null", "42" to "42")) {
            for (world in listOf(ScriptWorld.ENGINE, ScriptWorld.PAGE)) same(read(json).toString(), read(tab.eval(main, script, world)).toString(), "$script in $world")
        }
        same(Why.THREW, (tab.scripts.evaluate(main, ScriptWorld.ENGINE, "throw new Error('no')", LIMIT) as? ScriptAnswer.Failed)?.why, "a script that throws")
        same(Why.THREW, (tab.scripts.evaluate(main, ScriptWorld.ENGINE, "this is no script", LIMIT) as? ScriptAnswer.Failed)?.why, "a text that is no script")
        // The page forbids eval, and Plain's scripts do not ask it.
        same("true", tab.eval(main, "(() => { try { return !!(document.querySelector('article')); } catch (e) { return false; } })()"), "in a page with a policy")
    },
    ContractCase("body: values, arguments, a throw, no answer") {
        val tab = tab()
        val main = tab.show("/article.html")
        same("null", tab.call(main, "// nothing"), "no return")
        same("3", tab.call(main, "const a = await Promise.resolve(1); return a + 2"), "await")
        val text = "\"quotes\" ' ` \${1} </script><!-- \u2028 \u2029 \\ \n ü 👍"
        same(text, read(tab.call(main, "return value", mapOf("value" to text))), "a text")
        same("""{"a":[1,2.5,null,true],"b":{}}""", tab.call(main, "return value", mapOf("value" to mapOf("a" to listOf(1, 2.5, null, true), "b" to emptyMap<String, Any>()))), "a list and a map")
        same(Why.THREW, (tab.scripts.callAsync(main, ScriptWorld.ENGINE, "throw new Error('no')", emptyMap(), LIMIT) as? ScriptAnswer.Failed)?.why, "a throw")
        same(Why.THREW, (tab.scripts.callAsync(main, ScriptWorld.ENGINE, "return missing.name", emptyMap(), LIMIT) as? ScriptAnswer.Failed)?.why, "a missing name")
        same(ScriptAnswer.Failed(Why.LATE), tab.scripts.callAsync(main, ScriptWorld.ENGINE, "await new Promise(() => {})", emptyMap(), 200.milliseconds), "no answer")
        same("1", tab.call(main, "return 1"), "the call after it")
        // Without a limit of its own: a text that is no script must not be waited for.
        val broken = withTimeoutOrNull(LIMIT) { tab.scripts.callAsync(main, ScriptWorld.ENGINE, "this is no script", emptyMap(), null) }
        same(Why.THREW, (broken as? ScriptAnswer.Failed)?.why, "a body that is no script")
        same("no", (tab.scripts.callAsync(main, ScriptWorld.ENGINE, "throw new Error('no')", emptyMap(), LIMIT) as? ScriptAnswer.Failed)?.told, "what a throw says")
        // What no message can carry. The document is there, whatever comes.
        for ((what, script) in listOf("a function" to "(() => () => 1)()", "a value 300 deep" to "(() => { let a = 1; for (let i = 0; i < 300; i++) a = [a]; return a; })()")) {
            val got = tab.scripts.evaluate(main, ScriptWorld.ENGINE, script, LIMIT)
            holds((got as? ScriptAnswer.Failed)?.why.let { it == null || it == Why.THREW }) { "$what: $got" }
            fact("evaluate of $what: ${got.toString().take(80)}")
        }
        same("1", tab.call(main, "return 1"), "the call after those")
    },
    ContractCase("body: a call that was given up leaves its world as it was") {
        val tab = tab()
        val main = tab.show("/plain.html")
        for (world in listOf(ScriptWorld.AUTO_FILL, ScriptWorld.READER)) coroutineScope {
            val given = async(start = CoroutineStart.UNDISPATCHED) { tab.scripts.callAsync(main, world, "globalThis.late = true; return 1", emptyMap(), null) }
            given.cancel()
            same("2", tab.call(main, "return 1 + 1", world = world), "the next call into $world")
            // Whether it ran is no promise (`ScriptHost.callAsync`): the engine may have had it already. It is here to be seen.
            fact("a call that was given up right after it was made ran in $world: ${tab.eval(main, "globalThis.late === true", world)}")
        }
    },
    ContractCase("body: a document that was left") {
        val tab = tab()
        val first = tab.show("/article.html")
        coroutineScope {
            val open = async(start = CoroutineStart.UNDISPATCHED) { tab.scripts.callAsync(first, ScriptWorld.ENGINE, "await new Promise(() => {})", emptyMap(), null) }
            val second = tab.show("/plain.html")
            same(Why.GONE, (open.await() as? ScriptAnswer.Failed)?.why, "a call without a limit ends with its document")
            same(Why.GONE, (tab.scripts.callAsync(first, ScriptWorld.ENGINE, "return 1", emptyMap(), LIMIT) as? ScriptAnswer.Failed)?.why, "a call into the old one")
            holds(second.number > first.number) { "the document number went from ${first.number} to ${second.number}" }
        }
    },
    ContractCase("cache: a page that comes back is whole again") {
        val tab = tab()
        val first = tab.show("/frames.html", frames = 2)
        val marked = listOf(ScriptWorld.PAGE, ScriptWorld.ENGINE)
        for ((name, document) in listOf("page" to first, "?yes" to tab.frame("?yes"), "?no" to tab.frame("?no"))) for (world in marked) tab.eval(document, "globalThis.mark = 'kept $name'; 0", world)
        val second = tab.show("/plain.html")
        same(Why.GONE, (tab.scripts.evaluate(first, ScriptWorld.PAGE, "1", LIMIT) as? ScriptAnswer.Failed)?.why, "a call while the page is away")
        tab.trail += "goBack"
        tab.back()
        until({ "the page is back: ${tab.scripts.documents.size} documents, ${tab.trail.takeLast(30).joinToString("; ")}" }) { tab.scripts.mainFrame.let { it != null && it !== second } && tab.scripts.documents.size == 3 }
        val back = tab.scripts.mainFrame!!
        holds(back !== first) { "a page that comes back is another document for the app" }
        fact("Back: ${tab.trail.dropWhile { it != "goBack" }.joinToString("; ")}")
        // A page that was only loaded again proves nothing here. If an engine stops keeping this one, the case has to say so.
        for ((name, document) in listOf("page" to back, "?yes" to tab.frame("?yes"), "?no" to tab.frame("?no"))) {
            same("$hasOptional", tab.eval(document, "window.wasCached === true"), "$name came back from the cache")
            if (hasOptional) for (world in marked) same("\"kept $name\"", tab.eval(document, "globalThis.mark", world), "the state of $world in $name")
        }
        for (world in everyWorld) for (search in listOf("?yes", "?no")) same("\"$search\"", tab.eval(tab.frame(search), "location.search", world), "$world of $search")
    },
    ContractCase("cache: a page with a field in use comes back, wherever it was left for") {
        for ((where, origin) in listOf("the same site" to server.origin, "another site" to server.otherOrigin)) for (isOwn in listOf(false, true)) {
            val what = "left for $where by ${if (isOwn) "the page" else "the app"}"
            val heard = Heard()
            val tab = tab(heard)
            val first = tab.show("/signin.html")
            tab.tap(first, "name")
            until("$what: the field has the keys") { tab.eval(first, "document.hasFocus() && document.activeElement.id") == "\"name\"" }
            tab.type("zoeq")
            until("$what: the name is typed") { tab.eval(first, "document.getElementById('name').value") == "\"zoeq\"" }
            // The world of AutoFill is there, as in every page with a field.
            same("true", tab.eval(first, "typeof __plainAutoFill === 'object'", ScriptWorld.AUTO_FILL), "$what: AutoFill's script")
            tab.eval(first, "globalThis.mark = 'kept'; 0")
            tab.trail += "leaves"
            val before = heard.said.size
            if (isOwn) tab.eval(first, "setTimeout(() => { location.href = '$origin/plain.html'; }); 0") else tab.load("$origin/plain.html")
            until("$what: the next page") { tab.scripts.mainFrame.let { it != null && it !== first } && tab.title == "Plain page" }
            val second = tab.scripts.mainFrame
            until("$what: it is read") { tab.scripts.evaluate(checkNotNull(tab.scripts.mainFrame), ScriptWorld.ENGINE, "document.readyState", LIMIT).isText("complete") }
            tab.back()
            until({ "$what: the page is back: ${tab.trail.takeLast(20).joinToString("; ")}" }) { tab.scripts.mainFrame.let { it != null && it !== second } }
            val back = checkNotNull(tab.scripts.mainFrame)
            until("$what: it is shown") { tab.eval(back, "window.shown > 0") == "true" }
            fact("$what: from the cache ${tab.eval(back, "window.wasCached === true")}, the name ${tab.eval(back, "document.getElementById('name').value.length")} letters long, not kept because of ${whyNotKept(tab, back)}")
            // A phone that was quick enough to hear such a word keeps the page. A slower one loses both, so on every phone there may be none.
            if (hasOptional) same(emptyList<String>(), heard.said.drop(before).filter { it.document === first && it.handler == "plainPress" }.map { it.json }, "$what: what the page says of its field as it goes")
            same("$hasOptional", tab.eval(back, "window.wasCached === true"), "$what: it came back from the cache")
            if (hasOptional) {
                same("\"kept\"", tab.eval(back, "globalThis.mark"), "$what: its state")
                same("\"zoeq\"", tab.eval(back, "document.getElementById('name').value"), "$what: what was typed")
                same("true", tab.eval(back, "typeof __plainAutoFill === 'object'", ScriptWorld.AUTO_FILL), "$what: AutoFill's world after the return")
            }
            close(tab)
        }
    },
    ContractCase("history: a page that sets out again at once and stays") {
        val heard = Heard()
        val tab = tab(heard)
        val main = tab.show("/stays.html")
        until("the server gave nothing") { server.nothings > 0 }
        until("the engine tells of a load that ended with nothing") { tab.loadsWithNothing() != 0 }
        // One more question of this page to the same server and back, after the answer that was nothing.
        tab.eval(main, "fetch('/child.html').then((answer) => { window.answered = answer.status; }); 0")
        until("the page's own question is answered") { tab.eval(main, "window.answered === 200") == "true" }
        fun state() = "${tab.scripts.documents.size} documents, ${tab.trail.takeLast(20).joinToString("; ")}"
        holds(tab.scripts.mainFrame === main) { "the page is another document: ${state()}" }
        same(emptyList<FrameDocument>(), heard.ended.filter { it.origin == server.origin }, "what ended of the page: ${state()}")
        // An engine may stop the page's own frame when the page sets out: then it never was a document.
        val own = tab.scripts.documents.filter { !it.isMainFrame }
        fact("a page that set out again: frames of its own that were loaded: ${own.size}")
        for (frame in own) same("1", tab.call(frame, "return 1"), "a call into its frame")
        tab.eval(main, "document.body.append(Object.assign(document.createElement('iframe'), { src: '/child.html?later' })); 0")
        same("1", tab.call(tab.frame("?later"), "return 1"), "a call into a frame that came later")
        holds(tab.scripts.mainFrame === main) { "the page is another document after its new frame: ${state()}" }
    },
    // It types nothing. What an engine keeps of a tab whose field had the keyboard is a record, not a case (`WebViewClosedTabs`).
    ContractCase("closed, nothing typed: nothing holds what a tab had, and the other tab goes on") {
        val other = tab()
        val stays = other.show("/plain.html")
        // Of a function that has returned: no frame of this case holds the tab any more.
        for ((at, kind) in listOf(TabScripts.REGULAR, TabScripts.PRIVATE).withIndex()) {
            val closed = openedAndClosed(kind, at + 1)
            val late = closed.waitFor(10.seconds)
            if (late.isNotEmpty()) throw AssertionError("held in a $kind tab after ${closed.age}: $late. ${closed.dump(files)}")
            fact("a closed $kind tab: all was gone after ${closed.age.inWholeMilliseconds} ms")
        }
        same("2", other.call(stays, "return 1 + 1"), "a call into the other tab")
        same("\"/child.html\"", other.eval(other.show("/child.html"), "location.pathname"), "the other tab's next page")
    },
    ContractCase("address: a name and a password in it") {
        val tab = tab()
        tab.load(server.origin.replace("://", "://somebody:secret@") + "/plain.html")
        until("its document") { tab.scripts.mainFrame != null }
        val main = checkNotNull(tab.scripts.mainFrame)
        same(server.origin, main.origin, "its origin")
        same("2", tab.call(main, "return 1 + 1"), "a call")
    },
    ContractCase("same document: pushState, a fragment, Back and Forward drop nothing") {
        val heard = Heard()
        val tab = tab(heard)
        tab.show("/plain.html")
        val main = tab.show("/frames.html", frames = 2)
        val frame = tab.frame("?yes")
        coroutineScope {
            suspend fun during(what: String, act: suspend () -> Unit, happened: String) {
                val open = listOf(main, frame).map { document ->
                    document to async(start = CoroutineStart.UNDISPATCHED) { tab.call(document, "await new Promise((done) => { globalThis.go = done; }); return 'done'") }
                }
                for (document in listOf(main, frame)) until("the call is open") { tab.eval(document, "typeof globalThis.go", ScriptWorld.ENGINE) == "\"function\"" }
                act()
                until(what) { tab.eval(main, happened) == "true" }
                for ((document, answer) in open) {
                    tab.eval(document, "globalThis.go(); delete globalThis.go; 0", ScriptWorld.ENGINE)
                    same("\"done\"", answer.await(), "$what: the open call")
                    same("1", tab.call(document, "return 1"), "$what: the next call")
                }
                holds(tab.scripts.mainFrame === main) { "$what made another document" }
            }
            during("pushState", { tab.eval(main, "history.pushState(1, '', '/moved'); 0") }, "location.pathname === '/moved'")
            during("a fragment", { tab.eval(main, "location.hash = 'there'; 0") }, "location.hash === '#there'")
            // The page's own moves: Back in the app passes over entries that a page made without a touch (the case below).
            during("Back", { tab.eval(main, "history.back(); 0") }, "location.hash === ''")
            during("Forward", { tab.eval(main, "history.forward(); 0") }, "location.hash === '#there'")
        }
        same(emptyList<Any>(), heard.ended.filter { it === main || it === frame }, "ended documents")
    },
    ContractCase("history: where Back leads after moves that nobody touched") {
        val tab = tab()
        tab.show("/plain.html")
        val main = tab.show("/frames.html", frames = 2)
        tab.eval(main, "history.pushState(1, '', '/moved'); location.hash = 'there'; 0")
        until("the page moved") { tab.eval(main, "location.hash") == "\"#there\"" }
        tab.trail += "goBack"
        tab.back()
        // The document may be gone while it is asked.
        until({ "Back did something: ${tab.trail.takeLast(30).joinToString("; ")}" }) {
            tab.scripts.mainFrame.let { it != null && it !== main } || tab.scripts.evaluate(main, ScriptWorld.PAGE, "location.hash", LIMIT) == ScriptAnswer.Value("\"\"")
        }
        until("the page is read") { tab.scripts.mainFrame?.let { tab.scripts.evaluate(it, ScriptWorld.ENGINE, "document.readyState", LIMIT) } == ScriptAnswer.Value("\"complete\"") }
        fact("Back after two moves without a touch: ${tab.eval(tab.scripts.mainFrame!!, "location.pathname + location.hash")}, the same document ${tab.scripts.mainFrame === main}. ${tab.trail.dropWhile { it != "goBack" }.joinToString("; ")}")
    },
    ContractCase("all at once: a consent check, a message and a held window of two frames") {
        val heard = Heard()
        val tab = tab(heard)
        tab.show("/frames.html", frames = 2)
        val frames = listOf("?yes", "?no").associateWith { tab.frame(it) }
        coroutineScope {
            frames.map { (search, document) ->
                async {
                    same("${search == "?yes"}", tab.eval(document, "!!window.consent"), "consent of $search")
                    tab.eval(document, "window.openOne(); 0")
                    tab.call(document, "webkit.messageHandlers.plainMedia.postMessage({ id: location.search, playing: true })")
                }
            }.forEach { it.await() }
        }
        until("both windows and both messages") { heard.popups.size == 2 && heard.said.count { it.handler == "plainMedia" } == 2 }
        for ((search, document) in frames) {
            same("${server.origin}/from$search", heard.popups.single { it.first === document }.second.url, "the window of $search")
            same("""{"id":"$search","playing":true}""", heard.said.single { it.handler == "plainMedia" && it.document === document }.json, "the message of $search")
        }
    },
)

/** A tab with frames that is closed while calls into it are open, with and without a limit. Its address and title have the marks that `scripts/held-by.py` looks for. */
private suspend fun Stage.openedAndClosed(kind: TabScripts, number: Int): Closed = coroutineScope {
    val heard = Heard()
    val tab = tab(heard, kind = kind)
    val main = tab.show("/frames.html?addressofpage$number", frames = 2)
    tab.eval(main, "document.title = 'titleofpage$number'")
    until("the engine tells the title") { tab.title == "titleofpage$number" }
    val calls = listOf(null, LIMIT).map { limit ->
        async(start = CoroutineStart.UNDISPATCHED) { tab.scripts.callAsync(main, ScriptWorld.ENGINE, "await new Promise(() => {})", emptyMap(), limit) }
    }
    val closed = Closed("$kind (page $number)", tab.parts)
    close(tab)
    for (call in calls) same(Why.GONE, (call.await() as? ScriptAnswer.Failed)?.why, "a call into a tab that was closed")
    holds(heard.ended.size >= 3) { "the app heard the end of ${heard.ended.size} documents of 3" }
    closed
}
