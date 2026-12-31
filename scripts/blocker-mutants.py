#!/usr/bin/env python3
"""Breaks the blocker's Kotlin rules one by one, in a copy, and checks that the tests of :engine:content-blocking notice each.

scripts/blocker-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone. The library's own rules: blocker-rust-mutants.py.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

BLOCKER, FILES, KIND = "Blocker.kt", "EngineFiles.kt", "LoadKind.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("files: any sha256 will do", FILES, "?.takeIf { sha256(it) == hash }", ""),
    ("files: a mapped file of any size", FILES, "it.isDirect && it.capacity() == size", "it.isDirect"),
    ("files: mapped memory of any kind", FILES, "it.isDirect && it.capacity() == size", "it.capacity() == size"),
    ("files: a mapped file is copied all the same", FILES, "files.map(name)?.let { mapped -> return mapped.takeIf { it.isDirect && it.capacity() == size } }", ""),
    ("files: an index of any length", FILES, "if (bytes.size > MOST_INDEX) return null", ""),
    ("files: a size of nothing or less", FILES, "size !in 1..MOST_FILE", "size > MOST_FILE"),
    ("files: a size beyond all memory", FILES, "size !in 1..MOST_FILE", "size < 1"),
    ("files: a file named twice", FILES, " || lines.put(row[0], row[1] to size) != null", " || (lines.put(row[0], row[1] to size) != null && size < 1)"),
    ("files: an index without a build", FILES, 'if (first.size != 2 || first[0] != "build" || first[1].isEmpty()) return null', "if (first.size < 2) return null"),
    ("files: a longer file is cut to its size", FILES, "it.readNBytes(size + 1)", "it.readNBytes(size)"),
    ("files: a broken index ends the app", FILES, "row.getOrNull(2)?.toIntOrNull() ?: return null", "row[2].toInt()"),
    ("prepare: the raw lists never stand in", BLOCKER, "load() || !hasRules && build()", "load()"),
    ("prepare: the raw lists are always built", BLOCKER, "load() || !hasRules && build()", "load() and build()"),
    ("prepare: the raw lists take the place of rules in use", BLOCKER, "load() || !hasRules && build()", "load() || build()"),
    ("prepare: the Cookie List is an ordinary one", BLOCKER, "1 shl LISTS.indexOf(COOKIE_LIST)", "0"),
    ("prepare: a refused file counts as loaded", BLOCKER, "(look(answer) == BlockDecision.LOAD.ordinal)", "(look(answer) >= 0)"),
    ("choices: the two switches are one", BLOCKER, "(if (blocksCookieBanners) 2 else 0)", "(if (blocksCookieBanners) 1 else 0)"),
    ("choices: Open Anyway is not said", BLOCKER, " + (if (opensAnyway) 4 else 0)", ""),
    ("choices: asked with both switches off", BLOCKER, "if (choices.bits and 3 == 0) return BlockDecision.LOAD", ""),
    ("choices: Open Anyway alone asks", BLOCKER, "choices.bits and 3 == 0", "choices.bits == 0"),
    ("decide: no answer blocks", BLOCKER, "{ BlockDecision.LOAD }", "{ BlockDecision.NETWORK }"),
    ("decide: the flag spoils the answer", BLOCKER, "val low = answer and Answer.LOW", "val low = answer"),
    ("decide: a page has a source", BLOCKER, 'if (kind == LoadKind.PAGE) "" else source.address', "source.address"),
    ("decide: a long address is copied whole", BLOCKER, "minOf(address.length, from + LONGEST_ADDRESS)", "address.length"),
    ("decide: a long user hides the host", BLOCKER, "if (host > start) host else start", "start"),
    ("decide: a sign in the path is a user", BLOCKER, "address.lastIndexOf('@', end - 1)", "address.lastIndexOf('@')"),
    ("free: never", BLOCKER, "if (answer and Answer.OLD_WAITS != 0) tending.ask()", ""),
    ("lanes: new rules have one", BLOCKER, "        // Not before the answer: the first page waits for that.\n        tending.ask()\n", ""),
    ("lanes: the worker makes none", BLOCKER, "calls.freeOld(); look(calls.widen())", "calls.freeOld()"),
    ("lanes: a set that got old meanwhile stays", BLOCKER, "look(calls.widen())", "calls.widen()"),
    ("free: an answer of bytes does not say it", BLOCKER, "(if (first and Answer.OLD_IN_BYTES != 0) Answer.OLD_WAITS else 0)", "0"),
    ("free: by the one who asked", BLOCKER, "worker.execute(::run)", "run()"),
    ("free: once and never again", BLOCKER, "while (!state.compareAndSet(ASKED, IDLE))", "while (false)"),
    ("free: again and again", BLOCKER, "if (state.getAndUpdate { if (it == IDLE) ASKED else AGAIN } != IDLE) return", ""),
    ("free: what is asked for meanwhile is forgotten", BLOCKER, "if (it == IDLE) ASKED else AGAIN", "ASKED"),
    ("free: a worker that is closed ends the app", BLOCKER, "catch (_: RejectedExecutionException) { state.set(IDLE) }", "catch (e: RejectedExecutionException) { throw AssertionError(e) }"),
    ("mend: the rules are not read again", BLOCKER, "if (low == Answer.BROKEN) mending.ask()", ""),
    ("mend: the raw lists do not stand in", BLOCKER, "{ load() || build() } }", "{ load() } }"),
    ("hide: an off switch gives empty rules", BLOCKER, ".takeIf { state != 0 }", ""),
    ("hide: names are always asked", BLOCKER, "if (!rules.asksForNames) return emptyList()", ""),
    ("hide: both kinds are one", BLOCKER, "calls.hideByName(rules.isCookieBanners,", "calls.hideByName(false,"),
    ("hide: a name with a line end", BLOCKER, " || name.any { it == '\\n' || it == '\\r' || it == '\\u0000' }", ""),
    ("hide: a name of any length", BLOCKER, " || name.length > LONGEST_NAME", ""),
    ("hide: all names at once", BLOCKER, "if (part.sumOf { it.length } + name.length >= MOST_NAMES) ask()", ""),
    ("hide: the last names are forgotten", BLOCKER, "        ask()\n        return found", "        return found"),
    ("hide: names come twice", BLOCKER, "part.forEach { it.clear() }", "part[0].clear()"),
    ("hide: a fault is read as rules", BLOCKER, "if (look(answer) == 0) Lines(bytes) else null", "Lines(bytes)"),
    ("kind: the headers speak for the page", KIND, "if (isForMainFrame) return PAGE", ""),
    ("kind: a ping is a fetch", KIND, 'if (headers.named("Ping-To") != null) return PING', ""),
    ("kind: an unknown destination is unknown", KIND, "destinations[it.lowercase()] ?: OTHER", "destinations[it.lowercase()] ?: UNKNOWN"),
    ("kind: a destination in capitals", KIND, "destinations[it.lowercase()]", "destinations[it]"),
    ("kind: a header by its exact name", KIND, "this[name] ?: entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value", "this[name]"),
    ("kind: Accept is not asked", KIND, 'accept.startsWith("text/html") -> FRAME', 'accept == "x" -> FRAME'),
    ("kind: the query names the ending", KIND, ".substringBefore('?')", ""),
    ("kind: the host names the ending", KIND, ".substringAfter('/', \"\")", ""),
    ("kind: a socket is something else", KIND, '"websocket" to WEB_SOCKET', '"websocket" to OTHER'),
    ("worker: null is an origin", KIND, 'it.startsWith("https://", true) || it.startsWith("http://", true)', "true"),
    ("worker: the referrer first", KIND, 'listOfNotNull(headers.named("Origin"), headers.named("Referer"))', 'listOfNotNull(headers.named("Referer"), headers.named("Origin"))'),
]

TESTS = {BLOCKER: ["BlockerTests"], FILES: ["BlockerTests"], KIND: ["LoadKindTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("blocker-mutants", BREAKS, TESTS, module="engine/content-blocking", task="testDebugUnitTest"))
