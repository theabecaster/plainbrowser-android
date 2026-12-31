#!/usr/bin/env python3
"""The signpost names of the iPhone app, and ours against them (docs/plan/01, 2.6).

    signposts.py write <iOS tree> <file>   the names in the pinned Swift, as JSON (scripts/contract-sync.sh runs it)
    signposts.py check [<repo root>]       the Kotlin `object Signposts` has the same names as contract/generated/signposts.json
"""
import sys

import kotlin
import source
import swift
from command import command, fault_list, read_json, write_json

OUTPUT = "contract/generated/signposts.json"
NOT_NAMES = {"subsystem", "category", "signposter", "visualSettle"}         # the lets of `enum Signposts` that are no signpost
NOT_SIGNPOSTS = {("BrowserCore/PublicSuffixRules.swift", "text")}
ONLY_OURS = {"tab.cover"}          # WebKit's page is there with its view; WebView's has to be waited for
CALLS = {"beginInterval", "endInterval", "emitEvent", "withIntervalSignpost"}


def write(tree, out):
    names, calls = {}, {}

    def add(name, constant, path, line, condition=None):
        if name in names:
            raise source.Fault(path, line, "%s: the name %s is taken by %s" % (constant, name, names[name]["constant"]))
        names[name] = {"constant": constant, "file": path}
        if condition:
            names[name]["only in"] = condition

    known = set()
    for member in swift.members(tree, "Signposts").values():
        if member.kind == "func" or (member.kind == "let" and member.name in NOT_NAMES):
            continue
        if member.kind != "let" or member.type != ("StaticString", []) or member.value[0] != "text" or not member.value[1]:
            raise source.Fault(member.path, member.line, "%s: not a signpost in the form `static let x: StaticString = \"name\"`, "
                               "and not one of the others this script knows" % member.name)
        add(member.value[1], member.name, member.path, member.line, member.condition)
        known.add((member.path, member.line))
    if not names:
        raise source.Fault(swift.SOURCES + "/*.swift", 0, "no signposts")

    # The same constants in another type (WriteFailures has one), and names written at a call, which have no constant.
    for path, text in swift.files(tree, "StaticString", *CALLS):
        tokens = source.swift(text, path).tokens
        for at, token in enumerate(tokens[:-5]):
            if token.text == "static" and [tokens[at + step].text for step in (1, 3, 4)] == ["let", ":", "StaticString"]:
                constant, value = tokens[at + 2].text, tokens[at + 6].value
                if (path, tokens[at + 1].line) in known or (path, constant) in NOT_SIGNPOSTS:
                    continue
                if not value:
                    raise source.Fault(path, token.line, "%s: a StaticString in a form this script does not know" % constant)
                add(value, constant, path, token.line)
            elif token.text in CALLS and tokens[at + 1].text == "(" and tokens[at + 2].kind == "string":
                if tokens[at + 2].value is None:
                    raise source.Fault(path, token.line, "a signpost whose name is code")
                calls[tokens[at + 2].value] = {"file": path}
    calls = {name: entry for name, entry in calls.items() if name not in names}
    write_json(out, {"count": len(names), "names": names, "names written at the call": calls})


def check(root):
    ios = read_json(root / OUTPUT)
    ours = kotlin.members(root, "Signposts")
    if ours is None:
        return "signposts: %d iOS names; no Kotlin `object Signposts` yet (step F5.1)" % ios["count"]
    faults, names = [], {}
    for member in ours.values():
        # `call` and the class's name, then one part without a label, which is a text.
        made = member.value if member.kind == "val" and member.value and member.value[:2] == ("call", ["Signpost"]) else None
        if not made or len(made[2]) != 1 or made[2][0][0] or made[2][0][1][0] != "text":
            raise source.Fault(member.path, member.line, "%s: a member of Signposts is `val x get() = Signpost(\"name\")`" % member.name)
        name = made[2][0][1][1]
        if name in names:
            faults.append("%s: %s and %s have this name" % (name, names[name], member.name))
        names[name] = member.name
    faults += ["%s: missing in the Kotlin Signposts" % name for name in sorted(set(ios["names"]) - set(names))]
    faults += ["%s: not a signpost of the iPhone app" % name
               for name in sorted(set(names) - set(ios["names"]) - set(ios["names written at the call"]) - ONLY_OURS)]
    fault_list("signposts", faults)
    return "signposts: %d names, the same as the iPhone app, and %d of our own" % (len(ios["names"]), len(set(names) & ONLY_OURS))


if __name__ == "__main__":
    sys.exit(command(__doc__, write, check))
