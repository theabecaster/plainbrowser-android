#!/usr/bin/env python3
"""The UI tests of the iPhone app, and ours against them (docs/plan/01, 2.10).

    ui-tests.py write <iOS tree> <file>   every UI test of the pinned Swift with its plans, as JSON (scripts/contract-sync.sh runs it)
    ui-tests.py check [<repo root>]       our tests in uitests/ have the iOS names, and uitests/plans/*.txt hold what the iOS plans hold

A test is "capture" when it always skips without PLAIN_CAPTURE=1: by `try XCTSkipUnless(..)` at the top level of the test, of
its setUp, or of a helper that one of them calls there with `try`, and with no way out before it. Where that is not certain,
the script stops; it does not guess. The others are "behavior". How far the port is, is the parity table's job (step F1.5).
parity/ui-tests-overrides.json holds what differs on purpose:
    "Android only": {"Class/test": reason}
    "plans":        {plan: {"Class/test": reason}}, a test that is in one of the two plans and not in the other
"""
import re
import sys

import source
from command import command, fault_list, read_json, write_json
from swift import condition

OUTPUT = "contract/generated/ui-tests.json"
OVERRIDES = "parity/ui-tests-overrides.json"
FOLDER, HOSTED = "PlainUITests", "PlainTests"
ATTRIBUTES = {"MainActor", "discardableResult", "objc"}
HIDDEN = {"private", "fileprivate", "static", "class"}
WORDS = HIDDEN | {"public", "internal", "override", "final", "nonisolated", "open"}
SETUPS = {"setUp", "setUpWithError"}


class Type:
    """A type of the test target: its supertypes and the functions of its body and its extensions."""
    def __init__(self):
        self.line, self.path, self.supers, self.functions, self.kind = 0, None, [], {}, None


def write(tree, out):
    types = {}
    for path in swift_files(tree):
        cursor = source.swift((tree / path).read_text(), path)
        read_types(cursor, types)
        known = {id(token) for type_ in types.values() for function in type_.functions.values() for token in function["body"]}
        for token in asks(cursor.tokens):
            if id(token) not in known:
                cursor.fault("PLAIN_CAPTURE outside a function of a type: this script does not know what it decides", token)
    tests = {}
    for name, type_ in types.items():
        chain = parents(name, types)
        if chain is None:
            for function in type_.functions.values():
                if is_test(function):
                    raise source.Fault(function["path"], function["line"], "%s.%s: a test outside a test class" % (name, function["name"]))
            continue
        functions = {}
        for parent in reversed(chain):
            functions.update(types[parent].functions)
        # A helper may come from a protocol of the class, or from an extension of XCTestCase itself.
        lent = [types[one].functions for parent in chain for one in types[parent].supers if one in types and one not in chain]
        gated = gates({**{key: function for part in lent for key, function in part.items()}, **functions})
        for key, function in functions.items():
            if not is_test(function):
                continue
            entry = tests["%s/%s" % (name, function["name"])] = {
                "file": short(type_.path), "kind": "capture" if key in gated or SETUPS & {one.split("(")[0] for one in gated} else "behavior", "plans": []}
            if function["condition"]:
                entry["only in"] = function["condition"]
    if not tests:
        raise source.Fault(FOLDER + "/*.swift", 0, "no tests")
    hosted = read_plans(tree, tests)
    write_json(out, {"count": len(tests), "tests": tests, "plans with the hosted tests": hosted})


def short(path):
    return path[len(FOLDER) + 1:] if path.startswith(FOLDER + "/") else path


