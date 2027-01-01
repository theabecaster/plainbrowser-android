#!/usr/bin/env python3
"""The overlay: test files of ours that run inside a private copy of the pinned iOS tree and write what Android must match
(docs/plan/01, 2.9). Started by scripts/ios-overlay.sh, as a job of the queue.

    overlay.py mac [<iOS commit>]       export what plain Swift knows: `swift test` on macOS, no simulator
    overlay.py compile-mac [<iOS commit>] build what the mac run needs, as a job of its own before it
    overlay.py compile [<iOS commit>]   build what the simulator run needs. No simulator is touched: a build job, to do before it
    overlay.py simulator [<iOS commit>] export what needs UIKit or WebKit, through the pinned scripts/test.sh: a simulator job
    overlay.py pages [<iOS commit>]     save every answer of the UI tests' server: a Mac Catalyst program, no simulator
    overlay.py import [--from <folder>] the pinned Swift opens what Kotlin wrote in contract-android/. With --from it reads another
                                        folder, to try the run itself, and records nothing
    overlay.py server [<iOS commit>]    export what the pinned Go server decides, with its own scripts/test.sh and a Postgres of its own
    overlay.py agree [made]             the pinned Go server says the same as contract/vectors/ (or as what the mac run made, before a
                                        sync): no database

The files are in tools/ios-overlay/: Tests/<Target>/ goes into that test target, Shared/ into each of them. A row of the manifest
with the source "overlay" names its run and its target as the writer: "mac MessagesCoreTests", "pages PlainUITests". The result waits in
.ios-ref/made/<run>/ until contract-sync.sh takes it over. contract/vectors/made-by.json says which commit and which files
of ours made what is in contract/: when one of them changes, the lint fails until the run was done again.
"""
import hashlib
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
from pathlib import Path

import keeper

