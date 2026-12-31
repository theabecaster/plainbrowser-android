#!/usr/bin/env python3
"""Do the files of rules see a wrong port? The pinned TabStore, LaunchRules and ControlRules are broken in many small ways, one at a time, and the
export tests write their files again: a break after which every file is the same is a case that is missing, or changes nothing that can be seen
(tools/ios-overlay/mutants.json names those, each with its reason).

    mutants.py list                 every break
    mutants.py [<part>/<parts>]     compile once with all breaks in it, each behind a switch, then try them (or one part of them)
    mutants.py only "<title>" ...   the same with the breaks of these titles, as `list` prints them

Started by scripts/ios-overlay.sh mutants, as a build job of the queue. It works in .ios-ref/mutants/, a package of its own with BrowserCore and the export
tests, so the copy of the pinned tree stays as it is. The compiled package is kept there for the next part.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import time
from pathlib import Path

import keeper
import overlay

CORE = "Packages/PlainKit/Sources/BrowserCore/"
FIXTURES = "Packages/PlainKit/Tests/BrowserCoreTests/Support/TabStoreFixtures.swift"
KNOWN = overlay.SOURCES + "/mutants.json"
EXPORTERS = {"tabs": "PlainContractExportTabRules", "launch": "PlainContractExportLaunchRules", "control": "PlainContractExportControlRules"}
FILES = {"tabs": ["TabStore.swift", "TabModel.swift", "Settings.swift", "Profile.swift"], "launch": ["LaunchRules.swift", "LaunchHoldRules.swift", "LaunchSaveRules.swift", "NewTabRule.swift"],
         "control": ["ControlRules.swift", "ControlRules+Messages.swift", "ControlRules+Packages.swift", "Listen/ControlRules+Listen.swift",
                     "SiteComments/ControlRules+SiteComments.swift"]}
AT_ONCE, PATIENCE = min(2, overlay.CORES), 60        # others work on this Mac too
SWITCH = """import Foundation

/// Which break is on: put in by tools/contract/mutants.py.
enum Mutant {
    nonisolated(unsafe) static var number = -1, way = ""
    static func bool(_ n: Int, _ value: Bool) -> Bool { n == number ? way == "true" : value }
    static func keep(_ n: Int) -> Bool { n != number }
    static func value(_ n: Int, _ value: Int) -> Int { n == number ? (way == "more" ? value + 1 : value - 1) : value }
    static func value(_ n: Int, _ value: Double) -> Double {
        guard n == number else { return value }
        return switch way { case "more": value + 1; case "less": value - 1; default: value.nextUp }
    }
    /// A comparison that decides the other way when both sides are the same.
    enum Sign { case less, lessOrSame, more, moreOrSame }
    static func edge<T: Comparable>(_ n: Int, _ a: T, _ sign: Sign, _ b: T) -> Bool {
        let right = switch sign { case .less: a < b; case .lessOrSame: a <= b; case .more: a > b; case .moreOrSame: a >= b }
        return n == number && a == b ? !right : right
    }
    static func value(_ n: Int, _ value: Bool) -> Bool { n == number ? !value : value }
}
"""
PACKAGE = """// swift-tools-version: 6.2
import PackageDescription
let package = Package(name: "Mutants", platforms: [.macOS(.v15)], targets: [.target(name: "BrowserCore"), .testTarget(name: "BrowserCoreTests", dependencies: ["BrowserCore"])])
"""
RUNNER = """// Put in by tools/contract/mutants.py: tries the breaks of PLAIN_MUTANTS, one after the other, in one process.
@testable import BrowserCore
import Foundation
import Testing

/// Ends this process, from a thread of its own, when a break takes too long or whoever started the run is gone. It is the second guard: the first one is
/// tools/contract/keeper.py, outside.
enum Watch {
    nonisolated(unsafe) static var since = Date()
    static func begin(_ given: [String: String]) {
        let owner = pid_t(given["PLAIN_MUTANTS_OWNER"]!)!, patience = Double(given["PLAIN_MUTANTS_PATIENCE"]!)!
        since = Date()
        Thread.detachNewThread {
            while true {
                sleep(1)
                if Date().timeIntervalSince(since) > patience || kill(owner, 0) != 0 || getppid() == 1 { kill(getpid(), SIGKILL) }
            }
        }
    }
}