def swift_files(tree):
    """The files of the target as project.yml has them."""
    lines = (tree / "project.yml").read_text().splitlines()
    try:
        start = lines.index("  %s:" % FOLDER)
        first = lines.index("    sources:", start) + 1
    except ValueError:
        raise source.Fault("project.yml", 0, "no sources of %s in the form this script knows" % FOLDER)
    found, seen = [], False
    for number, line in enumerate(lines[first:], first + 1):
        word = line.strip()
        if len(line) - len(line.lstrip()) <= 4 and word:
            break
        entry = re.fullmatch(r"- path: (\S+)", word)
        if not word or word.startswith("#") or word in ("excludes:", '- "*.xctestplan"', "- Info.plist"):
            continue
        if entry and entry[1] == FOLDER:
            seen = True
            found += sorted(path.relative_to(tree).as_posix() for path in (tree / FOLDER).rglob("*.swift"))
        elif entry and entry[1].endswith(".swift"):
            found.append(entry[1])
        elif not (entry and entry[1].endswith(".xcstrings")):
            raise source.Fault("project.yml", number, "%s: not known as a source of %s" % (word, FOLDER))
    if not seen:
        raise source.Fault("project.yml", first, "%s has no folder of tests" % FOLDER)
    return found


def read_types(cursor, types):
    conditions = []
    while cursor.now.kind != "end":
        if cursor.here("#") and cursor.ahead().text in ("if", "else", "elseif", "endif"):
            condition(cursor, conditions)
            continue
        if cursor.here("@") and cursor.ahead().text == "Test":
            cursor.fault("a test of Swift Testing")
        kind = cursor.now
        if not (cursor.here("class", "struct", "enum", "actor", "protocol", "extension") and cursor.ahead().kind == "name"):
            if cursor.here("func") and cursor.ahead().text.startswith("test"):
                cursor.fault("a test outside a class")
            cursor.block() if cursor.here("{") else cursor.take()
            continue
        cursor.take()
        name = cursor.name()
        while cursor.skip("."):
            name += "." + cursor.name()
        head = [token.text for token in cursor.until_block()]
        end = source.Token("end", "", 0, True, 0)
        type_ = types.setdefault(name, Type())
        if kind.text != "extension":
            # Private types of two files may share a name, but not when one of them is a class of tests.
            if type_.path and (kind.text == "class" or type_.supers):
                if "XCTestCase" in head + type_.supers:
                    cursor.fault("a second class %s, after the one in %s" % (name, type_.path), kind)
            type_.path, type_.line, type_.kind = cursor.path, kind.line, kind.text
            type_.supers = type_.supers + [part for part in head if part not in (":", ",")]
        if "else" in conditions:
            cursor.fault("a type after #else", kind)
        if "XCTestCase" in head and "<" in head:
            cursor.fault("a generic class of tests", kind)
        read_functions(source.Cursor(cursor.block() + [end], cursor.path), name, type_, conditions)


def read_functions(cursor, owner, type_, around):
    start, conditions = 0, list(around)
    while cursor.now.kind != "end":
        token = cursor.now
        if cursor.here("#") and cursor.ahead().text in ("if", "else", "elseif", "endif"):
            condition(cursor, conditions)
            continue
        if cursor.here("@") and cursor.ahead().text == "Test":
            cursor.fault("a test of Swift Testing")
        if cursor.here("class", "struct", "enum", "actor") and cursor.ahead().kind == "name" and cursor.ahead().text not in ("func", "var", "let"):
            cursor.take()
            if any(part.text == "XCTestCase" for part in cursor.until_block()):
                cursor.fault("a class of tests inside %s" % owner, token)
            cursor.block()
            start = cursor.at
            continue
        if not cursor.here("func"):
            if cursor.here("{", "(", "["):
                cursor.block()
            else:
                cursor.take()
            continue
        before = cursor.at
        while before > 0 and (cursor.tokens[before - 1].text in WORDS or (
                before > 1 and cursor.tokens[before - 1].text in ATTRIBUTES and cursor.tokens[before - 2].text == "@")):
            before -= 1 if cursor.tokens[before - 1].text in WORDS else 2
        words = {part.text for part in cursor.tokens[max(before, start):cursor.at]}
        cursor.take()
        if cursor.now.kind != "name":
            cursor.take()                               # an operator
            continue
        name = cursor.name()
        generic = cursor.here("<")
        while not cursor.here("("):
            cursor.take()
        inside = cursor.block()
        head = []
        while not cursor.here("{") and not (cursor.now.first and not cursor.here("async", "throws", "->", "where")):
            first = cursor.at
            cursor.block() if cursor.here("(", "[") else cursor.take()
            head += [part.text for part in cursor.tokens[first:cursor.at]]
        body = cursor.block() if cursor.here("{") else []
        function = {"name": name, "path": cursor.path, "line": token.line, "body": body, "empty": not inside,
                    "returns": "->" in head and "".join(head[head.index("->") + 1:]) not in ("Void", "()", "Swift.Void"), "condition": " && ".join(conditions),
                    "hidden": bool(words & HIDDEN) or generic}
        key = "%s(%s)" % (name, " ".join(part.text for part in inside))
        if key in type_.functions and (is_test(function) or name in SETUPS or asks(body) or asks(type_.functions[key]["body"])):
            cursor.fault("%s has %s twice" % (owner, name), token)
        if name.startswith("test") and function["empty"] and function["returns"] and type_.kind == "class":
            cursor.fault("%s.%s: a test that returns a value; XCTest would not run it" % (owner, name), token)
        if is_test(function) and function["hidden"]:
            cursor.fault("%s.%s: a test that XCTest would not find" % (owner, name), token)
        if is_test(function) and "else" in conditions:
            cursor.fault("%s.%s: a test after #else" % (owner, name), token)
        type_.functions[key] = function


