"""Judges one part of the traffic session (docs/plan/01, 2.4): what the app's log says, and what the servers counted.

A part passes when its own client was seen in the log and at its server, and nothing forbidden was seen on either side. A part that did not happen is
"not proved", which is no pass.
"""
import json
import re
from collections import namedtuple
from fnmatch import fnmatchcase
from pathlib import Path

from traffic_front import client_of

TABLE = Path(__file__).resolve().parents[2] / "gradle/native-traffic.tsv"
PASS, FAIL, NOT_PROVED = "pass", "FAIL", "NOT PROVED"
OWN_SERVER = {"api", "commentsRead", "reports", "transfer"}
# Who may carry what (`ClientRules`). Everybody else may not.
MAY = {"cookie": {"webContent", "engine"}, "authorization": {"api"}, "plain-client": {"api", "commentsRead", "reports"}}
LINE = re.compile(
    r"part=(?P<part>\S+) client=(?P<client>\w+) host=(?P<host>\S+) route=(?P<route>\S+) hop=(?P<hop>\d+) cookie=(?P<cookie>yes|no) "
    r"authorization=(?P<authorization>yes|no) plain-client=(?P<plain_client>yes|no) (?P<end>asked|refused)")

BEGIN = re.compile(r"part=(\S+) begin (\{.*\})")
END = re.compile(r"part=(\S+) end lines=(\d+)")
METHODS = {"GET", "HEAD", "POST", "PUT", "DELETE"}  # what the servers know; any other is counted and refused

Part = namedtuple("Part", "name row client builds state step")
# asks: (client, listener, path) of what the stand-in's pages offer, each path to one client: a line of the log holds no path of a site, and a site cannot
# tell who asks. A request there is judged by that client's rules, whichever part is played. hosts: more hosts that the part may ask.
# A page that the engine loads is asked by "engine", which writes no line of the log: the counting server is its witness.
# private: the part plays a private tab, and its client asks for nobody else. never: beginnings of paths of Plain's server that this part may not call.
# A name that the phone's DNS is asked for reaches no server of the session. Its line of the log is its witness: ("lookup", "dns", "ASK", name).
# needs: (client, listener, method, path) of each request that must have arrived, however often; "*" in a path stands for anything.
# exact: (the path of the page that this part's client asks for, the names of its cookies, how often that client is led where it may not go, the paths that the engine was
# led to before it handed them on: of those nobody saw what the page lets them know, so they hear its site alone, PageFile.wish). Then [needs] has all
# that it may ask, each once, every request of it names that page, carries those cookies and no other, and has the page's own user agent, and whatever reaches
# the sites without an engine's words is its. None: that is not looked at.
Exact = namedtuple("Exact", "page cookies refused led", defaults=((),))
Piece = namedtuple("Piece", "asks hosts private never needs exact", defaults=((), (), False, (), (), None))


def read_table(text):
    parts = {}
    for line in text.splitlines():
        if line.strip() and not line.startswith("#"):
            name, row, client, builds, state, step = line.split("\t")
            parts[name] = Part(name, int(row), client, set(builds.split(",")), state, step)
    return parts


def words(edition, mlkit=False, cast=False, spike=False):
    """A composition in the words of the table's column "builds"."""
    return {"all"} | {word for word, there in (("full", edition == "full"), ("mlkit", mlkit), ("cast", cast), ("referrerSpike", spike)) if there}


def told(lines):
    """What the app says it is, in the first line of its log: (run, its composition.json and its build type), or None."""
    begin = BEGIN.fullmatch(lines[0].strip()) if lines else None
    return (begin[1], json.loads(begin[2])) if begin else None


def recorded(lines, run, app):
    """What keeps [lines] from being the whole log of [run] by the app that was asked for, or None. Silence is a record only when somebody was listening."""
    first = told(lines)
    if not first or first[0] != run:
        return "the app's log does not begin with this run, so nothing says that anybody recorded it"
    end = END.fullmatch(lines[-1].strip())
    if not end or end[1] != run:
        return "the app's log of this run has no end, so what came last may be missing"
    if int(end[2]) != len(lines) - 2:
        return f"the app wrote {end[2]} lines, and {len(lines) - 2} came"
    says = first[1]
    there = words(says.get("edition"), says.get("plain.mlkit"), says.get("plain.cast"), says.get("plain.referrerSpike"))
    if says.get("type") != "traffic" or there != app:
        return f"this app is {says.get('type')} for {', '.join(sorted(there))}, and the session was asked for traffic for {', '.join(sorted(app))}"
    return None


def strayed(piece, own, lines, came, agents):
    """What [own] asked beside its piece, or not as the page's engine would have. [lines]: what the app's log has of it. [agents]: of the engine, for the same files."""
    faults, left, exact = [], [need[1:] for need in piece.needs if need[0] == own], piece.exact
    for seen in came:
        if seen[:3] in left:
            left.remove(seen[:3])
        else:
            faults.append(f"{own} asked for {seen.method} {seen.path} at the {seen.listener}, which the page did not, or once more")
        if seen.cookies != tuple(sorted(exact.cookies)):
            faults.append(f"{seen.method} {seen.path} of {own} carried the cookies {', '.join(seen.cookies) or 'none'}, and its page has {', '.join(exact.cookies) or 'none'}")
        names = "/" if seen.path in exact.led else exact.page
        if seen.referrer != names:
            faults.append(f"{seen.method} {seen.path} of {own} named the page {seen.referrer}, where it names {names}")
        if {seen.agent} != agents:
            faults.append(f"{seen.method} {seen.path} of {own} named another user agent than its page")
    asked, refused = ([line for line in lines if line["end"] == end] for end in ("asked", "refused"))
    if came and len(asked) != len(came):
        faults.append(f"the app's log has {len(asked)} requests of {own}, and {len(came)} came")
    if came and len(refused) != exact.refused:
        faults.append(f"{own} was kept from {len(refused)} addresses, and the page leads to {exact.refused} where it may not go")
    if any((line["cookie"] == "yes") != bool(exact.cookies) for line in asked):
        faults.append(f"the app's log is wrong about the cookies of {own}")
    return faults