@MainActor @Suite struct PlainContractMutants {
    @Test func run() async throws {
        let given = ProcessInfo.processInfo.environment, out = URL(fileURLWithPath: given["PLAIN_MUTANTS_OUT"]!)
        let log = try FileHandle(forWritingTo: out.appendingPathComponent("log"))
        Watch.begin(given)
        for job in given["PLAIN_MUTANTS"]!.split(separator: ";").map(String.init) {
            let parts = job.split(separator: ":").map(String.init), folder = out.appendingPathComponent("now")
            try? FileManager.default.removeItem(at: folder)
            setenv("PLAIN_CONTRACT_OUT", folder.path, 1)
            try log.write(contentsOf: Data("\\(job)\\t".utf8))
            Watch.since = Date()
            (Mutant.number, Mutant.way) = (Int(parts[1])!, parts[2])
            var failed = ""
            do {
                switch parts[0] {
                case "tabs": try await PlainContractExportTabRules().write()
                case "launch": try PlainContractExportLaunchRules().write()
                default: try PlainContractExportControlRules().write()
                }
            } catch { failed = "\\(error)".replacingOccurrences(of: "\\n", with: " ").prefix(200).description }
            Mutant.number = -1
            let file = "browser/\\(["tabs": "tab", "launch": "launch"][parts[0]] ?? "control")-rules.json"
            let now = try? Data(contentsOf: folder.appendingPathComponent(file))
            if parts[1] == "-1", let now { try now.write(to: out.appendingPathComponent(parts[0])) }
            let same = now == (try? Data(contentsOf: URL(fileURLWithPath: given["PLAIN_CONTRACT_KEPT"]!).appendingPathComponent(file)))
            try log.write(contentsOf: Data("\\(now == nil ? "stopped" : same ? "same" : "differs")\\t\\(failed)\\n".utf8))
        }
    }
}
"""


class Text:
    """A Swift file with the places where it can be broken. Comments are blanked out for the search, so the places are those of the file."""
    def __init__(self, name, text):
        self.name, self.text, self.inserts, self.found = name, text, [], []
        self.code = re.sub(r"//[^\n]*", lambda m: " " * len(m[0]), text)
        self.owners = [(m.start(), m[1]) for m in re.finditer(r"^    (?:@\w+ )?(?:(?:public|private|static|nonisolated|override|internal) )*(?:func|var|init)\b ?(\w*)", self.code, re.M)]

    def owner(self, at):
        return ([name or "init" for start, name in self.owners if start <= at] or ["the type"])[-1]

    def close(self, at):
        """The place of the bracket that closes the one at `at`."""
        depth, quoted = 0, False
        for i in range(at, len(self.code)):
            c = self.code[i]
            if c == '"' and self.code[i - 1] != "\\":
                quoted = not quoted
            elif not quoted and c in "([{":
                depth += 1
            elif not quoted and c in ")]}":
                depth -= 1
                if not depth:
                    return i
        raise ValueError(at)

    def pieces(self, start, end, at=("&&", "||")):
        """The parts of an expression between the operators that are in no bracket of it."""
        parts, i, first = [], start, start
        while i < end:
            if self.code[i] in "([{":
                i = self.close(i)
            else:
                sign = next((s for s in at if self.code.startswith(s, i)), None)
                if sign:
                    parts.append((first, i))
                    first = i = i + len(sign)
                    continue
            i += 1
        parts.append((first, end))
        trimmed = []
        for a, b in parts:
            while a < b and self.code[a].isspace():
                a += 1
            while b > a and self.code[b - 1].isspace():
                b -= 1
            if a < b:
                trimmed.append((a, b))
        return trimmed

    def condition(self, start, end):
        for a, b in self.pieces(start, end, (",",)):
            if re.match(r"(let|var|case|#\w+)\b", self.code[a:b]) or re.match(r".*[^=!<>]=[^=]", self.code[a:b].split("{")[0]):
                continue
            for c, d in self.pieces(a, b):
                self.wrap(c, d, "bool", ("true", "false"))

    def wrap(self, start, end, what, ways):
        if (start, end) not in [(a, b) for a, b, _, _ in self.found]:
            self.found.append((start, end, what, ways))

    def until(self, start, words):
        """The first of `words` after `start` that is in no bracket."""
        i = start
        while i < len(self.code):
            if any(re.match(word, self.code[i:i + 40]) for word in words):
                return i
            i = self.close(i) + 1 if self.code[i] in "([{" else i + 1
        raise ValueError(start)

    def conditions(self):
        for m in re.finditer(r"(?<![\w.#])(guard|if|where)\s+", self.code):
            self.condition(m.end(), self.until(m.end(), [r"\belse\b"] if m[1] == "guard" else [r" \{"]))
        for m in re.finditer(r"\.(?:filter|contains|first|last|removeAll|allSatisfy|firstIndex|lastIndex|prefix)(?: |\((?:where: )?)\{ (?:(?:\w+ )in )?", self.code):
            brace = self.code.index("{", m.start())
            end = self.close(brace)
            if "\n" not in self.code[brace:end] and not re.match(r"(guard|if|let|return)\b", self.code[m.end():]):
                self.condition(m.end(), end)
        for m in re.finditer(r"\breturn (?=[^\n]*(?:&&|==|!=| < |!)|[^\n]*\n\s*&&)", self.code):
            end = m.end()
            while True:
                end = self.code.index("\n", end)
                if not re.match(r"\s*(&&|\|\|)", self.code[end:]):
                    break
                end += 1
            i = m.end()
            while i < end and self.code[i] not in ")]}":      # `else { return x }` ends before its bracket
                i = self.close(i) + 1 if self.code[i] in "([{" else i + 1
            end = min(i, end)
            whole = self.code[m.end():end]
            if "?" not in whole and "{" not in whole and ".some" not in whole and "[" not in whole[:1]:
                self.condition(m.end(), end)

    def constants(self, skip=()):
        for m in re.finditer(r"FixedChoices\.\w+", self.code):
            if m[0] not in skip:
                self.wrap(m.start(), m.end(), "value", None)
        for m in re.finditer(r"(?<=(?:==|>=|<=| >| <| \+| -) )\d+\b(?!\.)", self.code):
            self.wrap(m.start(), m.end(), "value", ("more", "less"))

    def statements(self, skip):
        for m in re.finditer(r"^( {8,})((?:[a-z][\w.\[\]!?]*)(?:\([^\n]*\)| \+?-?= [^\n]*|(?: \{|\(where: \{)[^\n]*\}\)?))$", self.code, re.M):
            line, after = m[2], self.code[m.end():m.end() + 80].lstrip()
            if re.match(r"(let|var|return|case|guard|if|for|while|else|defer|switch|continue|break|func|fatalError|try|await)\b", line) or re.search(skip, line):
                continue
            if re.match(r"[\w.\[\]?]+\.(first|last|firstIndex|lastIndex|contains|flatMap|map|filter|compactMap|allSatisfy|sorted)\b", line) and not re.search(r"\]? [+-]?= ", line):
                continue      # the value of its function
            if sum(line.count(c) for c in "([{") != sum(line.count(c) for c in ")]}") or re.match(r"[.?:&|+]", after) or line.endswith(("=", ",", "(")):
                continue
            if self.code[:m.start()].rstrip().endswith(("(", ",", "=", "??", "&&", "||", ":", "->")):
                continue
            self.found.append((m.start(2), m.end(2), "keep", ("without",)))

    def reads(self, state, flags):
        for m in re.finditer(r"\b%s\.(\w+)" % state, self.code):
            if m[1] in flags:
                self.wrap(m.start(), m.end(), "bool", ("true", "false"))
        for m in re.finditer(r"\b%s\.\w+ == \.\w+" % state, self.code):
            self.wrap(m.start(), m.end(), "bool", ("true", "false"))


def breaks(root, tree):
    """Every break: its number, its ways, its name; and the files with all of them in."""
    texts, every, known, number = {}, [], {}, 0
    constants = "\n".join(path.read_text() for path in (tree / CORE).glob("FixedChoices*.swift"))
    kinds = {}
    for m in re.finditer(r"static let (\w+)(?:: (\w+))? = ([^\n]+)", constants):
        kinds[m[1]] = "Bool" if m[2] == "Bool" or m[3].split()[0] in ("true", "false") else "Double" if m[2] in ("TimeInterval", "Double") or re.match(r"[\d_]+\.\d", m[3]) else "Int" if re.match(r"[\d_]+$", m[3].split("//")[0].strip()) or m[2] == "Int" else None
    for part, names in FILES.items():
        for name in names:
            text = Text(name, (tree / CORE / name).read_text())
            if name == "TabStore.swift":
                text.conditions()
                text.constants()
                text.statements(r"reserveCapacity|\bself\.(persistence|now|windows|profiles|tabs) = |^(tabs = entries|windowOfTab = placed|recentlyClosed = Array)|^(first|second|map|positions|splitMap|destination|built.*|base) = "
                                r"|^(targets|privatePositions|regularPositionsByWindow|splitByTabByWindow)\b.*(?<!target)$|^self\.\w+ = \w+$")
            elif name == "TabModel.swift":
                text.found = []
                for m in re.finditer(r"public (?:func|var) (?:split\(of|shownSplit)[^\n]*\{\n", text.code):
                    end = text.close(m.end() - 2)
                    inner = Text(name, text.text)
                    inner.conditions()
                    text.found += [f for f in inner.found if m.end() <= f[0] and f[1] <= end]
            elif name in ("Settings.swift", "Profile.swift"):
                pass      # only by hand
            elif part == "launch":
                text.conditions()
                text.constants(skip=("FixedChoices.launchPictureMaxHold",))
                if name == "LaunchHoldRules.swift":
                    text.reads("s", ("failed", "hasPainted", "stopped", "isLoading", "nothingBegun"))
                    text.found += [(m.start(), m.end(), "bool", ("true", "false")) for m in re.finditer(r"(?<=!)(hasBegun|isLoading|hasPainted)\b(?=[ }])", text.code)]
            else:
                flags = re.findall(r"public var (\w+) = (?:true|false)", (tree / CORE / "ControlRules.swift").read_text())
                text.reads("state", flags)
                text.constants()
                text.conditions()
            texts[name] = text
            # Outer places first: a condition may be a constant, a read and a comparison at the same time.
            spots, inserts = sorted(set(text.found), key=lambda f: (f[0], -f[1])), []
            def edge(start, end, order, title):
                """The comparison that the whole of start to end is, if it is one, with its sign made an argument."""
                nonlocal number
                signs = [m for m in re.finditer(r" (<=|>=|<|>) ", text.code[start:end])]
                parts = text.pieces(start, end, [m[0] for m in signs])
                if len(signs) != 1 or len(parts) != 2:
                    return
                sign = {"<": ".less", "<=": ".lessOrSame", ">": ".more", ">=": ".moreOrSame"}[signs[0][1]]
                at = start + signs[0].start()
                inserts.extend([(start, 1, order + 0.5, "Mutant.edge(%d, " % number), (at, 0, 1, ", /*"), (at + len(signs[0][0]), 0, 1, "*/ %s, " % sign), (end, 0, -order - 0.5, ")")])
                every.append((part, number, "edge", "%s | when both are the same" % title))
                number += 1

            for order, (start, end, what, ways) in enumerate(spots):
                said = " ".join(text.code[start:end].split())
                if said.isdigit():
                    line = text.code[text.code.rfind("\n", 0, start) + 1:text.code.index("\n", end)]
                    said = "%s in `%s`" % (said, " ".join(line.split())[:120])
                if ways is None:
                    kind = kinds.get(said.split(".")[1])
                    if not kind:
                        continue
                    ways = {"Bool": ("other",), "Int": ("more", "less"), "Double": ("more", "less", "a hair more") if part == "launch" or "Lifetime" in said else ("more", "less")}[kind]
                title = "%s %s: %s" % (name[:-6], text.owner(start), said)
                known[title] = known.get(title, 0) + 1
                if known[title] > 1:
                    title += " #%d" % known[title]
                before, after = ("if Mutant.keep(%d) { " % number, " }") if what == "keep" else ("Mutant.%s(%d, " % (what, number), ")")
                inserts += [(start, 1, order, before), (end, 0, -order, after)]
                every += [(part, number, way, "%s | %s" % (title, way)) for way in ways]
                number += 1
                if what == "bool":
                    edge(start, end, order, title)
            whole, last = [], 0
            for at, _, _, more in sorted(inserts):
                whole += [text.text[last:at], more]
                last = at
            text.broken = "".join(whole) + text.text[last:]
    for part, name, old, new, why in BY_HAND:
        text = texts[name]
        if text.broken.count(old) != 1:
            raise overlay.Fault("%s: %d times in %s with its breaks: %s" % (why, text.broken.count(old), name, old))
        text.broken = text.broken.replace(old, new.replace("@", "Mutant.keep(%d)" % number))
        every.append((part, number, "other", "%s: %s | by hand" % (name[:-6], why)))
        number += 1
    return every, {name: text.broken for name, text in texts.items()}


# What no rule above finds: an order turned around, another one taken, an argument that is ignored. @ is true as long as the break is off.
STORE = "TabStore.swift"
BY_HAND = [
    ("tabs", STORE, "mine ?? candidates.last", "(@ ? mine : nil) ?? candidates.last", "reopenLastClosed ignores the window"),
    ("tabs", STORE, ".sorted { $0.lastActiveAt < $1.lastActiveAt }", ".sorted { @ ? $0.lastActiveAt < $1.lastActiveAt : $0.lastActiveAt > $1.lastActiveAt }", "the archive takes the youngest first"),
    ("tabs", STORE, ".max { $0.lastActiveAt < $1.lastActiveAt }", ".max { @ ? $0.lastActiveAt < $1.lastActiveAt : $0.lastActiveAt > $1.lastActiveAt }", "deleteProfile shows the oldest tab"),
    ("tabs", STORE, "?? min(closed.index, list.count)", "?? (@ ? min(closed.index, list.count) : list.count)", "reopenClosed ignores the place"),
    ("tabs", STORE, "by: { !$0.wasFocused && $1.wasFocused }", "by: { @ ? !$0.wasFocused && $1.wasFocused : $0.wasFocused && !$1.wasFocused }", "reopenClosed shows the focused tab first"),
    ("tabs", STORE, "if let next = list[start...].first(where: fits)", "if @, let next = list[start...].first(where: fits)", "a closed tab is followed by the one before it"),
    ("tabs", STORE, "fallbackWindow.flatMap", "(@ ? fallbackWindow : nil).flatMap", "reopenClosed ignores the fallback window"),
    ("tabs", STORE, "?? opener.flatMap { windowOfTab[$0] }", "?? (@ ? opener : nil).flatMap { windowOfTab[$0] }", "open ignores the opener's window"),
    ("tabs", STORE, "title: title, openerID: openerEntry?.id", "title: @ ? title : nil, openerID: openerEntry?.id", "open ignores the title"),
    ("tabs", STORE, "title: archived.title", "title: @ ? archived.title : nil", "restoreArchived loses the title"),
    ("tabs", STORE, "createdAt: archived.createdAt", "createdAt: @ ? archived.createdAt : now()", "restoreArchived makes the tab anew"),
    ("tabs", STORE, "lastActiveAt: now(), thumbnail: archived.thumbnail", "lastActiveAt: @ ? now() : archived.lastActiveAt, thumbnail: archived.thumbnail", "restoreArchived keeps the last time"),
    ("tabs", STORE, "thumbnail: archived.thumbnail", "thumbnail: @ ? archived.thumbnail : nil", "restoreArchived loses the picture"),
    ("tabs", STORE, "id.flatMap { tabs[$0]?.isPrivate == false ? $0 : nil }", "id.flatMap { tabs[$0]?.isPrivate == false || !@ ? $0 : nil }", "a private pane is saved"),
    ("tabs", STORE, "tabs: windows.flatMap(\\.tabIDs)", "tabs: (@ ? windows.flatMap(\\.tabIDs) : windows.flatMap { $0.tabIDs + $0.privateTabIDs })", "private tabs are saved"),
    ("tabs", STORE, "recentlyClosed: recentlyClosed,", "recentlyClosed: @ ? recentlyClosed : [],", "closed tabs are not saved"),
    ("tabs", STORE, "focusedPane: window.focusedPane, profileID: window.profileID,", "focusedPane: @ ? window.focusedPane : 0, profileID: window.profileID,", "the focused pane is not saved"),
    ("tabs", STORE, "ClosedTabBatch(closedAt: now(),", "ClosedTabBatch(closedAt: @ ? now() : .distantPast,", "a closed batch has no time"),
    ("tabs", STORE, "pane: split != nil ? nil :", "pane: split != nil && @ ? nil :", "a closed half remembers its pane"),
    ("tabs", STORE, "unannouncedArchived.removeValue(forKey: profile) ?? 0", "(@ ? unannouncedArchived.removeValue(forKey: profile) : unannouncedArchived[profile]) ?? 0", "the archive notice comes again"),
    ("tabs", STORE, "focused: split.focused, in: window, show: false, id: split.id", "focused: @ ? split.focused : 0, in: window, show: false, id: split.id", "adoptPrivateTabs ignores the focused half"),
    ("tabs", STORE, "in: home ?? window", "in: @ ? home ?? window : window", "adoptPrivateTabs ignores the homes"),
    ("tabs", STORE, "createdAt: date, lastActiveAt: date)", "createdAt: date, lastActiveAt: @ ? date : date - 9)", "the empty half of an old session is older"),
    ("tabs", STORE, "persistence?.enqueue(.unarchive([entry.id]))", "persistence?.enqueue(@ ? .unarchive([entry.id]) : .unarchive([]))", "restoreArchived names no tab"),
    ("tabs", "Settings.swift", "now.timeIntervalSince(lastActive) >= interval", "(@ ? now.timeIntervalSince(lastActive) >= interval : now.timeIntervalSince(lastActive) > interval)", "a tab is due only after its time"),
    ("tabs", "Settings.swift", "case .oneWeek: 7 * 24 * 3600", "case .oneWeek: @ ? 7 * 24 * 3600 : 6 * 24 * 3600", "a week has six days"),
    ("tabs", "Profile.swift", "joined.prefix(FixedChoices.profileNameLimit)", "joined.prefix(@ ? FixedChoices.profileNameLimit : 25)", "a profile name may be longer"),
    ("tabs", "Profile.swift", "$0.isWhitespace || $0.isNewline", "$0 == \" \" || !@ && false || @ && ($0.isWhitespace || $0.isNewline)", "only spaces are taken out of a profile name"),
    ("control", "ControlRules.swift", "{ self != .hidden }", "{ @ ? self != .hidden : self == .shown }", "a dimmed control is not visible"),
    ("control", "ControlRules.swift", "{ self == .shown }", "{ @ ? self == .shown : self != .hidden }", "a dimmed control is enabled"),
    ("control", "ControlRules.swift", "dims && self == .hidden", "(dims || !@) && self == .hidden", "dimmingInsteadOfHiding ignores its argument"),
    ("control", "ControlRules+Messages.swift", "self.count = max(0, count)", "self.count = @ ? max(0, count) : count", "a count below zero stays"),
]


def package(root, tree, broken):
    """The package with all breaks in it. A file that did not change is not written, so it is not compiled again."""
    place = root / overlay.EXPORTS / "mutants/package"
    wanted = {"Package.swift": PACKAGE, "Sources/BrowserCore/Mutant.swift": SWITCH, "Tests/BrowserCoreTests/PlainContractMutants.swift": RUNNER}
    for path in (tree / CORE).rglob("*"):
        if path.is_file():
            name = str(path.relative_to(tree / CORE))
            wanted["Sources/BrowserCore/" + name] = broken.get(name) or path.read_bytes()
    wanted["Tests/BrowserCoreTests/TabStoreFixtures.swift"] = (tree / FIXTURES).read_text()
    for name, path in overlay.sources(root, "BrowserCoreTests").items():
        if re.search(r"Tab(Script|Rules)|LaunchRules|ControlRules|Writer", name):
            wanted["Tests/BrowserCoreTests/" + name] = path.read_text()
    # The exporters look after themselves; with a break in, only the file they write counts, so a check of theirs stops nothing.
    writer = "Tests/BrowserCoreTests/PlainContractWriter.swift"
    wanted[writer] = wanted[writer].replace("if !holds { throw", "if !holds, Mutant.number < 0 { throw").replace("import Foundation\n", "import Foundation\n@testable import BrowserCore\n", 1)
    if "Mutant.number" not in wanted[writer]:
        raise overlay.Fault("the writer's check has another form")
    for path in list(place.rglob("*")) if place.is_dir() else []:
        if path.is_file() and ".build" not in path.parts and str(path.relative_to(place)) not in wanted:
            path.unlink()
    for name, data in wanted.items():
        data = data if isinstance(data, bytes) else data.encode()
        path = place / name
        if not path.is_file() or path.read_bytes() != data:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    return place


def attempt(place, kept, jobs, out, log):
    """Tries `jobs` in one process, and in another one after a break that ends it. Gives back what became of each."""
    results = {}
    build = ["-c", "release", "-Xswiftc", "-enable-testing"]
    while jobs:
        (out / "log").write_bytes(b"")
        with open(log, "ab") as said:
            job = keeper.Kept(["swift", "test", "--skip-build", "--ignore-lock", *build, "--filter", "PlainContractMutants"], place, said,
                              {"PLAIN_MUTANTS": ";".join(jobs), "PLAIN_MUTANTS_OUT": str(out), "PLAIN_CONTRACT_KEPT": str(kept), "PLAIN_MUTANTS_OWNER": str(os.getpid()), "PLAIN_MUTANTS_PATIENCE": str(PATIENCE)})
            try:
                size, since = -1, time.monotonic()
                while job.poll() is None:
                    time.sleep(0.2)
                    now = (out / "log").stat().st_size
                    if now != size:
                        size, since = now, time.monotonic()
                    elif time.monotonic() - since > PATIENCE + 10:      # a loop without an end, that did not end itself either
                        break
            finally:
                ended = job.stop()
            if ended == keeper.LEFT:
                raise overlay.Fault("some processes of a break would not end; %s" % log)
        lines = [line.split("\t") for line in (out / "log").read_text().split("\n") if line]
        if not lines:
            raise overlay.Fault("the tests did not start; %s" % log)
        for line in lines:
            results[line[0]] = (line[1], line[2]) if len(line) == 3 else ("ended the program or the time", "")
        jobs = [name for name in jobs if name not in results]
    return results


def trial(root, tree, broken, titles, equal, part, only):
    """Compiles the package, tries the breaks and says which of them no case sees."""
    from concurrent.futures import ThreadPoolExecutor
    place, folder = package(root, tree, broken), root / overlay.EXPORTS / "mutants"
    log = folder / "log"
    log.write_bytes(b"")
    overlay.execute("compile", ["swift", "build", "--build-tests", "-j", str(overlay.CORES), "-c", "release", "-Xswiftc", "-enable-testing"], place, log, {})
    # With no break the files are those of contract/ (or of the run that waits to go there): what is tried is what Kotlin gets.
    made, first = root / overlay.EXPORTS / "made/mac" / overlay.VECTORS, folder / "first"
    kept = made if (made / "browser/tab-rules.json").is_file() else root / overlay.VECTORS
    shutil.rmtree(str(first), ignore_errors=True)
    first.mkdir()
    whole = attempt(place, kept, ["%s:-1:none" % name for name in EXPORTERS], first, log)
    if {result[0] for result in whole.values()} != {"same"}:
        raise overlay.Fault("without a break the files are not those of %s: %s" % (kept, whole))
    jobs = list(titles)
    if part:
        jobs = jobs[int(part[1]) - 1::int(part[2])]
    if only:
        jobs = [name for name in jobs if titles[name] in only]
    def work(n):
        out = folder / ("out%d" % n)
        shutil.rmtree(str(out), ignore_errors=True)
        out.mkdir()
        return attempt(place, kept, jobs[n::AT_ONCE], out, log)
    results = {}
    with ThreadPoolExecutor(AT_ONCE) as pool:
        for some in pool.map(work, range(AT_ONCE)):
            results.update(some)
    same = [name for name in jobs if results[name][0] == "same"]
    for name in jobs:
        if results[name][0] not in ("same", "differs"):
            print("mutants: %s: %s: %s" % (titles[name], *results[name]))
    missed = [titles[name] for name in same if titles[name] not in equal]
    wrong = [titles[name] for name in jobs if titles[name] in equal and name not in same]
    counts = {kind: sum(result[0] == kind for result in results.values()) for kind in ("differs", "ended the program or the time", "stopped", "same")}
    print("mutants: %d breaks at %d places: %d change a file, %d end the program or never end, %d write no file, %d change nothing, of which %d are named as equal"
          % (len(jobs), len({name.split(":")[1] for name in jobs}), counts["differs"], counts["ended the program or the time"], counts["stopped"], len(same), len(same) - len(missed)))
    if missed or wrong:
        raise overlay.Fault("\n".join(["no case sees: " + title for title in missed] + ["is named as equal, and a case sees it: " + title for title in wrong]))


def main():
    import contract
    root, asked = Path(__file__).resolve().parents[2], sys.argv[1:]
    part = re.fullmatch(r"(\d+)/(\d+)", asked[0]) if asked else None
    only = asked[1:] if asked[:1] == ["only"] else None
    if only == [] or (only is None and (len(asked) > 1 or (asked and asked != ["list"] and not part))):
        print(__doc__, file=sys.stderr)
        return 2
    try:
        with contract.turn(root, alone=False):      # a sync waits: it would take the tree away
            pin = contract.read_lock(root)[0]
            tree = root / overlay.EXPORTS / pin
            if not tree.is_dir():
                raise overlay.Fault("no export of iOS %s: run scripts/contract-sync.sh first" % pin[:9])
            overlay.verify(root, tree, pin)
            every, broken = breaks(root, tree)
            titles = {"%s:%d:%s" % one[:3]: one[3] for one in every}
            if asked == ["list"]:
                print("\n".join(titles.values()))
                return 0
            unknown = sorted(set(only or []) - set(titles.values()))
            if unknown:
                raise overlay.Fault("no break has the title: %s" % "; ".join(unknown))
            equal = json.loads((root / KNOWN).read_text())["the same in behaviour"]
            lost = sorted(set(equal) - set(titles.values()))
            if lost:
                raise overlay.Fault("%s names breaks that do not exist: %s" % (KNOWN, "; ".join(lost)))
            overlay.alone([root / overlay.EXPORTS / "mutants/package"], lambda: trial(root, tree, broken, titles, equal, part, only))
    except (overlay.Fault, contract.Fault) as fault:
        print("mutants: %s" % str(fault).replace("\n", "\nmutants: "), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