SOURCES, EXPORTS, STAGING, VECTORS = "tools/ios-overlay", ".ios-ref", "new-", "contract/vectors/"
MADE_BY = VECTORS + "made-by.json"
ANDROID, OPENED = "contract-android/", "contract-android/opened-by-ios.json"
SEALED, OWN = {"enc": "enc", "ct": "sealed", "blob": "sealed", "sig": "sig"}, "sealed by the app's own code"      # members of a seal
TESTS, OURS = "Packages/PlainKit/Tests", "PlainContract"      # every file of ours begins with this name, and no file of iOS does
RUNS = {"mac": (VECTORS, "contract/web-scripts/"), "simulator": (VECTORS, "contract/web-scripts/"), "pages": ("contract/test-pages/",), "server": (VECTORS,)}      # and the folders a run may write in
# The top folders of iOS that a run never reads: no Swift of ours opens a file there, and the Go server is tested from its own folder alone.
UNREAD = {"docs", "scripts", "server", "tools"}
PAGES, RULES = SOURCES + "/pages.json", SOURCES + "/rules.json"
SECONDS = {"compile": 780, "test": 420}
CORES = max(1, min(4, (os.cpu_count() or 2) // 2))       # others work on this Mac too
# Lets our tests read what is private to a file of iOS, with @_private(sourceFile:). The code itself stays as it is.
PRIVATE = "OTHER_SWIFT_FLAGS = $(inherited) -enable-private-imports\nONLY_ACTIVE_ARCH = YES\nARCHS = arm64\n"
SERVER = ["TestServer.swift", "PlacePage.swift", "WalletTestPasses.swift", "SystemTestFiles.swift"]      # in PlainUITests/Support/


class Fault(Exception):
    pass


def digest(data):
    return hashlib.sha256(data).hexdigest()


def importer(row):
    """The test target that opens a file of Kotlin's: a reader "mac <Target>" in its row. None when no Swift reads it."""
    found = re.search(r"(?:^|, )mac (\w+)(?:,|$)", row.readers) if row.source == "android" and row.kind == "vector" else None
    return found[1] if found else None


def writer(row):
    """The run and the target that write a row's file, or None when the row does not say it right."""
    found = re.fullmatch(r"(\w+) (\w+)", row.writer)
    return (found[1], found[2]) if found and found[1] in RUNS else None


def row_problem(row):
    if row.destination == MADE_BY:
        return None if row.kind == "asset" and row.writer == "ios-overlay.sh" else "%s is an asset of ios-overlay.sh" % MADE_BY
    if not writer(row):
        return "the writer of an overlay file is its run (%s) and its test target" % ", ".join(sorted(RUNS))
    places = RUNS[writer(row)[0]]
    if not re.fullmatch(r"ready|waits [0-9a-f]{12}", row.state) or row.ios_path != "-" or not row.destination.startswith(places) or row.kind != ("vector" if row.destination.startswith(VECTORS) else "asset"):
        return "a file of the run %s is ready, has no iOS path and is a vector in %s, or an asset elsewhere" % (writer(row)[0], " or ".join(places))
    return None


def of_overlay(rows):
    return [row for row in rows if row.source == "overlay" and row.destination != MADE_BY]


def sources(root, target):
    """What goes into a target: the name there, and the file here."""
    go = root / SOURCES / "server/internal" / target
    if go.is_dir():
        return {path.name: path for path in sorted(go.glob("*.go"))}
    files = {}
    for folder in (root / SOURCES / "Shared", root / SOURCES / "Tests" / target):
        for path in sorted(folder.glob("*.swift")):
            if not path.name.startswith(OURS) or path.name in files:
                raise Fault("%s: a file of the overlay has a name of its own that begins with %s" % (path.relative_to(root), OURS))
            files[path.name] = path
    return files


def fingerprint(root, target, run=None, without=(), imports=False):
    """Of our files in a target. The import tests write nothing in contract/, so they count only when asked for. A file that is
    whole inside #if for the other system does not count for a run."""
    other = {"mac": "#if canImport(UIKit)", "simulator": "#if os(macOS)"}.get(run)
    lines = ["%s %s" % (digest(path.read_bytes()), name) for name, path in sorted(sources(root, target).items())
             if (imports or not name.startswith(OURS + "Import")) and name not in without and other not in path.read_text().splitlines()[:3]]
    return hashlib.sha256("\n".join(lines).encode()).hexdigest()


def exporter(root, row):
    """The file of ours that writes a row's file: it names it."""
    named = '"%s"' % row.destination.replace(VECTORS, "", 1)
    found = [path for path in sources(root, writer(row)[1]).values() if named in path.read_text()]
    if len(found) != 1:
        raise Fault("%s: %d files of ours name it, and one has to" % (row.destination, len(found)))
    return found[0]


def waiting(row):
    """A row with the state "waits <12 digits of the SHA-256 of its exporter>": its exporter is here and its run was not possible
    yet. A sync goes on without the file; the row says ready before the sync that follows the run."""
    return row.state.startswith("waits ")


def left_out(root, rows, target):
    return {exporter(root, row).name for row in of_overlay(rows) if waiting(row) and writer(row)[1] == target}


def waits_wrongly(root, rows):
    faults = []
    for row in of_overlay(rows):
        if waiting(row):
            path = exporter(root, row)
            now = digest(path.read_bytes())[:12]
            if row.state != "waits " + now:
                faults.append("%s waits for its run by a mark that is older than %s: the mark is now: waits %s" % (row.destination, path.name, now))
            for other in of_overlay(rows):
                if not waiting(other) and writer(other)[1] == writer(row)[1] and ('"%s"' % other.destination.replace(VECTORS, "", 1)) in path.read_text():
                    faults.append("%s waits, and %s of the same exporter does not" % (row.destination, other.destination))
    return faults


def made_by(root, pin, rows):
    """Of each run and target, so that a target that two runs use is not old for one when the other's files change."""
    places = sorted({writer(row) for row in of_overlay(rows) if not waiting(row)})
    return (json.dumps({"ios": pin, "targets": {"%s %s" % place: fingerprint(root, place[1], place[0], left_out(root, rows, place[1])) for place in places}},
                       indent=2) + "\n").encode()


def stale(root, pin, rows):
    """The runs and targets whose files in contract/ were made by another commit or by other files of ours."""
    now = json.loads(made_by(root, pin, rows))
    path = root / MADE_BY
    then = json.loads(path.read_text()) if path.is_file() else {"ios": None, "targets": {}}
    return {name for name, value in now["targets"].items() if then["ios"] != pin or then["targets"].get(name) != value}


def record(root, pin, rows, files):
    """Which bytes the pinned Swift opened, and with which tests of ours."""
    targets = {row.destination: importer(row) for row in rows if importer(row)}
    return {"ios": pin, "files": {name: {"sha256": digest(data), "tests": fingerprint(root, targets[name], imports=True)} for name, data in sorted(files.items())}}


def seals(value):
    """Every object in a file that is a seal or holds a signature: (its name, the object)."""
    if isinstance(value, dict):
        if any(isinstance(value.get(member), str) for member in SEALED):
            yield str(value.get("name", "?")), value
        value = list(value.values())
    for part in value if isinstance(value, list) else []:
        yield from seals(part)


def copies(root, files):
    """The seals in Kotlin's files that are nobody's new work. A seal with a fixed ephemeral key has to have the bytes of the Swift one;
    a random one, and every signature, is Kotlin's own, so it is in no Swift file, whatever the case is called there. And no two of
    Kotlin's seals are the same."""
    swift, seen, faults = set(), {}, []
    for path in sorted((root / VECTORS).rglob("*.json")):
        swift |= {(kind, case[member].lower()) for _, case in seals(json.loads(path.read_bytes())) for member, kind in SEALED.items() if isinstance(case.get(member), str)}
    for name, data in sorted(files.items()):
        try:
            found = list(seals(json.loads(data)))
        except ValueError:
            faults.append("%s is no JSON" % name)
            continue
        for title, case in found:
            own = "ephemeral_private" not in case or title.endswith(OWN)
            for member, kind in SEALED.items():
                if not isinstance(case.get(member), str):
                    continue
                where, value = "%s, %s" % (name, title), (kind, case[member].lower())
                if (own or kind == "sig") and value in swift:
                    faults.append("%s of %s is in contract/vectors/: a copy, not what Kotlin made" % (member, where))
                if kind != "sig" and value in seen:
                    faults.append("%s of %s is also that of %s" % (member, where, seen[value]))
                seen.setdefault(value, where)
    return faults


def unopened(root, pin, rows):
    """What is wrong with Kotlin's files. A row that says ready asks for its file and for its entry in the record; before Kotlin wrote
    them the rows say pending. The record shows which bytes were opened. It cannot prove it to somebody who writes it by hand:
    the import run does that."""
    ready = {row.destination for row in rows if importer(row) and row.state == "ready"}
    files = {row.destination: (root / row.destination).read_bytes() for row in rows if importer(row) and (root / row.destination).is_file()}
    then = json.loads((root / OPENED).read_text()) if (root / OPENED).is_file() else {"ios": None, "files": {}}
    now = record(root, pin, rows, files)
    faults = ["%s is there: its row and those of the other files of the import say ready now" % name for name in sorted(set(files) - ready)]
    faults += ["%s is missing" % name for name in sorted(ready - set(files))]
    faults += ["%s is in %s and in no row that says ready" % (name, OPENED) for name in sorted(set(then["files"]) - ready)]
    faults += ["%s: the pinned Swift has not opened it as it is now: run scripts/ios-overlay.sh import" % name for name in sorted(set(files) & ready)
               if then["ios"] != pin or then["files"].get(name) != now["files"][name]]
    return faults + copies(root, files)


def lint(root, pin, rows):
    folder = root / RUNS["pages"][0]
    pages = not_whole(root, {path.name: path.read_bytes() for path in folder.iterdir()}) if (folder / "index.json").is_file() else []
    here = {row.destination: (root / row.destination).read_bytes() for row in of_overlay(rows) if (root / row.destination).is_file()}
    return unopened(root, pin, rows) + waits_wrongly(root, rows) + made_by_others(root, pin, rows) + pages + fewer(root, here)


def made_by_others(root, pin, rows):
    if not of_overlay(rows):
        return []
    return ["the files of %s in contract/ were made by another iOS commit or by other files of tools/ios-overlay/: run scripts/ios-overlay.sh %s, "
            "then scripts/contract-sync.sh" % (place.split()[1], place.split()[0])
            for place in sorted(stale(root, pin, rows))]


def take(root, pin, rows, old_files, old_pin):
    """The overlay's files for a sync: what a run left ready, else what contract/ has, as long as it is still right. made-by.json is
    believed only as the lock has it, and only for the pin of the lock."""
    if not of_overlay(rows):
        return {}
    files, faults, old = {}, set(waits_wrongly(root, rows)), stale(root, pin, rows)
    believed = old_pin == pin and (root / MADE_BY).is_file() and digest((root / MADE_BY).read_bytes()) == old_files.get(MADE_BY)
    held = {}
    def holds(run, made):
        """A run counts for its own commit, and for a later one that changed nothing the run reads."""
        if made == pin:
            return True
        if (run, made) not in held:
            held[run, made] = same_for(root, run, made, pin)
            if held[run, made]:
                print("overlay: %s was made at iOS %s; nothing that it reads is different at %s" % (run, made[:9], pin[:9]))
        return held[run, made]
    for row in of_overlay(rows):
        if waiting(row):
            continue
        run, target = writer(row)
        made, here = root / EXPORTS / "made" / run, root / row.destination
        about = json.loads((made / "made-by.json").read_text()) if (made / "made-by.json").is_file() else {"ios": None, "targets": {}}
        if holds(run, about["ios"]) and about["targets"].get(target) == fingerprint(root, target, run, left_out(root, rows, target)) and (made / row.destination).is_file():
            data = (made / row.destination).read_bytes()
            if digest(data) == about.get("files", {}).get(row.destination):
                files[row.destination] = data
            else:
                faults.add("%s: in .ios-ref/made/ it is not as the run wrote it: run scripts/ios-overlay.sh %s %s again" % (row.destination, run, pin[:9]))
        elif believed and "%s %s" % (run, target) not in old and here.is_file() and digest(here.read_bytes()) == old_files.get(row.destination):
            files[row.destination] = here.read_bytes()
        else:
            faults.add("%s: not made yet for iOS %s: run scripts/ios-overlay.sh %s %s, then this again" % (row.destination, pin[:9], run, pin[:9]))
    if faults:
        raise Fault("\n".join(sorted(faults)))
    files[MADE_BY] = made_by(root, pin, rows)
    return files


def tree_hash(folder, skip):
    """Git's own hash of a folder as it is on disk (None when it holds nothing), so that nothing beside it has to be believed."""
    entries = []
    for path in folder.iterdir():
        if skip(path):
            continue
        if path.is_symlink() or not (path.is_dir() or path.is_file()):
            raise Fault("%s is no plain file" % path)
        if path.is_dir():
            inside = tree_hash(path, skip)
            if inside:
                entries.append((path.name.encode() + b"/", b"40000 " + path.name.encode() + b"\0" + inside))
        else:
            data = path.read_bytes()
            mode = b"100755 " if path.stat().st_mode & 0o100 else b"100644 "
            entries.append((path.name.encode(), mode + path.name.encode() + b"\0" + hashlib.sha1(b"blob %d\0" % len(data) + data).digest()))
    data = b"".join(entry for _, entry in sorted(entries))
    return hashlib.sha1(b"tree %d\0" % len(data) + data).digest() if entries else None


def verify(root, tree, pin):
    """The copy is the pinned tree, whole, apart from our own files in the test targets. The commit object, which a sync leaves beside
    the copy, hashes to the pin and names the tree; so an edited copy never writes a file in the pin's name."""
    commit = root / EXPORTS / (pin + ".commit")
    data = commit.read_bytes() if commit.is_file() else b""
    named = re.match(rb"tree ([0-9a-f]{40})\n", data)
    tests = tree / TESTS
    def ours(path): return path.name == ".DS_Store" or path == tree / "build" or (path.name.startswith(OURS) and path.parent.parent == tests)
    if hashlib.sha1(b"commit %d\0" % len(data) + data).hexdigest() != pin or not named or tree_hash(tree, ours) != bytes.fromhex(named[1].decode()):
        raise Fault(".ios-ref/%s is not the pinned tree any more: run scripts/contract-sync.sh %s first" % (pin, pin[:9]))


def same_for(root, run, made, pin):
    """Whether a run that was made at another commit would read the same files of iOS at this one. Both copies are here and whole."""
    if not isinstance(made, str) or not re.fullmatch("[0-9a-f]{40}", made) or not all((root / EXPORTS / commit).is_dir() for commit in (made, pin)):
        return False
    parts = []
    for commit in (made, pin):
        tree = root / EXPORTS / commit
        verify(root, tree, commit)
        tests = tree / TESTS
        def ours(path): return path.name == ".DS_Store" or path == tree / "build" or (path.name.startswith(OURS) and path.parent.parent == tests)
        if run == "server":
            parts.append(tree_hash(tree / "server", ours) if (tree / "server").is_dir() else None)
        else:
            # `swift test` builds the package alone, never the app's UI tests. The pages come from there.
            unread = UNREAD | ({"PlainUITests"} if run == "mac" else set())
            parts.append(tree_hash(tree, lambda path: ours(path) or (path.parent == tree and path.name in unread)))
    return parts[0] is not None and parts[0] == parts[1]


def borrowed(tree, ours):
    """Files of an iOS app target, which no test target can import: a line "// Beside it: <path in the pinned tree>" in a file of ours
    puts an unchanged copy next to it."""
    files = {}
    for path in ours.values():
        for named in re.findall(r"^// Beside it: (\S+\.swift)$", path.read_text(), re.M):
            if ".." in named or not (tree / named).is_file():
                raise Fault("%s: the pin has no file %s" % (path.name, named))
            files[OURS + "Beside" + Path(named).name] = tree / named
    return files


def install(root, tree, targets):
    verify(root, tree, tree.name)
    for target in targets:
        folder = tree / TESTS / target
        if not folder.is_dir():
            raise Fault("the pin has no test target %s" % target)
        ours = sources(root, target)
        ours.update(borrowed(tree, ours))
        for path in folder.glob(OURS + "*"):              # an earlier run's; one that is still the same is not compiled again
            if path.name not in ours or path.read_bytes() != ours[path.name].read_bytes():
                path.unlink()
        for name, path in ours.items():
            if not (folder / name).exists():
                shutil.copyfile(str(path), str(folder / name))


def no_helper_left(places, when):
    """No test helper of these packages runs. One that does takes a core for hours, so it is stopped and the run fails."""
    left = keeper.helpers(places)
    for pid in left:
        try:
            os.kill(pid, signal.SIGKILL)
        except OSError:
            pass
    if left:
        raise Fault("%s this run a test helper of %s was still there (%s). It is stopped; find out why" % (when, ", ".join(map(str, places)), ", ".join(map(str, left))))


def alone(places, work):
    """`work` with no helper of the same packages before it and none after it."""
    no_helper_left(places, "before")
    faults = []
    try:
        return work()
    except Fault as fault:
        faults.append(str(fault))
    finally:
        try:
            no_helper_left(places, "after")
        except Fault as fault:
            faults.append(str(fault))
        if faults:
            raise Fault("\n".join(faults))


def execute(what, command, folder, log, extra):
    """Runs a step with a time limit of its own. Nothing of it is left after that, however it ends (keeper.py)."""
    with open(log, "ab") as out:
        job = keeper.Kept([str(part) for part in command], folder, out, extra)
        try:
            code = job.wait(SECONDS[what])
        except subprocess.TimeoutExpired:
            raise Fault("%s: stopped after %d s; %s" % (what, SECONDS[what], log)) from None
        finally:
            ended = job.stop()
    if ended == keeper.LEFT:
        raise Fault("%s: some of its processes would not end; %s" % (what, log))
    if code:
        lines = re.sub(r"\x1b\[[0-9;]*m", "", Path(log).read_text(errors="replace")).splitlines()
        said = [line for line in lines if re.search(r"\berror: (?!the following command)|✘|Fatal error|^pages: |^\s+plaincontract_test\.go:\d+: ", line)][:40] or lines[-20:]
        print("\n".join(line.replace(str(folder), "")[:400] for line in said), file=sys.stderr)
        raise Fault("%s: ended with %d" % (what, code))


def written(folder):
    return {str(path.relative_to(folder)): path.read_bytes() for path in sorted(folder.rglob("*")) if path.is_file()}


def parting(first, second):
    """Where two passes part: the text around it in both. Without it a fault that comes once in many runs says nothing."""
    at = len(os.path.commonprefix([first, second]))
    return " | ".join(repr(data[max(0, at - 200):at + 120].decode(errors="replace")) for data in (first, second))


def compare(first, second, wanted):
    """The faults of a run: not the files of the manifest, an empty one, or a second pass with other bytes."""
    faults = ["%s was not written" % name for name in sorted(wanted - (set(first) & set(second)))]
    faults += ["%s has no row in the manifest" % name for name in sorted((set(first) | set(second)) - wanted)]
    for name, data in sorted(first.items()):
        if name in second and second[name] != data:
            faults.append("%s is not the same on a second run: %s" % (name, parting(data, second[name])))
        if not name.endswith(".json"):
            faults += [] if data else ["%s is empty" % name]
            continue
        try:
            holds = json.loads(data)
            parts = [part for part in holds.values() if isinstance(part, (list, dict))] if isinstance(holds, dict) else []
            if not holds:
                faults.append("%s is empty" % name)
            elif not (isinstance(holds, list) or any(isinstance(part, list) for part in parts)) or not all(parts):
                faults.append("%s has no cases, or an empty list of them" % name)
        except ValueError as reason:
            faults.append("%s is no JSON: %s" % (name, reason))
    return faults


def not_whole(root, files):
    """The faults of contract/test-pages/, `files` by name: tools/ios-overlay/pages.json, kept by hand, says what was asked and what has an
    answer of its own. So an answer that is missing on both passes is seen, and no redirect leads to nothing."""
    index, wanted = json.loads(files["index.json"]), json.loads((root / PAGES).read_text())
    faults, routes, named = [], {}, {"index.json"}
    ranges = [name for names in wanted["ranges"].values() for name in names]
    if list(index.get("variants", {})) != wanted["variants"] + ranges:
        faults.append("the variants are not those of " + PAGES)
    for route in index["routes"]:
        if route["request"] in routes:
            faults.append("%s is in it twice" % route["request"])
        routes[route["request"]] = route
    faults += ["%s is not in it" % name for name in wanted["routes"] if name not in routes]
    faults += ["%s is not in %s" % (name, PAGES) for name in routes if name not in wanted["routes"]]
    answers = [answer for route in routes.values() for answer in route["answers"]]
    for name in sorted(set(routes) & set(wanted["routes"])):
        own = [answer["when"] for answer in routes[name]["answers"]]
        if own != wanted["routes"][name]:
            faults.append("%s has other answers of its own: %s" % (name, ", ".join(own)))
        rest = [when for when in wanted["variants"] + wanted["ranges"].get(name, []) if when not in own]
        if routes[name]["as_first"] != rest:      # each variant once: with an answer of its own, or as the first one
            faults.append("%s answers these as the first: %s; it has to be: %s" % (name, ", ".join(routes[name]["as_first"]), ", ".join(rest)))
    turns = index.get("in_turn", [])
    if [[[step["request"], step["when"]] for step in turn["steps"]] for turn in turns] != wanted["in_turn"]:
        faults.append("the requests in turn are not those of " + PAGES)
    for answer in answers + [step for turn in turns for step in turn["steps"]]:
        named.add(answer.get("body", {}).get("file", "index.json"))
    faults += ["%s is not there" % name for name in sorted(named - set(files))] + ["%s belongs to no answer" % name for name in sorted(set(files) - named)]
    for name, route in routes.items():
        for header in (header for answer in route["answers"] for header in answer["headers"] if header["name"] == "Location"):
            to = re.sub(r"^http://(127\.0\.0\.1|localhost):\{\{port\}\}(?=/)", "", header["value"])
            if to not in routes and not re.match(r"https?://", to):
                faults.append("%s leads to %s, which has no answer" % (name, to))
    return ["contract/test-pages/index.json: " + fault for fault in faults]


def measure(value):
    """How much is in a file of rules: the steps of each script and of each call, how many cases a list has, and the names of the answers."""
    found = {}
    if "scripts" in value:
        calls = {}
        for script in value["scripts"]:
            before = None
            for step in script["steps"]:
                if set(step) < {"do", "sent", "after"} or len(set(step) & {"answer", "answers"}) != 1 or len(step["after"]) < 3 or step.get("answers") == []:
                    raise Fault("%s: a step without all its parts" % script["name"])
                count = calls.setdefault(step["do"], [0, 0])
                count[0] += 1
                count[1] += step["after"] != before or bool(step["sent"] or step.get("answers"))
                before = step["after"]
        found["scripts"] = {script["name"]: len(script["steps"]) for script in value["scripts"]}
        found["calls, and those that did something"] = calls
        value = {name: part for name, part in value.items() if name != "scripts"}
    for name, part in value.items():
        if name == "members":
            found[name] = part
        elif name == "new":
            found[name] = list(part)
        elif name == "tables":
            found[name] = {rule: [len(table["table"]), len(table["answers"])] for rule, table in part.items()}
        elif isinstance(part, dict) and "tables" in part:
            found[name] = measure(part)
        elif isinstance(part, dict):
            found[name] = [len(part), len(set(map(str, part.values())))]      # the cases, and the different answers
        elif isinstance(part, list):
            found[name] = len(part)
    return found


def differences(here, wanted, path=""):
    if isinstance(here, dict) and isinstance(wanted, dict):
        return [fault for name in [*wanted, *(name for name in here if name not in wanted)] for fault in differences(here.get(name), wanted.get(name), path + "/" + name)]
    return [] if here == wanted else ["%s is %s, and %s says %s" % (path[1:], json.dumps(here), RULES, json.dumps(wanted))]


def fewer(root, files):
    """The faults of the files of rules, `files` by path: tools/ios-overlay/rules.json, kept by hand, says how much is in them, so an
    export that lost cases on both passes is seen."""
    wanted = json.loads((root / RULES).read_text())["files"] if (root / RULES).is_file() else {}
    return ["%s: %s" % (name, fault) for name in wanted if name in files for fault in differences(measure(json.loads(files[name])), wanted[name])]


def come_in(root, pin, rows, given=None):
    """The import run: each file of Kotlin's goes to its test target, which leaves a receipt with the hash of the bytes it read. A test
    that did not run, or read another file, leaves none that fits."""
    wanted = {row.destination: importer(row) for row in rows if importer(row)}
    if not wanted:
        raise Fault("no row of the manifest has a file of Kotlin's that a Swift test reads")
    folder = given or root / ANDROID
    names = {name[len(ANDROID):]: name for name in wanted}
    missing = [name for name in sorted(names) if not (folder / name).is_file() or not (folder / name).stat().st_size]
    if missing:
        raise Fault("\n".join("%s is missing or empty in %s" % (name, folder) for name in missing))
    files = {names[name]: (folder / name).read_bytes() for name in names}      # read once: these bytes are checked, opened and recorded
    faults = [] if given else copies(root, files)
    if faults:
        raise Fault("\n".join(faults))
    exports, tree, targets = root / EXPORTS, root / EXPORTS / pin, sorted(set(wanted.values()))
    if not tree.is_dir():
        raise Fault("no export of iOS %s: run scripts/contract-sync.sh first" % pin[:9])
    install(root, tree, targets)
    found = record(root, pin, rows, files)
    package, log = tree / "Packages/PlainKit", exports / "import.log"
    log.write_bytes(b"")
    scratch = ["--scratch-path", str(exports / ".build")]
    staging = Path(tempfile.mkdtemp(prefix=STAGING, dir=str(exports)))
    try:
        inside, outside = staging / "in", staging / "out"
        outside.mkdir()
        for name in names:
            (inside / name).parent.mkdir(parents=True, exist_ok=True)
            (inside / name).write_bytes(files[names[name]])
        execute("compile", ["swift", "build", "--build-tests", "-j", str(CORES)] + scratch, package, log, {})
        execute("test", ["swift", "test", "--skip-build", "--filter", r"^(%s)\.%sImport" % ("|".join(targets), OURS)] + scratch, package, log,
                {"PLAIN_CONTRACT_IN": str(inside), "PLAIN_CONTRACT_OUT": str(outside), "PLAIN_CONTRACT_KEPT": str(root / VECTORS)})
        receipts = {str(path.relative_to(outside)): json.loads(path.read_text()) for path in outside.rglob("*") if path.is_file()}
    finally:
        shutil.rmtree(str(staging), ignore_errors=True)
    faults = ["%s: no Swift test read it" % name for name in sorted(set(names) - set(receipts))]
    faults += ["%s: a Swift test read it and it has no row" % name for name in sorted(set(receipts) - set(names))]
    for name in sorted(set(names) & set(receipts)):
        about = receipts[name]
        if about["sha256"] != found["files"][names[name]]["sha256"]:
            faults.append("%s: the Swift test read other bytes" % name)
        if not (folder / name).is_file() or (folder / name).read_bytes() != files[names[name]]:
            faults.append("%s changed during the run" % name)
        if not about["opened"] or not about["refused"]:
            faults.append("%s: the Swift test opened %d cases and refused %d" % (name, about["opened"], about["refused"]))
    if faults:
        raise Fault("\n".join(faults))
    for name in sorted(names):
        print("overlay: %s: the pinned Swift opened %d and refused %d changed ones" % (name, receipts[name]["opened"], receipts[name]["refused"]))
    if given:
        print("overlay: read from %s, so nothing is recorded" % given)
        return
    handle, fresh = tempfile.mkstemp(prefix=STAGING, dir=str(exports))
    with os.fdopen(handle, "w") as out:
        out.write(json.dumps(found, indent=2) + "\n")
    os.chmod(fresh, 0o644)
    os.replace(fresh, str(root / OPENED))
    print("overlay: %s is written; commit it with the files" % OPENED)


def go_tests(root, tree, places, command, log):
    """Runs our Go tests of these packages in a copy of the pinned server; all of them must pass. The pin's own copy stays as it is."""
    verify(root, tree, tree.name)
    ours = {place: root / SOURCES / "server/internal" / place / "plaincontract_test.go" for place in places}
    wanted = {name for path in ours.values() for name in re.findall(r"^func (TestPlainContract\w+)\(", path.read_text(), re.M)}
    def run(extra):
        staging = Path(tempfile.mkdtemp(prefix=STAGING, dir=str(root / EXPORTS)))
        before = log.stat().st_size
        try:
            shutil.copytree(str(tree / "server"), str(staging / "server"))
            for place, path in ours.items():
                shutil.copyfile(str(path), str(staging / "server/internal" / place / path.name))
            execute("test", command + ["-v", "-count=1", "-p", str(CORES), "-run", "^TestPlainContract"] + ["./internal/" + place for place in places], staging / "server", log, extra)
        finally:
            shutil.rmtree(str(staging), ignore_errors=True)
        passed = set(re.findall(r"^--- PASS: (\w+)", log.read_bytes()[before:].decode(errors="replace"), re.M))
        if not wanted or passed != wanted:
            raise Fault("the Go server: did not run: %s" % (", ".join(sorted(wanted - passed)) or "any test"))
        return len(wanted)
    return run


def server(root, tree, targets, log):
    return go_tests(root, tree, targets, ["scripts/test.sh"], log)


def agree(root, pin, rows, vectors):
    """The Go packages of ours that write nothing: they read what the pinned Swift wrote."""
    writers = {writer(row)[1] for row in of_overlay(rows)}
    places = sorted(path.parent.name for path in (root / SOURCES / "server/internal").glob("*/plaincontract_test.go") if path.parent.name not in writers)
    log = root / EXPORTS / "agree.log"
    log.write_bytes(b"")
    count = go_tests(root, root / EXPORTS / pin, places, ["go", "test"], log)({"PLAIN_CONTRACT": str(vectors)})
    print("overlay: the pinned Go server agrees in %d tests of %d packages, iOS %s" % (count, len(places), pin[:9]))


def mac(root, tree, targets, log):
    """`swift test` of the package. The first call here compiles; what it gives back runs our export suites once."""
    install(root, tree, targets)
    package, scratch = tree / "Packages/PlainKit", ["--scratch-path", str(root / EXPORTS / ".build")]
    execute("compile", ["swift", "build", "--build-tests", "-j", str(CORES)] + scratch, package, log, {})
    command = ["swift", "test", "--skip-build", "--filter", r"^(%s)\.%sExport" % ("|".join(targets), OURS)] + scratch
    return lambda extra: execute("test", command, package, log, extra)


def for_simulator(root, tree, targets, log):
    """Builds the package's tests for a simulator into the folder that the pinned scripts/test.sh uses."""
    install(root, tree, targets)
    settings = root / EXPORTS / "private.xcconfig"
    settings.write_text(PRIVATE)
    execute("compile", ["xcodebuild", "build-for-testing", "-quiet", "-jobs", str(CORES), "-scheme", "PlainKit-Package", "-destination", "generic/platform=iOS Simulator",
                        "-derivedDataPath", str(tree / "build/pkg")], tree / "Packages/PlainKit", log, {"XCODE_XCCONFIG_FILE": str(settings)})
    return {"XCODE_XCCONFIG_FILE": str(settings)}


def simulator(root, tree, targets, log):
    """The pinned scripts/test.sh takes one of this Mac's standing simulators, puts it back and shuts it down. It hands our tests
    everything that begins with TEST_RUNNER_."""
    settings = for_simulator(root, tree, targets, log)
    suites = ["%s/%s" % (target, name) for target in targets for name in sorted(suites_of(root, target))]
    command = ["scripts/test.sh", "--swift", "none", "--no-ui", "--no-retry", "--devices", "17", "--package-ios", ",".join(suites)]
    return lambda extra: execute("test", command, tree, log, {**settings, **{"TEST_RUNNER_" + name: value for name, value in extra.items()}})


def suites_of(root, target):
    return re.findall(r"struct (%sExport\w+)" % OURS, "\n".join(path.read_text() for path in sources(root, target).values()))


def pages(root, tree, targets, log):
    """The pinned test server needs UIKit, for one PDF, and nothing else of iOS. So it is built as a Mac Catalyst program, with our
    PlainContractPages.swift as its main part."""
    verify(root, tree, tree.name)
    support, place = tree / "PlainUITests/Support", root / EXPORTS / ".pages"
    place.mkdir(exist_ok=True)
    system = subprocess.run(["xcrun", "--sdk", "macosx", "--show-sdk-path"], check=True, capture_output=True, text=True).stdout.strip() + "/System/iOSSupport"
    execute("compile", ["xcrun", "--sdk", "macosx", "swiftc", "-j", str(CORES), "-swift-version", "6", "-target", "arm64-apple-ios27.0-macabi", "-module-name", "PlainPages",
                        "-Fsystem", system + "/System/Library/Frameworks", "-I", system + "/usr/lib/swift", "-L", system + "/usr/lib/swift", "-L", system + "/usr/lib",
                        "-o", str(place / "pages")] + [str(support / name) for name in SERVER] + [str(path) for path in sources(root, targets[0]).values()], place, log, {})
    shutil.copyfile(str(support / "media-clip.mp4"), str(place / "media-clip.mp4"))      # the server looks for it beside its program
    return lambda extra: execute("test", [str(place / "pages"), str(support / "TestServer.swift")], place, log, extra)


def export(root, pin, rows, run):
    """One run: everything is written twice, and waits in .ios-ref/made/<run>/ when both are whole and the same."""
    mine = [row for row in of_overlay(rows) if writer(row)[0] == run]
    targets, wanted = sorted({writer(row)[1] for row in mine}), {row.destination for row in mine}
    if not wanted:
        raise Fault("the manifest has no file for this run")
    tree, exports = root / EXPORTS / pin, root / EXPORTS
    if not tree.is_dir():
        raise Fault("no export of iOS %s: run scripts/contract-sync.sh %s first (it may stop at the files this makes)" % (pin[:9], pin[:9]))
    about = {"ios": pin, "targets": {target: fingerprint(root, target, run, left_out(root, rows, target)) for target in targets}}
    log = exports / (run + ".log")
    log.write_bytes(b"")
    staging = Path(tempfile.mkdtemp(prefix=STAGING, dir=str(exports)))
    try:
        write = {"mac": mac, "simulator": simulator, "pages": pages, "server": server}[run](root, tree, targets, log)
        passes, kept = [], root / RUNS[run][0]
        for name in ("first", "second"):
            out = staging / name / RUNS[run][0]
            out.mkdir(parents=True)
            write({"PLAIN_CONTRACT_OUT": str(out), "PLAIN_CONTRACT_KEPT": str(kept)})
            passes.append(written(staging / name))
            kept = out                                       # the second pass keeps the first one's random values, and nothing else
        faults = compare(passes[0], passes[1], wanted)
        if run == "pages" and not faults:
            faults = not_whole(root, {Path(name).name: data for name, data in passes[0].items()})
        faults = faults or fewer(root, passes[0])
        if faults:
            raise Fault("\n".join(faults))
        ready = staging / "ready"
        for name, data in passes[0].items():
            (ready / name).parent.mkdir(parents=True, exist_ok=True)
            (ready / name).write_bytes(data)
        about["files"] = {name: digest(data) for name, data in passes[0].items()}      # what both passes agreed on
        (ready / "made-by.json").write_text(json.dumps(about))
        place = exports / "made" / run
        place.parent.mkdir(exist_ok=True)
        if place.exists():
            os.rename(str(place), str(staging / "old"))
        os.rename(str(ready), str(place))
    finally:
        shutil.rmtree(str(staging), ignore_errors=True)
    for line in log.read_text(errors="replace").splitlines():
        if re.search(r"Test run with \d+ tests?|^pages: ", line):
            print(line.strip())
    print("overlay: %s wrote %d files of %d targets, twice the same, from iOS %s; next: scripts/contract-sync.sh %s"
          % (run, len(wanted), len(targets), pin[:9], pin[:9]))


def main():
    import contract
    root = Path(__file__).resolve().parents[2]
    asked = sys.argv[1:]
    coming = asked[:1] == ["import"] and (len(asked) == 1 or (len(asked) == 3 and asked[1] == "--from"))
    checking = asked in (["agree"], ["agree", "made"])
    if not coming and not checking and (not asked or asked[0] not in [*RUNS, "compile", "compile-mac"] or len(asked) > 2):
        print(__doc__, file=sys.stderr)
        return 2
    try:
        rows = contract.read_manifest((root / contract.MANIFEST).read_text())
        with contract.turn(root, alone=False):                  # a sync or a clean waits: it would take the tree away
            pin = contract.read_lock(root)[0]
            if coming:
                alone([root / EXPORTS / ".build"], lambda: come_in(root, pin, rows, (root / asked[2]).resolve() if len(asked) == 3 else None))
                return 0
            if checking:
                agree(root, pin, rows, root / EXPORTS / "made/mac" / VECTORS if len(asked) == 2 else root / VECTORS)
                return 0
            if len(asked) == 2:
                named = [path.name for path in (root / EXPORTS).glob(asked[1] + "*") if re.fullmatch("[0-9a-f]{40}", path.name)]
                if len(named) != 1:
                    raise Fault("no single export of iOS %s: run scripts/contract-sync.sh %s first" % (asked[1], asked[1]))
                pin = named[0]
            if asked[0] == "compile-mac":
                (root / EXPORTS / "compile.log").write_bytes(b"")
                targets = sorted({writer(row)[1] for row in of_overlay(rows) if writer(row)[0] == "mac"})
                alone([root / EXPORTS / ".build"], lambda: mac(root, root / EXPORTS / pin, targets, root / EXPORTS / "compile.log"))
                print("overlay: compiled for the mac run")
                return 0
            if asked[0] == "compile":
                tree = root / EXPORTS / pin
                if not tree.is_dir():
                    raise Fault("no export of iOS %s: run scripts/contract-sync.sh %s first" % (pin[:9], pin[:9]))
                (root / EXPORTS / "compile.log").write_bytes(b"")
                for_simulator(root, tree, sorted({writer(row)[1] for row in of_overlay(rows) if writer(row)[0] == "simulator"}), root / EXPORTS / "compile.log")
                print("overlay: compiled for the simulator run")
                return 0
            alone([root / EXPORTS / ".build"], lambda: export(root, pin, rows, asked[0]))
    except (Fault, contract.Fault) as fault:
        print("overlay: %s" % str(fault).replace("\n", "\noverlay: "), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
