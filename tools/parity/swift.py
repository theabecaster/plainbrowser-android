"""Finds what an enum of constants and its extensions declare in the iOS sources, and works out the values.

Only the forms those files use are known. Any other form is a Fault, never a guess and never left out: a value that is missing
here would be missing on Android without anyone noticing. A new form is added here with a test.
"""
import hashlib
import re
from collections import namedtuple
from pathlib import Path

import source
from source import Fault

SOURCES = "Packages/PlainKit/Sources"
FOLDERS = [SOURCES, "Plain", "PlainWidgets", "PlainNotifications", "PlainShare"]
TYPES = ("enum", "extension", "struct", "class", "actor", "protocol")
ACCESS = {"public", "package", "internal", "private", "fileprivate", "nonisolated"}
FLOATS = {"Double", "TimeInterval", "CGFloat", "Float"}
SIGNED, UNSIGNED = (lambda bits: (-1 << bits - 1, (1 << bits - 1) - 1)), (lambda bits: (0, (1 << bits) - 1))
INTS = {"Int": SIGNED(64), "Int32": SIGNED(32), "Int64": SIGNED(64),
        "UInt8": UNSIGNED(8), "UInt16": UNSIGNED(16), "UInt32": UNSIGNED(32), "UInt64": UNSIGNED(64)}
NUMBERS = FLOATS | set(INTS)
SECONDS = {"seconds": 1, "milliseconds": 1000, "microseconds": 1000000}

# kind: let, var, func, or the kind of a type inside. value: the tree of its expression (a let only). tokens: a declaration that
# is code and not a value. condition: the text after #if around it.
Member = namedtuple("Member", "name kind type value tokens condition line path")


def files(tree, *words):
    """The Swift files under the app's sources that hold one of these names: (short path, text)."""
    for folder in FOLDERS:
        for path in sorted(Path(tree, folder).rglob("*.swift")):
            text = path.read_text()
            if source.holds(text, *words):
                name = path.relative_to(tree).as_posix()
                yield name[len(SOURCES) + 1:] if name.startswith(SOURCES + "/") else name, text


def members(tree, wanted):
    """Every member of `enum <wanted>` and of its extensions, wherever they are: declarations are found, not file names."""
    found, enums = [], []
    for path, text in files(tree, wanted):
        cursor = source.swift(text, path)
        depth, conditions = 0, []
        while cursor.now.kind != "end":
            if cursor.here("#"):
                condition(cursor, conditions)
            elif cursor.here("typealias"):
                line = cursor.take()
                if any(token.text.strip("`") == wanted for token in cursor.statement()):
                    cursor.fault("another name for %s: an extension could hide behind it" % wanted, line)
            elif cursor.here(*TYPES) and cursor.ahead().kind == "name" and not (cursor.at and cursor.tokens[cursor.at - 1].text == "."):
                kind = cursor.take()
                names = [cursor.name()]
                while cursor.skip("."):
                    names.append(cursor.name())
                if wanted not in names:
                    continue
                if names != [wanted] or kind.text not in ("enum", "extension") or not cursor.here("{") or depth or "else" in conditions:
                    cursor.fault("%s %s in a form this script does not know" % (kind.text, ".".join(names)), kind)
                if kind.text == "enum":
                    enums.append(path)
                    if len(enums) > 1:
                        cursor.fault("a second enum %s, after the one in %s" % (wanted, enums[0]), kind)
                inside = cursor.block()
                end = source.Token("end", "", cursor.tokens[cursor.at - 1].line, True, 0)
                found += body(source.Cursor(inside + [end], path), list(conditions))
            else:
                depth += cursor.here("{") - cursor.here("}")
                cursor.take()
        if depth or conditions:
            cursor.fault("a bracket or an #if is still open")
    if not enums:
        raise Fault("%s/*.swift" % SOURCES, 0, "no enum %s" % wanted)
    names = {}
    for member in found:
        if member.name in names:
            raise Fault(member.path, member.line, "%s is declared in %s too" % (member.name, names[member.name].path))
        names[member.name] = member
    return names


