#!/usr/bin/env python3
"""Breaks a rule for a typed address whose site is not found, one by one, in a copy, and checks that its tests notice each (scripts/lib/mutants.py).
Arguments keep only the breaks whose name contains one of them. A build job."""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

FIX = "AddressCorrections.kt"
LOOKUP = "HostLookup.kt"

# Name, file, the line as it is, the line broken.
RULES = [
    ("another page's error counts", FIX, ".failure?.takeIf { HostCorrection.isSame(it.address, load.address) } ?: return", ".failure ?: return"),
    ("every failure is a wrong name", FIX, "failure.reason == LoadFailure.NotFound && HostCorrection.isSame(", "HostCorrection.isSame("),
    ("a name of the home network is looked for", FIX, " && HostCorrection.isPublicName(load.address)", ""),
    ("names are asked for without internet", FIX, "                if (!isOnline()) return HostCorrection.Outcome.ShowError\n", ""),
    ("a private tab looks at the history", FIX, "if (load.isPrivate) emptySet() else known()", "known()"),
    ("the internet that went is an answer", FIX, "failure.reason == LoadFailure.Offline || failure.reason == LoadFailure.NotFound && !isOnline()", "failure.reason == LoadFailure.Offline"),
    ("no internet ends it", FIX, "failure.reason == LoadFailure.Offline || failure.reason", "failure.reason"),
    ("internet that is there counts as back", FIX, "online().dropWhile { it }.first { it }", "online().first { it }"),
    ("a tab that nobody sees has had its turn", FIX, "|| !again(load))", "|| !again(load) && false)"),
    ("the wait outlives its error", FIX, "                looks.cancel()\n", ""),
    ("a window out of sight asks", FIX, "                    seen(load.tab)\n", ""),
    ("asked for without internet", FIX, "!isOnline() || !again(load)", "!again(load)"),
    ("still looking while it waits", FIX, "            shown = null\n", ""),
    ("the offer outlives its error", FIX, "                    val _ = load.state.first { it.failure != failure || it.isLoading }\n                }", "                    val _ = load.state.first { false }\n                }"),
    ("typed for any page", FIX, "open[tab]?.load?.takeIf { HostCorrection.isSame(it.address, failure.address) }", "open[tab]?.load"),
    ("words that waited replace another page", FIX, "whileFailed(failure) { resultsOf(load.text) }?.let {", "resultsOf(load.text)?.let {"),
    ("a name is looked up behind the lock", FIX, "if (mayAsk(load)) look(it) else null", "look(it)"),
    ("what was found opens behind the lock", FIX, "if (whileFailed(failure) { mayAsk(load) } == true) goes(", "goes("),
    ("a forgotten one goes on", FIX, "open.remove(tab)?.job?.cancel()", "open.remove(tab)"),
]
NAMES = [
    ("lookup: asked for though nobody waits", LOOKUP, "if (synchronized(open) { question.waiting == 0 && open.remove(host) != null }) return@launch", ""),
    ("lookup: nobody stops waiting", LOOKUP, " finally { synchronized(open) { question.waiting-- } }", " finally { }"),
    ("lookup: each asks anew", LOOKUP, "open.getOrPut(host) { Question().also { ask(host, it) } }", "Question().also { open[host] = it; ask(host, it) }"),
    ("lookup: an answer is remembered", LOOKUP, " finally { synchronized(open) { open -= host } }", " finally { }"),
]

if __name__ == "__main__":
    words = sys.argv[1:]
    sets = [
        (RULES, {FIX: ["AddressCorrectionsTests", "TabPagesTests"]}, "app", "testDevFullDebugUnitTest", ["AddressCorrectionsTests", "TabPagesTests"]),
        (NAMES, {LOOKUP: ["HostLookupTests"]}, "engine/web", "testDebugUnitTest", ["HostLookupTests"]),
    ]
    chosen = [s for s in sets if not words or any(word in rule[0] for rule in s[0] for word in words)]
    sys.exit(max([mutants.main("address-corrections-mutants", rules, tests, module, task, only=only) for rules, tests, module, task, only in chosen], default=1))
