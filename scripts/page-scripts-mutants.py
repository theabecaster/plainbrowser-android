#!/usr/bin/env python3
"""Breaks rules of the page scripts one by one and checks that the tests of :engine:web and :engine:web-webview notice each (docs/testing.md).

    scripts/page-scripts-mutants.py [<words of a break's name> ...]    a build job
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants

BOOK, CALLS, TEXT, POPUP, SHIPPED, WORLD, WORDS, CHANNEL, ACTS, REPLY, ORIGIN = (f"scripts/{name}.kt" for name in ("FrameBook", "OpenCalls", "ScriptText", "HeldPopup", "ShippedScripts", "ScriptWorld", "BridgeWords", "WorldChannel", "WaitingActs", "OpenReplies", "EngineOrigin"))

CORE = [
    ("book: a world the view has not got", BOOK, "world !in view.worlds || token.isEmpty()", "token.isEmpty()"),
    ("book: an empty token", BOOK, "world !in view.worlds || token.isEmpty()", "world !in view.worlds"),
    ("book: any world opens a document", BOOK, "        if (world != view.anchor) return null\n", ""),
    ("book: the page joins with the token", BOOK, "if (world == ScriptWorld.PAGE) byKey[token] else byToken[token]", "byToken[token] ?: byKey[token]"),
    ("book: a key for ever", BOOK, "        if (world == ScriptWorld.PAGE) page.key?.let(byKey::remove)\n", ""),
    ("book: a page counted twice, committed first", BOOK, "        if (waitsForMain) {", "        if (false) {"),
    ("book: a new page keeps the old one's documents", BOOK, "            clear()\n            inDoubt = emptySet()\n", "            inDoubt = emptySet()\n"),
    ("book: a doubt for ever", BOOK, "            clear()\n            inDoubt = emptySet()\n", "            clear()\n"),
    ("book: a load that ended with nothing is still open", BOOK, "fun cancelled(load: Any) { open -= load }", "fun cancelled(load: Any) { }"),
    ("book: a page counted twice, spoken first", BOOK, "        if (isKnown) return old.forEach(::goodbye)\n", ""),
    ("book: a second load takes the first one's page", BOOK, "fun started(load: Any = this) { open += load }", "fun started(load: Any = this) { spokeFirst = emptySet(); open += load }"),
    ("book: a second load ends the wait for the first one's anchor", BOOK, "fun started(load: Any = this) { open += load }", "fun started(load: Any = this) { waitsForMain = false; open += load }"),
    ("book: the frames of a page that never spoke stay", BOOK, "        if (isKnown) return old.forEach(::goodbye)\n", "        if (isKnown) return\n"),
    ("book: no doubt while a load is open", BOOK, "            if (open.isEmpty()) return\n", "            return\n"),
    ("book: a doubt where no load is open", BOOK, "            if (open.isEmpty()) return\n", ""),
    ("book: an anchor of another origin brought by this load", BOOK, "mainFrame?.let { isOriginOf(address, it.origin) } != false", "true"),
    ("book: an old key stays", BOOK, "        page.key?.let(byKey::remove)\n        page.key = key", "        page.key = key"),
    ("book: a key without its document", BOOK, "        if (mainFrame === page.document) mainFrame = null\n        page.key?.let(byKey::remove)\n", "        if (mainFrame === page.document) mainFrame = null\n"),
    ("book: a page that always has our script", BOOK, "byDocument[document]?.key != null", "document in byDocument"),
    ("book: joins from another origin", BOOK, "page.document.origin != origin || page.document.isMainFrame", "page.document.isMainFrame"),
    ("book: joins from another frame", BOOK, "page.document.origin != origin || page.document.isMainFrame != isMainFrame", "page.document.origin != origin"),
    ("book: documents without a limit", BOOK, "if (byToken.size >= FixedChoices.documentsPerView) return null", ""),
    ("book: a commit keeps the old page", BOOK, "        clear()\n        number++\n        waitsForMain = true", "        number++\n        waitsForMain = true"),
    ("book: a goodbye that nobody hears", BOOK, "        ended(page.document)\n", ""),
    ("book: a document that stays after its goodbye", BOOK, "        byDocument -= page.document\n", ""),
    ("book: a message of a world that is not there", BOOK, "world in it.channels && it.document.origin", "it.document.origin"),
    ("book: a message from another origin", BOOK, "it.document.origin == origin && it.document.isMainFrame", "it.document.isMainFrame"),
    ("book: a message from another frame", BOOK, " && it.document.isMainFrame == isMainFrame }?.document", " }?.document"),
    ("book: windows without a limit", BOOK, "return ++page.popups <= FixedChoices.popupsCountedPerPage", "return true"),
    ("book: last words of a world that never joined", BOOK, "left[token]?.takeIf { world in it.worlds }", "left[token]"),
    ("book: last words without a limit", BOOK, "if (left.size > FixedChoices.documentsPerView) left", "if (false) left"),
    ("book: a document that is back and gone", BOOK, "        left -= token\n", ""),
    ("book: any load brought the page", BOOK, "val isKnown = load in spokeFirst", "val isKnown = mainFrame != null"),
    ("book: the main frame stays after its goodbye", BOOK, "        if (mainFrame === page.document) mainFrame = null\n", ""),
    ("origin: a password in the address", ORIGIN, "(?:[^/?#]*@)?", ""),
    ("origin: a port that goes without saying", ORIGIN, ".removeSuffix(if (name == \"http\") \":80\" else \":443\")", ""),
    ("origin: one port for both", ORIGIN, "if (name == \"http\") \":80\" else \":443\"", "\":80\""),
    ("origin: the page says it", ORIGIN, "return origin == known || origin == \"null\"", "return true"),
    ("origin: nothing from the engine", ORIGIN, "if (address.isNullOrEmpty()) return false", "if (address.isNullOrEmpty()) return true"),
    ("origin: an empty word from the engine", ORIGIN, "if (address.isNullOrEmpty()) return false", "if (address == null) return false"),
    ("world: what a person fills in beside the others", WORLD, "this == PAGE || this == AUTO_FILL", "this == PAGE"),
    ("world: the reader's library is ours", WORLD, "this == COOKIE_BANNERS || this == READER", "this == COOKIE_BANNERS"),
    ("world: a handler answers every world", WORLD, " && home(world) == home", ""),
    ("world: third parties apart from each other", WORLD, "        world.isThirdParty -> worlds.first { it.isThirdParty }\n", ""),
    ("world: one the view has not got", WORLD, "        world !in worlds -> null\n", ""),
    ("calls: an answer of another document", CALLS, "it.document === document && it.world == world }", "it.world == world }"),
    ("calls: an answer of another world", CALLS, "it.document === document && it.world == world }", "it.document === document }"),
    ("calls: all end with one document", CALLS, "open.values.filter { it.document === document }", "open.values.toList()"),
    ("calls: a call that stays", CALLS, "            open -= id\n", ""),
    ("calls: nobody hears that one is over", CALLS, "            over(id)\n", ""),
    ("book: last words forgotten one too early", BOOK, "if (left.size > FixedChoices", "if (left.size >= FixedChoices"),
    ("book: a closed view keeps the last", BOOK, "        left.clear()\n", ""),
    ("book: a closed view takes another", BOOK, "isClosed || world", "world"),
    ("acts: a call given up that runs", ACTS, "        here -= act\n", ""),
    ("acts: one that ends as the others run", ACTS, "        act.isOver = true\n", ""),
    ("acts: a place that went and runs all the same", ACTS, "{ acts -= place }", "{ }"),
    ("acts: twice", ACTS, "fun run(place: Place) = acts.remove(place)", "fun run(place: Place) = acts[place]"),
    ("acts: always the first", ACTS, "return here.size == 1", "return true"),
    ("replies: they outlive their document", REPLY, "jobs.remove(document)?.cancel()", "jobs.remove(document)"),
    ("replies: all end with one document", REPLY, "jobs.remove(document)?.cancel()", "jobs.values.forEach { it.cancel() }"),
    ("replies: a cancelled one says nothing", REPLY, "                done(null)\n", ""),
    ("replies: a failure says nothing", REPLY, "            } catch (_: Exception) {\n                null\n            }", "            } catch (_: Exception) {\n                return@launch\n            }"),
    ("replies: they begin when there is time", REPLY, "        scope.launch(job, CoroutineStart.UNDISPATCHED) {", "        scope.launch(job, CoroutineStart.LAZY) {"),
    ("replies: a late one waits for ever", REPLY, "        end(document)\n", ""),
    ("text: a script's end", TEXT, " || c == '<'", ""),
    ("text: an old line end", TEXT, " || c == '\\u2028' || c == '\\u2029'", ""),
    ("text: half a pair", TEXT, " || c.isSurrogate()", ""),
    ("text: a backslash", TEXT, "            c == '\\\\' -> append(\"\\\\\\\\\")\n", ""),
    ("text: a quote", TEXT, "            c == '\"' -> append(\"\\\\\\\"\")\n", ""),
    ("text: a number that is none", TEXT, "requireNotNull(value.takeIf { it.isFinite() }) { \"JSON has no $value\" }", "value"),
    ("text: any name", TEXT, "        for (name in arguments.keys) require(NAME.matches(name)) { \"no name of an argument: $name\" }\n", ""),
    ("text: a comment takes the end along", TEXT, "=> {\\n$body\\n}", "=> {\\n$body }"),
    ("popup: any length", POPUP, "            if (url.length > FixedChoices.popupMaxURLLength) return null\n", ""),
    ("popup: one sign too few", POPUP, "if (url.length > FixedChoices", "if (url.length >= FixedChoices"),
    ("popup: a script's address", POPUP, "else -> false", "else -> true"),
    ("popup: no host", POPUP, "HOST.containsMatchIn(url)", "true"),
    ("popup: long features lose their protection", POPUP, "return \"noopener,noreferrer\"", "return \"\""),
    ("popup: features one sign too short", POPUP, "if (features.length > FEATURES_READ_LIMIT)", "if (features.length >= FEATURES_READ_LIMIT)"),
    ("popup: noreferrer without noopener", POPUP, "\"noopener\".takeIf { referrer || ", "\"noopener\".takeIf { "),
    ("popup: small letters alone", POPUP, "features.contains(\"noopener\", ignoreCase = true)", "features.contains(\"noopener\")"),
    ("shipped: all at the start", SHIPPED, "runs == \"document end\"", "false"),
    ("shipped: every frame", SHIPPED, "frames == \"main\"", "false"),
    ("shipped: the called form for the document's", SHIPPED, ".filter { it[2].startsWith(\"document \") }", ""),
    ("shipped: every handler answers", SHIPPED, "(it[2] == \"replies\")", "true"),
]
WEBVIEW = [
    ("words: the page speaks for another world", WORDS, "            if (isPage && kind != 'h') return null\n", ""),
    ("words: a window's text without an end", WORDS, "            if (kind == 'p' && text.length > POPUP_LIMIT) return null\n", ""),
    ("words: the page names a key", WORDS, "takeIf { !isPage && TOKEN.matches(key) }", "takeIf { TOKEN.matches(key) }"),
    ("words: more behind a field", WORDS, "'f' -> Field(token).takeIf { isAlone }", "'f' -> Field(token)"),
    ("channel: nobody hears the result", CHANNEL, "= done(result)", "= Unit"),
    ("words: all of the first moment is one", WORDS, "if (text.startsWith('h')) text.split('\\u0000') else listOf(text)", "listOf(text)"),
    ("words: any key", WORDS, "takeIf { !isPage && TOKEN.matches(key) }", "takeIf { !isPage }"),
    ("words: any token", WORDS, "            if (!TOKEN.matches(token)) return null\n", ""),
    ("words: more behind a goodbye", WORDS, "'b' -> Goodbye(token).takeIf { isAlone }", "'b' -> Goodbye(token)"),
    ("words: three texts of a window", WORDS, "if (parts.size != 2) return null", "if (parts.size < 2) return null"),
    ("words: a refusal is a value", WORDS, "Answer(token, it, state == \"1\"", "Answer(token, it, true"),
    ("words: what the engine could not write is a value", WORDS, "    \"\" -> ScriptAnswer.Failed(ScriptAnswer.Why.THREW, \"the engine cannot write this value\")\n", ""),
]
WEBVIEW += [
    ("words: a text that is no script is waited for", WORDS, "    else -> ScriptAnswer.Failed(ScriptAnswer.Why.THREW, \"no script\")", "    else -> null"),
    ("words: a stale call is waited for", WORDS, "    \"false\" -> ScriptAnswer.Failed(ScriptAnswer.Why.GONE, \"stale\")\n", ""),
    ("words: any word may have others behind it", WORDS, "if (text.startsWith('h')) text.split('\\u0000') else listOf(text)", "text.split('\\u0000')"),
    ("words: something else behind the token", WORDS, "            if (!isAlone && text[head] != '\\n') return null\n", ""),
]
TESTS = {BOOK: ["FrameBookTests"], CALLS: ["OpenCallsTests"], TEXT: ["ScriptTextTests"], POPUP: ["HeldPopupTests"], SHIPPED: ["ShippedScriptsTests"], WORLD: ["ScriptWorldTests"], ACTS: ["WaitingActsTests"], REPLY: ["OpenRepliesTests"], ORIGIN: ["EngineOriginTests"]}

if __name__ == "__main__":
    wanted = sys.argv[1:]
    bad = 0
    for module, breaks, tests in (("engine/web", CORE, TESTS), ("engine/web-webview", WEBVIEW, {WORDS: ["BridgeWordsTests"], CHANNEL: ["WorldChannelTests"]})):
        if not wanted or any(word in name for name, *_ in breaks for word in wanted):
            bad |= mutants.main("page-scripts-mutants", breaks, tests, module, "testDebugUnitTest")
    sys.exit(bad)