def condition(cursor, conditions):
    """Steps over a # line. After #else a condition reads "else": what is declared there is not known."""
    cursor.take()
    word = cursor.now.text
    if word not in ("if", "endif", "else", "elseif"):
        return
    cursor.take()
    if word == "if":
        text = []
        while not cursor.now.first:
            text.append(cursor.take().text)
        conditions.append("".join(text))
    elif not conditions:
        cursor.fault("#%s without its #if" % word)
    elif word == "endif":
        conditions.pop()
    else:
        while not cursor.now.first:
            cursor.take()
        conditions[-1] = "else"


def body(cursor, conditions):
    found, outside = [], len(conditions)
    while cursor.now.kind != "end":
        start = cursor.at
        if cursor.here("#"):
            condition(cursor, conditions)
            if len(conditions) < outside or "else" in conditions or cursor.at == start + 1:
                cursor.fault("a # that this script does not know")
            continue
        line, words = cursor.now.line, set()
        while cursor.here("static", *ACCESS):
            words.add(cursor.take().text)
        kind = cursor.take()
        about = " && ".join(conditions) or None
        if kind.text == "let" and "static" in words:
            name = cursor.name()
            type_ = parse_type(cursor) if cursor.skip(":") else None
            cursor.expect("=")
            value = expression(cursor)
            if not (cursor.now.first or cursor.skip(";")):
                cursor.fault("%s: %r is not known in a value" % (name, cursor.now))
            found.append(Member(name, "let", type_, value, None, about, line, cursor.path))
            continue
        if kind.text == "var" and "static" in words:
            name = cursor.name()
            cursor.expect(":")
            type_ = parse_type(cursor)
            if not cursor.here("{"):
                cursor.fault("%s: a var that is not computed" % name)
            cursor.block()
        elif kind.text == "func" and "static" in words:
            name = cursor.name()
            if cursor.skip("<"):
                while not cursor.skip(">"):
                    cursor.take()
            if not cursor.here("("):
                cursor.fault("%s: a function in a form this script does not know" % name)
            name, type_ = "%s(%s)" % (name, labels(cursor.block())), None
            cursor.until_block()
            cursor.block()
        elif kind.text in ("enum", "struct") and "static" not in words:
            name, type_ = cursor.name(), None
            cursor.until_block()
            cursor.block()
        else:
            cursor.fault("%r begins a declaration in a form this script does not know" % kind, kind)
        found.append(Member(name, kind.text, type_, None, cursor.tokens[start:cursor.at], about, line, cursor.path))
    if len(conditions) != outside:
        cursor.fault("an #if is still open")
    return found


def labels(tokens):
    """a(_ x: Int, for y: Int = f(1)) -> "_:for:"."""
    text, depth, begins = "", 0, True
    for token in tokens:
        if depth == 0 and begins:
            text, begins = text + token.text + ":", False
        if token.kind == "op":
            depth += (token.text in "([{<") - (token.text in ")]}>")
            begins = depth == 0 and token.text == ","
    return text


def fingerprint(tokens):
    """The hash of code without its comments and its layout."""
    return hashlib.sha256("\0".join(token.text for token in tokens).encode()).hexdigest()


# MARK: Types. ("Set", [("String", [])]), ("[]", [T]), ("[:]", [K, V]), ("?", [T]), ("()", [("label", T)...])

def parse_type(cursor):
    if cursor.skip("("):
        parts = []
        while not cursor.skip(")"):
            label = cursor.name() if cursor.ahead().text == ":" else None
            if label:
                cursor.expect(":")
            parts.append((label, parse_type(cursor)))
            if not cursor.here(")"):
                cursor.expect(",")
        found = ("()", parts)
    elif cursor.skip("["):
        first = parse_type(cursor)
        found = ("[:]", [first, parse_type(cursor)]) if cursor.skip(":") else ("[]", [first])
        cursor.expect("]")
    else:
        name, inside = cursor.name(), []
        while cursor.skip("."):
            name += "." + cursor.name()
        if cursor.skip("<"):
            inside.append(parse_type(cursor))
            cursor.expect(">")
        found = (name, inside)
    return ("?", [found]) if cursor.skip("?") else found