def is_test(function):
    """XCTest runs a method whose name begins with test, that takes nothing and returns nothing."""
    return function["name"].startswith("test") and function["empty"] and not function["returns"]


def parents(name, types):
    """The class, when it is a class of tests; else None. A class of tests with a parent of its own is not known: whose setUp
    and whose helpers run would need Swift's rules."""
    type_ = types[name]
    if "XCTestCase" in type_.supers and type_.kind == "class":
        return [name]
    for parent in type_.supers:
        if type_.kind == "class" and parent in types and types[parent].kind == "class" and parents(parent, types):
            raise source.Fault(type_.path, type_.line, "%s: a class of tests whose parent is another one" % name)
    return None


def asks(body):
    return [token for token in body if token.value == "PLAIN_CAPTURE"]


def gates(functions):
    """The functions that always skip without PLAIN_CAPTURE: by themselves, or by one that they always call."""
    for function in functions.values():
        known_forms(function)
    found, unclear = set(), {}
    while True:
        names = {functions[key]["name"] for key in found}
        more = set()
        for key, function in functions.items():
            if key not in found:
                sure, unclear[key] = certain(function, names)
                more |= {key} if sure else set()
        if not more:
            break
        found |= more
    for key, function in functions.items():
        if key not in found and unclear[key]:
            raise source.Fault(function["path"], unclear[key].line, "%s: whether this skips without PLAIN_CAPTURE is not certain" % function["name"])
    for function in functions.values():
        for call in called(function["body"], names):
            strange = [key for key in functions if functions[key]["name"] == call.text and key not in found]
            if strange:
                raise source.Fault(function["path"], call.line, "%s has a form that skips without PLAIN_CAPTURE and one that does not" % call.text)
    return found


CONDITION = r'(ProcessInfo\.processInfo\.)?\w*[eE]nvironment\["PLAIN_CAPTURE"\]=="1"'
WAYS_OUT = {"return", "throw"}


def known_forms(function):
    """Every PLAIN_CAPTURE in the body is in one of three forms: the skip; `if .. == "1" { }` around more pictures, with no way
    out and no else; and in a helper `guard .. == "1" else { return }`, which leaves out the helper's own work."""
    body = function["body"]
    for token in asks(body):
        at = next(place for place, one in enumerate(body) if one is token)
        start = at
        while start and body[start].text not in ("if", "guard", "XCTSkipUnless", ";", "{", "}"):
            start -= 1
        cursor = source.Cursor(body[start + 1:] + [source.Token("end", "", token.line, True, 0)], function["path"])
        word, good = body[start].text, False
        if word == "XCTSkipUnless" and cursor.here("("):
            inside = cursor.block()
            comma = next((place for place, part in enumerate(inside) if part.text == "," and part.kind == "op"), len(inside))
            good = matches(inside[:comma])
        elif word == "if":
            good = matches(cursor.until_block())
            inside = {part.text for part in cursor.block()}
            good = good and not inside & WAYS_OUT and not any(text.startswith("XCTSkip") for text in inside) and not cursor.here("else")
        elif word == "guard":
            head = cursor.until_block()
            good = matches(head[:-1]) and head[-1].text == "else" and [part.text for part in cursor.block()] == ["return"]
            good = good and not is_test(function) and function["name"] not in SETUPS
        if not good:
            raise source.Fault(function["path"], token.line, "%s: PLAIN_CAPTURE in a form this script does not know" % function["name"])