def judge(name, parts, build, piece, run, lines, connections, requests, hosts, app=None):
    """
    ([PASS, FAIL or NOT_PROVED], [why]). [name]: the part, or None for a start of the app that plays none. [run]: what `-PlainNetLog` was given.
    [lines]: the app's log. [app]: what the app has to say it is, when that is not [build]. [hosts]: {"server": ..., "sites": ...} as a line of the log would name them.
    """
    broken = recorded(lines, run, app or build)
    if broken:
        return FAIL, [broken]
    faults, own, asked, names, logged = [], parts[name].client if name else None, set(), [], []
    offered = {(listener, path): client for client, listener, path in piece.asks}

    def whose(seen):
        return client_of(seen) or ("engine" if seen.engine else offered.get((seen.listener, seen.path), own if piece.exact and seen.listener == "sites" else None))

    def carried(client, who, has):
        for what, may in MAY.items():
            if has(what) and client not in may:
                faults.append(f"{who} carried {'an account' if what == 'authorization' else 'a cookie' if what == 'cookie' else 'Plain-Client'}, which {client} never may")

    for text in lines[1:-1]:
        found = LINE.fullmatch(text.strip())
        if not found:
            faults.append(f"a line of the log that nobody can read: {text.strip()[:120]}")
            continue
        client, host = found["client"], found["host"]
        if found["part"] != run:
            faults.append(f"a line of another part: {found['part']}")
            continue
        declared = [part for part in parts.values() if part.client == client and part.builds & build]
        if not declared:
            rows = sorted({part.row for part in parts.values() if part.client == client})
            faults.append(f"{client} asked, and this build declares no row for it (docs/plan/06, 5.3.2, row {', '.join(map(str, rows)) or 'none'})")
        elif all(part.state == "waits" for part in declared):
            faults.append(f"{client} was seen while its part waits for step {', '.join(sorted({part.step for part in declared}))}: turn the part on in gradle/native-traffic.tsv and write its piece, "
                          "or find out who called it")
        carried(client, f"the log's line of {client}", lambda what: found[what.replace("-", "_")] == "yes")
        if client == own:
            logged.append(found)
        if found["end"] == "refused":
            continue                        # nothing was connected
        asked.add(client)
        if client == "lookup":
            names.append((client, "dns", "ASK", host))
        if host == "private":
            if not piece.private:
                faults.append(f"{client} asked for a private tab, and this part has none")
        elif piece.private and client == own:
            faults.append(f"{client} asked for a regular tab, and this part plays a private one")
        elif host not in ({hosts["server"]} if client in OWN_SERVER else set(piece.hosts) if client == "lookup" else {hosts["sites"], *piece.hosts}):
            faults.append(f"{client} asked {host}, which belongs to no row of this session")

    if connections.get("trap"):
        faults.append(f"{connections['trap']} connection(s) to the address where nobody may connect")
    reached = set()
    for seen in requests:
        if seen.method not in METHODS:
            faults.append(f"{seen.method} {seen.path} at the {seen.listener}: no method that the session knows")
        # What nobody of ours is offered, the page brings along, and the engine asks for it.
        client = whose(seen) or "engine"
        if not name and client == "engine":
            faults.append(f"the engine asked for {seen.method} {seen.path} at the {seen.listener}, and this start opens no page")
        reached.add(client)
        carried(client, f"{seen.method} {seen.path} at the {seen.listener}", lambda what: getattr(seen, what.replace("-", "_")))
        if seen.listener == "server" and seen.path.startswith(tuple(piece.never)):
            faults.append(f"this part may not call {seen.path}")
    for client in sorted(reached - asked - {own, "engine"}):
        faults.append(f"a request of {client} reached the server, and the app's log has no line of it")
    if piece.exact is not None:
        files = {(listener, path) for client, listener, _, path in piece.needs if client == "engine"}
        faults += strayed(piece, own, logged, [seen for seen in requests if whose(seen) == own], {seen.agent for seen in requests if seen.engine and (seen.listener, seen.path) in files})
    if faults:
        return FAIL, list(dict.fromkeys(faults))
    if name and own != "engine" and own not in asked:
        return NOT_PROVED, [f"no line of {own} in the app's log: the part did not happen" + (f", though {own} is what reached the server" if own in reached else "")]
    if name and own not in {client for client, *_ in piece.needs}:
        return NOT_PROVED, [f"the part's piece does not say what {own} has to ask"]
    came = names + [(whose(seen), *seen[:3]) for seen in requests]
    missing = [need for need in piece.needs if not any(one[:3] == need[:3] and fnmatchcase(one[3], need[3]) for one in came)]
    if missing:
        return NOT_PROVED, [f"{method} {path} of {client} never arrived at the {listener}" for client, listener, method, path in missing]
    return PASS, []