def type_text(type_):
    name, inside = type_
    if name == "()":
        return "(%s)" % ", ".join((label + ": " if label else "") + type_text(part) for label, part in inside)
    texts = [type_text(part) for part in inside]
    form = {"[]": "[%s]", "[:]": "[%s: %s]", "?": "%s?"}.get(name)
    return form % tuple(texts) if form else name + ("<%s>" % ", ".join(texts) if texts else "")


# MARK: Expressions. Swift's order of operators: shift, then * and /, then + and -, then a range.

def expression(cursor):
    first = binary(cursor, 0)
    if cursor.skip("..."):
        return ("range", first, binary(cursor, 0))
    return first


def binary(cursor, level):
    if level == 2:
        left = unary(cursor)
        while cursor.here("<") and cursor.ahead().text == "<" and cursor.ahead().start == cursor.now.start + 1:
            cursor.take()
            cursor.take()
            left = ("math", "<<", left, unary(cursor))
        return left
    left = binary(cursor, level + 1)
    while cursor.here(*(("+", "-"), ("*", "/"))[level]):
        left = ("math", cursor.take().text, left, binary(cursor, level + 1))
    return left


def unary(cursor):
    if cursor.skip("-"):
        return ("minus", unary(cursor))
    token = cursor.now
    if token.kind == "number":
        cursor.take()
        return ("number", number(token.text))
    if token.kind == "string":
        cursor.take()
        if token.value is None:
            cursor.fault("a string with code or many lines in it is not a value", token)
        return ("text", token.value)
    if cursor.skip("."):
        name = cursor.name()
        return ("member", name, arguments(cursor))
    if cursor.here("true", "false", "nil"):
        return ("plain", {"true": True, "false": False, "nil": None}[cursor.take().text])
    if token.kind == "name":
        names = [cursor.name()]
        while cursor.skip("."):
            names.append(cursor.name())
        return ("path", names, arguments(cursor))
    if cursor.here("("):
        parts = listed(cursor)
        return parts[0][1] if len(parts) == 1 and parts[0][0] is None else ("tuple", parts)
    if cursor.skip("["):
        items, pairs = [], []
        while not cursor.skip("]"):
            item = expression(cursor)
            if cursor.skip(":"):
                pairs.append((item, expression(cursor)))
            else:
                items.append(item)
            if not cursor.here("]"):
                cursor.expect(",")
        if items and pairs:
            cursor.fault("a list and a dictionary in one", token)
        return ("pairs", pairs) if pairs else ("items", items)
    cursor.fault("%r is not known in a value" % token)


def arguments(cursor):
    """The arguments after a name, or None. A ( on the next line is not a call."""
    return listed(cursor) if cursor.here("(") and not cursor.now.first else None


def listed(cursor):
    cursor.expect("(")
    parts = []
    while not cursor.skip(")"):
        label = None
        if cursor.now.kind == "name" and cursor.ahead().text == ":":
            label = cursor.name()
            cursor.expect(":")
        parts.append((label, expression(cursor)))
        if not cursor.here(")"):
            cursor.expect(",")
    return parts


def number(text):
    text = text.replace("_", "")
    if re.match(r"0[xbo]", text):
        return int(text, 0)
    return float(text) if re.search(r"[.eE]", text) else int(text)


# MARK: Values

def cases(tree, name):
    """The cases of the enum with this name, or the instances a struct names (static let google = SearchEngine(..)), on tokens.
    Of types with the same last name, those of all of them: Swift has already checked which one is meant. What this keeps out is
    a constant of another enum of constants, whose value would be lost."""
    words, found = name.split("."), set()
    for path, text in files(tree, words[-1]):
        if not all(word in text for word in words):
            continue
        cursor = source.swift(text, path)
        while cursor.now.kind != "end":
            declares = cursor.here("enum", "struct", "extension") and cursor.ahead().kind == "name"
            cursor.take()
            if not declares:
                continue
            last = cursor.name()
            while cursor.skip("."):
                last = cursor.name()
            if last != words[-1]:
                continue
            cursor.until_block()
            inside = source.Cursor(cursor.block() + [source.Token("end", "", 0, True, 0)], path)
            while inside.now.kind != "end":
                if inside.here("{", "(", "["):
                    inside.block()
                elif inside.here("static") and inside.ahead().text == "let":
                    inside.take()
                    inside.take()
                    constant = inside.name()
                    if [inside.now.text, inside.ahead().text] == [":", words[-1]] or [inside.now.text, inside.ahead().text, inside.ahead(2).text] == ["=", words[-1], "("]:
                        found.add(constant)
                elif inside.skip("case"):
                    found.add(inside.name())
                    for before, token, after in zip([None] + inside.tokens[inside.at:], inside.tokens[inside.at:], inside.tokens[inside.at + 1:]):
                        if token.first and before is not None and before.text != ",":
                            break
                        if token.text == "," and after.kind == "name":
                            found.add(after.text.strip("`"))
                else:
                    inside.take()
    return found