def matches(tokens):
    return bool(re.fullmatch(CONDITION, "".join(token.text for token in tokens)))


def called(body, names):
    """The calls of these functions of the class itself: ready(..), self.ready(..)."""
    for at, token in enumerate(body[:-1]):
        if token.kind == "name" and token.text in names and body[at + 1].text in ("(", "{"):
            if not at or body[at - 1].text not in (".", "func") or (at > 1 and body[at - 2].text == "self" and body[at - 1].text == "."):
                yield token


def certain(function, names):
    """(whether this function always skips without PLAIN_CAPTURE, the first token that might skip but not for certain)"""
    body, unclear, depth, out = function["body"], None, 0, False
    compiled = 0                                        # how many #if are open: what is in one is not in every build
    gates_here = set()
    for token in asks(body):
        at = next(place for place, one in enumerate(body) if one is token)
        while at and body[at].text not in ("if", "guard", "XCTSkipUnless"):
            at -= 1
        if body[at].text == "XCTSkipUnless":
            gates_here.add(id(body[at]))
    calls = {id(token) for token in called(body, names)}
    for at, token in enumerate(body):
        if token.kind == "op":
            depth += (token.text in source.OPEN) - (token.text in source.OPEN.values())
        if token.text == "#" and token.kind == "op":
            compiled += (body[at + 1].text == "if") - (body[at + 1].text == "endif")
        if id(token) in gates_here or id(token) in calls:
            if not out and not depth and not compiled and begins(body, at, id(token) in calls):
                return True, None
            unclear = unclear or token
        # A skip before it is no way out: the test does not run then either.
        out = out or (token.text in WAYS_OUT and not (token.text == "throw" and body[at + 1].text == "XCTSkip"))
    return False, unclear


def begins(body, at, call):
    """Whether `try <this>` begins a statement, or is all that a statement gives to a name."""
    at -= 2 if call and at > 1 and body[at - 1].text == "." else 0
    at -= 1
    while at > 0 and body[at].text == "await":
        at -= 1
    if at < 0 or body[at].text != "try":
        return False
    if not at or body[at].first or body[at - 1].text == ";":
        return True
    start = at
    while start and not body[start].first and body[start - 1].text != ";":
        start -= 1
    texts = [token.text for token in body[start:at]]
    if call and texts[-1] == "return":
        return len(texts) == 1
    return call and texts[-1] == "=" and (texts[0] in ("let", "var", "_") or bool(re.fullmatch(r"\w+(\.\w+)*=", "".join(texts))))


def read_plans(tree, tests):
    """Writes each test's plans into it. Returns the plans that run the hosted unit tests too."""
    hosted = []
    classes = {test.split("/")[0] for test in tests}
    plans = sorted((tree / FOLDER).glob("*.xctestplan"))
    if not plans:
        raise source.Fault(FOLDER + "/*.xctestplan", 0, "no test plans")
    for path in plans:
        content = read_json(path)
        for target in content.get("testTargets", []):
            name = target.get("target", {}).get("name")
            strange = set(target) - {"target", "selectedTests", "skippedTests"}
            if strange or name not in (FOLDER, HOSTED) or len(target) > 2 or (name == HOSTED and len(target) > 1):
                raise source.Fault(path.name, 0, "a test target in a form this script does not know: %s" % (sorted(strange) or name))
            if name == HOSTED:
                hosted.append(path.stem)
                continue
            named = set()
            for entry in target.get("selectedTests", target.get("skippedTests", [])):
                part = re.fullmatch(r"(\w+)(?:/(\w+)\(\))?", entry)
                if not part or (part[1] not in classes if not part[2] else "%s/%s" % part.groups() not in tests):
                    raise source.Fault(path.name, 0, "%s is no test of %s" % (entry, FOLDER))
                named |= {test for test in tests if test.split("/")[0] == part[1] and part[2] in (None, test.split("/")[1])}
            for test in (set(tests) - named if "skippedTests" in target or len(target) == 1 else named):
                tests[test]["plans"].append(path.stem)
    return hosted


