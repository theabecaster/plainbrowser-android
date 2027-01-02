#!/usr/bin/env python3
"""Breaks the rules of nativeTrafficCheck one by one, in a copy, and checks that its tests notice each.

scripts/traffic-mutants.py map [part of a name ...]         the static map (build-logic), with Gradle
scripts/traffic-mutants.py session [part of a name ...]     the session's judge and servers, in Python; under a minute

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402
from papers import WITHOUT_PAPERS, papers_of  # noqa: E402

MAP = "NativeTraffic.kt"
MAP_BREAKS = [
    ("a caller without a row", "            if (lines.isEmpty()) {", "            if (false) {"),
    ("a row of another build", "lines.none { line -> line.builds.any(words::contains) && rows[line.part].declared(words) }", "false"),
    ("a line's builds do not count", "line.builds.any(words::contains) && rows[line.part].declared(words)", "rows[line.part].declared(words)"),
    ("a line without its call", "faults += listed.filter { it.module in modules && ", "faults += listed.filter { false && "),
    ("a line of a module that is not there", "it.module in modules && it.builds", "it.builds"),
    ("another module's line", "it.module == call.module && it.caller == call.caller && it.call == call.call", "it.caller == call.caller && it.call == call.call"),
    ("any server", "if (it.owner == SERVER && it.text != host)", "if (false)"),
    ("a list of any parts", "client != part.client ->", "false ->"),
    ("a list of any rows", "line.row != part.row ->", "false ->"),
    ("a list of any builds", "\"all\" !in part.builds && !part.builds.containsAll(line.builds) ->", "false ->"),
    ("a part that waits", "filter { !it.on && it.declared(words) }", "filter { false }"),
    ("a part that is on waits", "filter { !it.on && it.declared(words) }", "filter { it.declared(words) }"),
    ("a caller that R8 took out", "val held = calls.filter { fate(it.caller) != Fate.REMOVED }", "val held = calls"),
    ("a caller that no list names is gone", "val held = calls.filter { fate(it.caller) != Fate.REMOVED }", "val held = calls.filter { fate(it.caller) == Fate.HELD }"),
    ("a caller whose code lives on is gone", "if (name.substringBefore('$') in held) Fate.HELD else ", ""),
    ("a class inside does not hold its caller", "}.map { it.substringBefore('$') }.toSet()", "}.toSet()"),
    ("code in another class counts for nobody", "        else line.substringBefore(\" -> \")", "        else if (true) null else line.substringBefore(\" -> \")"),
    ("R8 is told nothing", "rows[it.part]?.on == false } }", "false } }"),
    ("R8 is told of every caller", "rows[it.part]?.on == false } }", "true } }"),
    ("the first of a name speaks for all", "val calls = found.filter { it.owner != SERVER }.map", "val calls = found.filter { it.owner != SERVER }.distinctBy { listOf(it.module, it.caller, it.call) }.map"),
    ("a client whose caller nobody sees", "client !in seen && classes.any { fate(it) != Fate.REMOVED }", "false"),
    ("numbers are names", " || it.descriptor.startsWith(\"(Ljava/lang/String;\")", " || true"),
    ("a lookup of Plain's own HTTP module", "        if (owner in LOOKUPS", "        if (it.module != HTTP_MODULE && owner in LOOKUPS"),
    ("the HTTP module may not", "        if (it.module == HTTP_MODULE) return free\n", ""),
    ("anybody advertises", "            if (it.module != module) return never(\"that belongs to $module alone\")\n", ""),
    ("anybody takes the Wi-Fi's sockets", "it.module != NEARBY -> never(\"sockets belong to $NEARBY alone\")", "false -> free"),
    ("a socket of its own for People Nearby", "owner == \"java.net.Socket\" && it.name != \"<init>\"", "owner == \"java.net.Socket\""),
    ("a listener without a line", "return if (it.name == \"<init>\") needs(\"nearby\") else free", "return free"),
    ("a probe without a line", "it.name == \"createSocket\") return needs(\"nearby\")", "it.name == \"createSocket\") return free"),
    ("any factory for People Nearby", "owner == \"javax.net.SocketFactory\" && it.name == \"createSocket\"", "owner == \"javax.net.SocketFactory\""),
    ("sockets below Java", "it.name in setOf(\"socket\", \"socketpair\", \"connect\", \"bind\", \"sendto\")", "false"),
    ("another library", "PREFIXES.any(owner::startsWith)", "false"),
    ("a certificate is a request", "\"*\" in HARMLESS[owner].orEmpty()", "false"),
    ("a harmless method is a question", "it.name in HARMLESS[owner].orEmpty() || ", ""),
    ("a URL is a text", "if (url || NETWORKING", "if (NETWORKING"),
    ("a URL of a harmless type", "if (!url && (it.name", "if ((it.name"),
    ("an unknown name passes", "NETWORKING.any(owner::startsWith) || ", ""),
    ("a player loads nothing", " || it.name in LOADERS[owner].orEmpty()", ""),
    ("the engine loads for nobody", "        if (it.name in ENGINE_LOADS[owner].orEmpty()) return needs(\"engine\")\n", ""),
    ("the system's own client", "owner in FORBIDDEN || ", ""),
    ("a class built on a socket", "superName?.let { add(it, \"<extends>\", \"\") }", ""),
    ("a method that is handed on", "for (argument in arguments) if (argument is Handle) add(argument.owner, argument.name, argument.desc)", ""),
    ("a lambda is a class of its own", "reader.className.substringBefore('$')", "reader.className"),
    ("the object PlainHttp is a client", " && method != \"<clinit>\"", ""),
    ("whoever reads a server makes one", "(module == HTTP_MODULE || name != \"<init>\")", "(module != HTTP_MODULE && name == \"of\")"),
    ("whoever makes a server is not seen", "(module == HTTP_MODULE || name != \"<init>\")", "true"),
    ("a server's name by two ways", "override fun visitLabel(label: Label) { constant = null }", "override fun visitLabel(label: Label) = Unit"),
]

JUDGE, FRONT = "scripts/lib/traffic_judge.py", "scripts/lib/traffic_front.py"
SESSION = "scripts/traffic-session.py"
SESSION_BREAKS = [
    ("cookies for all", JUDGE, "{\"cookie\": {\"webContent\", \"engine\"}, ", "{"),
    ("an account for all", JUDGE, "\"authorization\": {\"api\"}, ", ""),
    ("Plain-Client for all", JUDGE, ", \"plain-client\": {\"api\", \"commentsRead\", \"reports\"}}", "}"),
    ("the log's own yes", JUDGE, "        carried(client, f\"the log's line of {client}\"", "        (lambda *_: None)(client, f\"the log's line of {client}\""),
    ("the server's own yes", JUDGE, "        carried(client, f\"{seen.method}", "        (lambda *_: None)(client, f\"{seen.method}"),
    ("the engine's other requests", JUDGE, "        client = whose(seen) or \"engine\"\n", "        client = whose(seen)\n        if client is None:\n            continue\n"),
    ("a line nobody can read", JUDGE, "            faults.append(f\"a line of the log that nobody can read", "            str(f\"a line of the log that nobody can read"),
    ("another part's line", JUDGE, "        if found[\"part\"] != run:", "        if False:"),
    ("a row of another build", JUDGE, "        if not declared:", "        if False:"),
    ("a client that waits", JUDGE, "elif all(part.state == \"waits\" for part in declared):", "elif False:"),
    ("one part of two that waits", JUDGE, "all(part.state == \"waits\"", "any(part.state == \"waits\""),
    ("a refusal is a connection", JUDGE, "        if found[\"end\"] == \"refused\":\n            continue ", "        if False:\n            continue "),
    ("private anywhere", JUDGE, "            if not piece.private:", "            if False:"),
    ("any host", JUDGE, "        elif host not in (", "        elif host in () and host not in ("),
    ("a site's host for Plain's server", JUDGE, "if client in OWN_SERVER else", "if True else"),
    ("a connection to the trap", JUDGE, "    if connections.get(\"trap\"):", "    if False:"),
    ("a route that the part may not call", JUDGE, "        if seen.listener == \"server\" and seen.path.startswith(tuple(piece.never)):", "        if False:"),
    ("a request without a line", JUDGE, "sorted(reached - asked - {own, \"engine\"})", "()"),
    ("nobody recorded", JUDGE, "    if not first or first[0] != run:\n", "    if not first:\n        return None\n    if first[0] != run:\n"),
    ("another run's log", JUDGE, "    if not first or first[0] != run:", "    if not first:"),
    ("a log without its end", JUDGE, "    if not end or end[1] != run:\n", "    if not end:\n        return None\n    if end[1] != run:\n"),
    ("a lost line", JUDGE, "    if int(end[2]) != len(lines) - 2:", "    if False:"),
    ("an app of another edition", JUDGE, " or there != app:", ":"),
    ("an app of another type", JUDGE, "says.get(\"type\") != \"traffic\" or ", ""),
    ("a regular tab for a private one", JUDGE, "        elif piece.private and client == own:", "        elif False:"),
    ("a request that a piece needs", JUDGE, "    if missing:", "    if False:"),
    ("any method will do", JUDGE, "one[:3] == need[:3] and", "one[:2] == need[:2] and"),
    ("a piece that needs nothing", JUDGE, "    if name and own not in {client", "    if False and own not in {client"),
    ("a method that nobody knows", JUDGE, "        if seen.method not in METHODS:", "        if False:"),
    ("an unknown method is not counted", FRONT, "    def unknown(self):\n        self.note()\n", "    def unknown(self):\n"),
    ("noise is not counted", FRONT, "        self.server.counts.saw(Seen(self.server.name, \"?\"", "        str(Seen(self.server.name, \"?\""),
    ("a silent control", JUDGE, "    if name and own != \"engine\" and own not in asked:", "    if False:"),
    ("the engine's loads count", JUDGE, "client = whose(seen) or \"engine\"", "client = whose(seen) or own"),
    ("a page has to have a line", JUDGE, "name and own != \"engine\" and own not in asked", "name and own not in asked"),
    ("a name is no witness", JUDGE, "            names.append((client, \"dns\", \"ASK\", host))", "            pass"),
    ("any name may be looked up", JUDGE, "set(piece.hosts) if client == \"lookup\" else ", "{host} if client == \"lookup\" else "),
    ("a site's host may be looked up", JUDGE, "set(piece.hosts) if client == \"lookup\" else ", ""),
    ("a start opens a page by itself", JUDGE, "        if not name and client == \"engine\":", "        if False:"),
    ("a page's file is asked for twice", JUDGE, "            left.remove(seen[:3])", "            pass"),
    ("a file that no page named", JUDGE, "            faults.append(f\"{own} asked for {seen.method}", "            str(f\"{own} asked for {seen.method}"),
    ("another tab's cookies", JUDGE, "        if seen.cookies != tuple(sorted(exact.cookies)):", "        if False:"),
    ("no cookies", JUDGE, "        if seen.cookies != tuple(sorted(exact.cookies)):", "        if set(seen.cookies) - set(exact.cookies):"),
    ("another user agent", JUDGE, "        if {seen.agent} != agents:", "        if False:"),
    ("an agent of the tab beside it", JUDGE, "if seen.engine and (seen.listener, seen.path) in files}", "if seen.engine}"),
    ("another page is named", JUDGE, "        if seen.referrer != names:", "        if False:"),
    ("no page is named", JUDGE, "        if seen.referrer != names:", "        if seen.referrer and seen.referrer != names:"),
    ("a file that the engine was led to", JUDGE, "        names = \"/\" if seen.path in exact.led else exact.page", "        names = exact.page"),
    ("the site alone is enough", JUDGE, "        if seen.referrer != names:", "        if seen.referrer not in (names, \"/\"):"),
    ("a request that the log does not have", JUDGE, "    if came and len(asked) != len(came):", "    if came and len(asked) > len(came):"),
    ("a line without its request", JUDGE, "    if came and len(asked) != len(came):", "    if came and len(asked) < len(came):"),
    ("nobody was kept away", JUDGE, "    if came and len(refused) != exact.refused:", "    if False:"),
    ("the log's word about cookies", JUDGE, "    if any((line[\"cookie\"] == \"yes\") != bool(exact.cookies) for line in asked):", "    if False:"),
    ("an address that no page offered", JUDGE, "own if piece.exact and seen.listener == \"sites\" else None", "None"),
    ("a page of another origin", FRONT, "at.path if at.netloc == self.headers.get(\"Host\") else", "at.path if True else"),
    ("a caller without a play", SESSION, "\"webContent\": {\"WebDownloads\"}}", "\"webContent\": set()}"),
    ("both pages give one cookie", FRONT, "\"/private\": (\"private\", LED)", "\"/private\": (\"regular\", LED)"),
    ("a private tab without the cut", FRONT, "\"/private\": (\"private\", LED)", "\"/private\": (\"private\", LED[:3])"),
    ("the engine's request is Plain's", JUDGE, "\"engine\" if seen.engine else ", ""),
    ("a cut file comes whole", FRONT, "            whole = path != \"/cut.bin\" or self.is_engine()", "            whole = True"),
    ("nobody is sent away", FRONT, "\"/away.bin\": self.server.trap", "\"/elsewhere\": self.server.trap"),
    ("a path belongs to the part that is played", JUDGE, "offered.get((seen.listener, seen.path), ", "(own if (seen.listener, seen.path) in offered else "),
    ("connections are not counted", FRONT, "        self.counts.connected(self.name)\n", ""),
    ("the query is kept", FRONT, "self.command, self.path.split(\"?\")[0], has(\"Cookie\")", "self.command, self.path, has(\"Cookie\")"),
    ("a store without a signature", FRONT, "if not own and \"X-Amz-Signature\" not in query:", "if False:"),
    ("a store that checks no sum", FRONT, "if handler.headers.get(\"x-amz-checksum-sha256\") != self.digest(body):", "if False:"),
    ("the server's own look counts", FRONT, "        if not own:                         #", "        if True:                            #"),
    ("comments are an ordinary call", FRONT, "return \"commentsRead\" if seen.path in COMMENT_READS else ", "return "),
    ("the server gets no body and no headers", FRONT, "if name.lower() not in HOP}\n", "if False}\n"),
    ("an ended session leaves its app", SESSION, "    signal.signal(signal.SIGTERM, ended) ", "    #"),
    ("counts are never emptied", FRONT, "            self.connections, self.requests = {}, []", "            self.connections, self.requests = getattr(self, 'connections', {}), getattr(self, 'requests', [])"),
]


def session(wanted):
    breaks, bad = mutants.pick(SESSION_BREAKS, wanted), []
    with tempfile.TemporaryDirectory() as folder:
        copy = pathlib.Path(folder)
        for part in ("scripts", "tools/tests", "gradle", "docs/data-safety"):
            shutil.copytree(mutants.ROOT / part, copy / part, ignore=shutil.ignore_patterns("__pycache__", "*.jar"))
        # The copy has no git to find them by.
        papers = papers_of(mutants.ROOT)
        env = {**os.environ, "PLAIN_PAPERS": str(papers or copy / "papers")}
        if papers is None:
            print(f"what the tests ask of the plan: {WITHOUT_PAPERS}")

        def tests():
            done = subprocess.run([sys.executable, "-B", "tools/tests/test_traffic.py"], cwd=copy, env=env, capture_output=True, text=True, timeout=120)
            return done.returncode, re.findall(r"^FAIL: (\w+)", done.stderr, re.M), re.findall(r"^ERROR: (\w+)", done.stderr, re.M)

        code, failed, threw = tests()
        if code:
            print(f"FAILED before anything was broken: {failed + threw}")
            return 1
        for name, file, old, new in breaks:
            path = copy / file
            good = path.read_text()
            if good.count(old) != 1:
                print(f"GONE {name}: its line is there {good.count(old)} times")
                bad.append(name)
                continue
            path.write_text(good.replace(old, new))
            code, failed, threw = tests()
            path.write_text(good)
            if failed:
                print(f"noticed  {name}: {', '.join(failed[:3])}", flush=True)
            else:
                print(f"SURVIVED {name}: {'only errors: ' + ', '.join(threw) if threw else 'no test noticed'}", flush=True)
                bad.append(name)
    print(f"SESSION mutants: {len(breaks)} broken, {len(bad)} not noticed {bad}")
    return 1 if bad else 0


if __name__ == "__main__":
    if sys.argv[1:2] == ["session"]:
        sys.exit(session(sys.argv[2:]))
    if sys.argv[1:2] != ["map"]:
        sys.exit(__doc__)
    del sys.argv[1]
    sys.exit(mutants.main("traffic-mutants", [(name, MAP, old, new) for name, old, new in MAP_BREAKS], {MAP: ["NativeTrafficTest"]}, module="build-logic",
                          sources="build-logic/src/main/kotlin/", only=["NativeTrafficTest"]))