class Values:
    """Works out the value of each let. In JSON: a case {"case": x}, a length of time {"seconds": x}, a set {"set": [..]}, a
    dictionary {"map": [[k, v]..]}, a tuple {"tuple": [[label, v]..]}, a range {"from": a, "through": b}, a word that is
    translated {"localized": x}; numbers, strings, lists, true, false and null are themselves."""

    def __init__(self, names, wanted, tree):
        self.names, self.wanted, self.tree = names, wanted, tree
        self.done, self.busy, self.known = {}, set(), {}

    def case(self, type_name, name):
        if type_name not in self.known:
            self.known[type_name] = cases(self.tree, type_name)
        if name not in self.known[type_name]:
            raise ValueError("no %s has the case %s" % (type_name, name))
        return {"case": name}

    def of(self, name):
        """(type, value) of one let."""
        member = self.names[name]
        if name in self.done:
            return self.done[name]
        if name in self.busy:
            raise Fault(member.path, member.line, "%s needs itself" % name)
        self.busy.add(name)
        try:
            type_ = member.type or self.infer(member.value)
            self.done[name] = type_, self.value(member.value, type_)
        except (ValueError, ZeroDivisionError) as wrong:
            raise Fault(member.path, member.line, "%s: %s" % (name, wrong))
        return self.done[name]

    def reference(self, node):
        """The let that a bare name stands for, or None."""
        if node[0] == "path" and len(node[1]) > 1 and (node[1][0] == "Self" or self.wanted in node[1]):
            raise ValueError("%s: write the bare name; this script does not follow a longer one" % ".".join(node[1]))
        if node[0] != "path" or len(node[1]) != 1 or node[2] is not None:
            return None
        if node[1][0] not in self.names or self.names[node[1][0]].kind != "let":
            raise ValueError("%s is no value of this enum" % node[1][0])
        return self.of(node[1][0])

    def infer(self, node):
        kind = node[0]
        if kind == "number":
            return ("Double" if isinstance(node[1], float) else "Int", [])
        if kind == "text":
            return ("String", [])
        if kind == "plain" and node[1] is not None:
            return ("Bool", [])
        if kind == "minus":
            return self.infer(node[1])
        if kind == "math":
            return self.common([node[2], node[3]])
        if kind == "range":
            return ("ClosedRange", [self.common(node[1:])])
        if kind == "tuple":
            return ("()", [(label, self.infer(part)) for label, part in node[1]])
        if kind == "items" and node[1]:
            return ("[]", [self.common(node[1])])
        if kind == "path":
            found = self.reference(node)
            if found:
                return found[0]
            if node[1] == ["String"]:
                return ("String", [])
            if len(node[1]) == 2 and node[1][0] == "Duration":
                return ("Duration", [])
            if len(node[1]) > 1 and node[2] is None and node[1][0][0].isupper():
                return (".".join(node[1][:-1]), [])
        raise ValueError("a value whose type this script cannot tell")

    def common(self, nodes):
        """One type for all: a number without a type of its own takes the others' type."""
        types = [self.infer(node) for node in nodes]
        fixed = [type_ for type_, node in zip(types, nodes) if not self.loose(node)]
        kinds = fixed or ([("Double", [])] if ("Double", []) in types else types)
        for type_, node in zip(types, nodes):
            if type_ != kinds[0] and not (self.loose(node) and types and kinds[0][0] in NUMBERS):
                raise ValueError("%s and %s in one value" % (type_text(kinds[0]), type_text(type_)))
        return kinds[0]

    def loose(self, node):
        return node[0] == "number" or (node[0] == "minus" and self.loose(node[1])) or (
            node[0] == "math" and self.loose(node[2]) and self.loose(node[3]))

    def value(self, node, type_):
        name, inside = type_
        found = self.reference(node)
        if found:
            if found[0] != type_ and not (found[0][0] in FLOATS and name in FLOATS):
                raise ValueError("a %s where a %s is wanted" % (type_text(found[0]), type_text(type_)))
            return found[1]
        kind = node[0]
        if name == "?":
            return None if node == ("plain", None) else self.value(node, inside[0])
        if name in NUMBERS:
            return self.math(node, type_)
        if name == "Bool" and kind == "plain" and isinstance(node[1], bool):
            return node[1]
        if name in ("String", "Character") and kind == "text" and (name == "String" or len(node[1]) >= 1):
            return node[1]
        if name == "String" and kind == "path" and node[1] == ["String"] and node[2] and len(node[2]) == 1:
            label, text = node[2][0]
            if label == "localized" and text[0] == "text":
                return {"localized": text[1]}
        if name == "Duration" and (kind == "member" or (kind == "path" and node[1][0] == "Duration" and len(node[1]) == 2)):
            unit = node[1] if kind == "member" else node[1][1]
            if unit == "zero" and node[2] is None:
                return {"seconds": 0.0}
            if unit in SECONDS and node[2] and len(node[2]) == 1 and node[2][0][0] is None:
                return {"seconds": self.math(node[2][0][1], ("Double", [])) / SECONDS[unit]}
        if name == "ClosedRange" and kind == "range":
            return {"from": self.value(node[1], inside[0]), "through": self.value(node[2], inside[0])}
        if name == "()" and kind == "tuple" and [label for label, _ in node[1]] in ([None] * len(inside), [label for label, _ in inside]):
            return {"tuple": [[label, self.value(part, want)] for (label, want), (_, part) in zip(inside, node[1])]}
        if name == "[]" and kind == "items":
            return [self.value(item, inside[0]) for item in node[1]]
        if name == "Set" and kind == "items":
            return {"set": [self.value(item, inside[0]) for item in node[1]]}
        if name == "[:]" and kind == "pairs":
            return {"map": [[self.value(key, inside[0]), self.value(value, inside[1])] for key, value in node[1]]}
        if kind == "member" and node[2] is None and not inside and name != "Duration":
            return self.case(name, node[1])
        if kind == "path" and node[2] is None and ".".join(node[1][:-1]) == name:
            return self.case(name, node[1][-1])
        raise ValueError("this form of a %s is not known" % type_text(type_))

    def math(self, node, type_):
        found = self.number(node, type_)
        if type_[0] in INTS:
            low, high = INTS[type_[0]]
            if not low <= found <= high:
                raise ValueError("%s does not fit a %s" % (found, type_[0]))
        elif type_[0] == "Float" and node[0] == "math":
            raise ValueError("Float arithmetic: this script does not round as a Float does")
        return found

    def number(self, node, type_):
        whole = type_[0] in INTS
        kind = node[0]
        if kind == "number":
            if whole and isinstance(node[1], float):
                raise ValueError("%s is not a %s" % (node[1], type_[0]))
            return node[1] if whole else float(node[1])
        if kind == "minus":
            return -self.math(node[1], type_)
        if kind == "math":
            left, right = self.math(node[2], type_), self.math(node[3], type_)
            return calculate(node[1], left, right)
        if self.reference(node):
            return self.value(node, type_)
        raise ValueError("this form of a number is not known")


def calculate(sign, left, right):
    if sign == "<<" and isinstance(left, int) and isinstance(right, int):
        if not 0 <= right < 64:
            raise ValueError("a shift by %s" % right)
        return left << right
    if sign == "/":
        if isinstance(left, float) or isinstance(right, float):
            return left / right
        return abs(left) // abs(right) * (1 if (left < 0) == (right < 0) else -1)
    if sign in ("+", "-", "*"):
        return left + right if sign == "+" else left - right if sign == "-" else left * right
    raise ValueError("%s is not known between %s and %s" % (sign, left, right))