def check(root):
    ios = read_json(root / OUTPUT)
    overrides = read_json(root / OVERRIDES, {"Android only": {}, "plans": {}})
    if sorted(overrides) != ["Android only", "plans"]:
        raise source.Fault(OVERRIDES, 0, "it has the parts Android only and plans")
    folder = root / "uitests"
    if not folder.is_dir():
        return "UI tests: %d iOS tests; no uitests/ yet (step F4.2)" % ios["count"]
    own, tests, faults = overrides["Android only"], ios["tests"], []
    ours = {}
    for path in sorted(folder.rglob("*.kt")):
        if "build" not in path.relative_to(root).parts:
            for name, place in kotlin_tests(path.read_text(), path.relative_to(root).as_posix()).items():
                if name in ours:
                    raise source.Fault(place.split(":")[0], int(place.split(":")[1]), "%s is in %s too" % (name, ours[name]))
                ours[name] = place
    faults += ["%s: %s: no iOS test has this name; keep the iOS name, or give %s a reason" % (name, place, OVERRIDES)
               for name, place in ours.items() if name not in tests and not str(own.get(name, "")).strip()]
    faults += ["%s: %s names it, but we have no such test, or iOS has it too" % (name, OVERRIDES) for name in own if name not in ours or name in tests]
    plans = {plan for test in tests.values() for plan in test["plans"]}
    for plan in sorted(plans):
        mine = [name for name in ours if name in tests and plan in tests[name]["plans"]]
        if mine and not (folder / "plans" / (plan + ".txt")).is_file():
            faults.append("uitests/plans/%s.txt is missing; %s and %d more of our tests belong in it" % (plan, mine[0], len(mine) - 1))
    for path in sorted((folder / "plans").glob("*.txt")):
        if path.stem not in plans:
            faults.append("%s: no iOS plan has this name" % path.name)
            continue
        allowed, listed = overrides["plans"].get(path.stem, {}), set()
        for line in path.read_text().splitlines():
            entry = line.strip()
            if not entry or entry.startswith("#"):
                continue
            named = {test for test in [*tests, *own] if entry in (test, test.split("/")[0])}
            if not named:
                faults.append("%s: %s is no test" % (path.name, entry))
            listed |= named
        for test in sorted(tests):
            wanted = path.stem in tests[test]["plans"]
            if str(allowed.get(test, "")).strip() or (test in listed) == wanted or (wanted and test not in ours):
                continue
            faults.append("%s: %s is %s the iOS plan" % (path.name, test, "missing here and in" if wanted else "here, but not in"))
    fault_list("UI tests", faults)
    return "UI tests: %d of %d iOS tests have a Kotlin test, and %d are Android's own" % (len(set(ours) & set(tests)), ios["count"], len(own))


TESTS = {"Test", "org.junit.Test", "kotlin.test.Test"}
MODIFIERS = {"public", "private", "protected", "internal", "abstract", "open", "override", "final", "sealed", "suspend", "inline",
             "operator", "infix", "tailrec", "external", "lateinit", "const", "data", "enum", "value", "annotation", "inner", "companion"}
OFF = {"Ignore", "Disabled"}                                    # by its last name, whatever package it is from


def kotlin_tests(text, path):
    """Class/test -> file:line, for each @Test that runs: a public function of a class at the top of the file. A test with
    @Ignore, or in a class with it, does not count."""
    cursor, found = source.kotlin(text, path), {}
    marks, words = [], set()
    while cursor.now.kind != "end":
        token = cursor.now
        if cursor.here("import"):
            names = "".join(part.text for part in cursor.statement()[1:])
            if re.search(r"\b(Test|Ignore|Disabled)as", names) or (re.search(r"\.Test$", names) and names not in TESTS):
                cursor.fault("an import of Test or Ignore in a form this script does not know", token)
        elif cursor.here("@"):
            marks.append(annotation(cursor))
        elif cursor.here("class") and cursor.ahead().kind == "name":
            cursor.take()
            name = cursor.name()
            while not cursor.here("{") and cursor.now.kind != "end" and not (
                    cursor.now.first and not cursor.here(":", ",", "(") and cursor.tokens[cursor.at - 1].text not in (":", ",")):
                cursor.block() if cursor.here("(") else cursor.take()
            if cursor.here("{"):
                inside = source.Cursor(cursor.block() + [source.Token("end", "", token.line, True, 0)], path)
                tests = class_tests(inside)
                if tests and (words - {"public", "internal", "final"} or "Test" in marks):
                    cursor.fault("a class of tests in a form this script does not know", token)
                if "Ignore" not in marks:
                    found.update({"%s/%s" % (name, test): "%s:%d" % (path, line) for test, line in tests.items()})
            marks, words = [], set()
        else:
            if "Test" in marks:
                cursor.fault("a @Test in a form this script does not know", token)
            if cursor.here("{", "("):
                no_tests(cursor.block(), path)
                marks, words = [], set()
            else:
                if token.text in MODIFIERS:
                    words.add(token.text)
                else:
                    marks, words = [], set()
                cursor.take()
    return found


def annotation(cursor):
    """Steps over an annotation: "Test", "Ignore", or None for another one."""
    line = cursor.take()
    if cursor.here("["):
        names, form = {part.text for part in cursor.block()}, "[]"
    else:
        name, form = cursor.name(), ""
        while cursor.here(".", ":") and not cursor.now.first and cursor.ahead().kind == "name":
            form += cursor.take().text
            name += "." + cursor.name()
        if cursor.here("<"):
            cursor.fault("an annotation in a form this script does not know", line)
        if cursor.here("("):                            # its arguments, wherever they begin
            cursor.block()
        names = {name.split(".")[-1]}
    if not names & ({"Test"} | OFF):
        return None
    if ":" in form or form == "[]" or ("Test" in names and name not in TESTS):
        cursor.fault("a @Test or @Ignore in a form this script does not know", line)
    return "Test" if "Test" in names else "Ignore"


def class_tests(cursor):
    """The tests of one class body: name -> line."""
    found, marks, words = {}, [], set()
    while cursor.now.kind != "end":
        token = cursor.now
        if cursor.here("@"):
            marks.append(annotation(cursor))
            continue
        if cursor.here("fun") and "Test" in marks:
            cursor.take()
            if cursor.now.kind != "name" or cursor.ahead().text != "(" or words - {"public", "final"}:
                cursor.fault("a @Test in a form this script does not know", token)
            name = cursor.name()
            if cursor.block() or name in found:
                cursor.fault("%s: a @Test that takes something, or the second one with this name" % name, token)
            found[name] = None if "Ignore" in marks else token.line
            marks, words = [], set()
            continue
        if token.text in MODIFIERS:
            words.add(cursor.take().text)
            continue
        if "Test" in marks:
            cursor.fault("a @Test in a form this script does not know", token)
        marks, words = [], set()
        if cursor.here("{", "("):
            no_tests(cursor.block(), cursor.path)
        else:
            cursor.take()
    if "Test" in marks:
        cursor.fault("a @Test with no function")
    return {name: line for name, line in found.items() if line}


def no_tests(tokens, path):
    """Fails on a @Test inside something that is no class at the top of the file: JUnit finds it under another name."""
    cursor = source.Cursor(tokens + [source.Token("end", "", tokens[-1].line if tokens else 0, True, 0)], path)
    while cursor.now.kind != "end":
        token = cursor.now
        if cursor.here("@") and cursor.ahead().text != "[" and cursor.ahead().kind != "name":
            cursor.take()
        elif cursor.here("@"):
            if annotation(cursor) == "Test":
                cursor.fault("a @Test inside another declaration", token)
        else:
            cursor.take()


if __name__ == "__main__":
    sys.exit(command(__doc__, write, check))
