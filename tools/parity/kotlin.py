"""Finds what a Kotlin object of constants declares: `object X { .. }` and `val X.name get() = ..` in any file, and the values.

A list, a range or another object outside the object is built once, in a private val directly behind its property:

    val X.speeds get() = speedsValue
    private val speedsValue = listOf(0.75, 1.0)

A getter that builds it on each read is a Fault, and so is any other val without a receiver in such a file. As in swift.py, a form
that is not known is a Fault.
"""
import os
from collections import namedtuple
from pathlib import Path

import source
from source import Fault
from swift import calculate, number

SKIPPED = {"build", ".gradle", ".git", ".claude", ".ios-ref", "spikes", "test", "testDebug", "androidTest", "androidTestDebug", "tests",
           "node_modules"}
WORDS = {"public", "internal", "private", "const"}
SECOND = 10 ** 9
UNITS = {"nanoseconds": 1, "microseconds": 1000, "milliseconds": 10 ** 6, "seconds": SECOND, "minutes": 60 * SECOND, "hours": 3600 * SECOND,
         "days": 86400 * SECOND}
WIDTHS = {"Int": 32, "Long": 64}
ODD = {"data", "companion", "private", "protected", "expect", "actual", "external", "enum", "sealed", "inner", "value", "annotation", "fun"}
UNBOXED = [["Signpost"]]                              # our value classes
LISTS = {"listOf": "list", "emptyList": "list", "intArrayOf": "list", "longArrayOf": "list", "doubleArrayOf": "list",
         "floatArrayOf": "list", "setOf": "set", "emptySet": "set", "mapOf": "map", "emptyMap": "map"}

# kind: val (a value), get (a computed one whose body is code), fun, or type.
# asks: for a value that a private val holds, the values it reads while it is built; else None.
Member = namedtuple("Member", "name kind value line path asks", defaults=(None,))
Number = namedtuple("Number", "value type")  # type: Int, Long, Float or Double
Time = namedtuple("Time", "nanos")          # as Kotlin's Duration keeps it
Localized = namedtuple("Localized", "text")  # Localized("English text"): a word that the app translates
Case = namedtuple("Case", "name")
Pair = namedtuple("Pair", "first second")
Range = namedtuple("Range", "first last")
Made = namedtuple("Made", "parts")          # a small data class: [(label or None, value)]
Group = namedtuple("Group", "kind items")


def files(root, word):
    """The Kotlin files of ours that hold this name: (short path, text)."""
    for base, folders, names in os.walk(root):
        folders[:] = sorted(name for name in folders if name not in SKIPPED)
        for name in sorted(names):
            if name.endswith(".kt"):
                path = Path(base, name)
                text = path.read_text()
                if source.holds(text, word):
                    yield path.relative_to(root).as_posix(), text


def members(root, wanted):
    """name -> Member, or None when no file declares the object. Any other declaration with its name is a Fault."""
    found, objects = [], []
    for path, text in files(root, wanted):
        cursor = source.kotlin(text, path)
        depth, ours, loose = 0, False, None
        while cursor.now.kind != "end":
            token, before = cursor.now, cursor.tokens[cursor.at - 1] if cursor.at else None
            if cursor.here("typealias", "import"):
                names = [part.text.strip("`") for part in cursor.statement()]
                if wanted in names and (token.text == "typealias" or names[-2:-1] == ["as"] and names[-3] == wanted):
                    cursor.fault("another name for %s" % wanted, token)
            elif cursor.here("val", "var", "fun") and wanted in head(cursor):
                if cursor.ahead().text.strip("`") != wanted or cursor.ahead(2).text != "." or depth:
                    cursor.fault("a declaration on %s in a form this script does not know" % wanted, token)
                found.append(member(cursor, wanted))
                ours = ours or token.text == "val"
            elif cursor.here("val", "var") and not depth:
                loose = loose or token
                cursor.take()
            elif cursor.here("object", "class", "interface") and is_name(cursor.ahead(), wanted):
                plain = before is None or before.text in ("public", "internal") or (token.first and before.text not in ODD)
                cursor.take()
                cursor.take()
                if token.text != "object" or not plain or depth or objects or not cursor.here("{"):
                    cursor.fault("%s %s in a form this script does not know, or a second one" % (token.text, wanted), token)
                objects.append(path)
                inside = cursor.block()
                part = source.Cursor(inside + [source.Token("end", "", token.line, True, 0)], path)
                while part.now.kind != "end":
                    found.append(member(part))
            else:
                depth += cursor.here("{", "(") - cursor.here("}", ")")
                cursor.take()
        if depth:
            cursor.fault("a bracket is still open")
        if ours and loose:
            cursor.fault("a val that is not directly behind its property of %s, with the property's name and Value" % wanted, loose)
    if not objects:
        if found:
            raise Fault(found[0].path, found[0].line, "%s has no object" % wanted)
        return None
    names = {}
    for one in sorted(found, key=lambda one: one.kind == "fun"):
        name = one.name
        if name in names and one.kind == "fun" and names[name].kind == "val":
            name += "("                 # a value and a function of one name: the value keeps it
        if name in names and not (one.kind == names[name].kind == "fun"):
            raise Fault(one.path, one.line, "%s is declared in %s too" % (one.name, names[name].path))
        names[name] = one
    for one in found:
        for name in one.asks or ():
            if waits(name, names, set()):
                raise Fault(one.path, one.line, "%s: it reads %s while it is built, and that may not be built yet" % (one.name, name))
    return names


def waits(name, names, seen):
    """Does this value come, also by way of others, out of a private val of a file?"""
    if name in seen or name not in names:
        return False
    seen.add(name)
    return names[name].asks is not None or any(waits(path[0], names, seen) for path in paths(names[name].value) if len(path) == 1)


def paths(node):
    """Every name that an expression reads."""
    if isinstance(node, tuple) and node[:1] == ("path",) and isinstance(node[1], list):
        yield node[1]
    elif isinstance(node, (tuple, list)):
        for part in node:
            yield from paths(part)


def is_name(token, wanted):
    return token.kind == "name" and token.text.strip("`") == wanted


def head(cursor):
    """The names between val, var or fun and the end of the declared name: its type parameters, its receiver and itself."""
    names, angles, at = set(), 0, cursor.at + 1
    while at < len(cursor.tokens):
        token, before = cursor.tokens[at], cursor.tokens[at - 1]
        if token.kind == "end" or token.text in ("=", "{", "}", ";") or (not angles and at > cursor.at + 1 and token.text in (":", "by", "get", "set")):
            break
        if token.text == "(" and not angles and before.kind == "name" and at > cursor.at + 1:
            break                                                       # the parameters of a function
        angles += (token.text == "<") - (token.text == ">")
        if token.kind == "name":
            names.add(token.text.strip("`"))
        at += 1
    return names


def member(cursor, receiver=None):
    while True:
        if cursor.here("@") and cursor.ahead().text in ("JvmField", "JvmStatic"):
            cursor.take()
        elif not cursor.here(*WORDS):
            break
        cursor.take()
    kind = cursor.take()
    if kind.text == "enum" or kind.text == "data":
        cursor.expect("class")
    elif kind.text not in ("val", "fun", "class", "object", "interface"):
        cursor.fault("%r begins a declaration in a form this script does not know" % kind, kind)
    if receiver:
        cursor.expect(receiver)
        cursor.expect(".")
    name = cursor.name()
    if kind.text not in ("val", "fun"):
        while not cursor.now.first or cursor.here("{"):
            if cursor.here("(", "{"):
                braces = cursor.here("{")
                cursor.block()
                if braces:
                    break
            else:
                cursor.take()
        return Member(name, "type", None, kind.line, cursor.path)
    if kind.text == "fun":
        if not cursor.here("("):
            cursor.fault("%s: a function in a form this script does not know" % name)
        cursor.block()
        if cursor.skip(":"):
            skip_type(cursor)
        code(cursor)
        return Member(name, "fun", None, kind.line, cursor.path)
    if cursor.skip(":"):
        skip_type(cursor)
    getter = cursor.here("get")
    if getter:
        cursor.take()
        cursor.expect("(")
        cursor.expect(")")
        if cursor.here("{"):
            cursor.block()
            return Member(name, "get", None, kind.line, cursor.path)
    if not cursor.here("="):
        cursor.fault("%s: a val in a form this script does not know" % name)
    cursor.take()
    value = expression(cursor, name)
    if not getter and value[:1] == ("call",) and value[1] in UNBOXED:
        cursor.fault("%s: write `get() =`; a stored one is made when the object is first used, all of them at once" % name, kind)
    if getter and builds(value):
        cursor.fault("%s: made anew on each read; build it once" % name, kind)
    if receiver and value == ("path", [name + "Value"]):
        value, asks = behind(cursor, name, receiver)
        return Member(name, "val", value, kind.line, cursor.path, asks)
    return Member(name, "val", value, kind.line, cursor.path)


def expression(cursor, name):
    value = infix(cursor)
    if not cursor.now.first and not cursor.skip(";"):
        cursor.fault("%s: %r is not known in a value" % (name, cursor.now))
    return value


def builds(node):
    """Does this expression make an object? A number, a text, a Duration and a value class around one of them are none."""
    if isinstance(node, tuple) and node[:1] == ("call",) and node[1] in UNBOXED:
        return any(builds(value) for _, value in node[2])
    return isinstance(node, (tuple, list)) and (node[:1] in (("call",), ("range",), ("to",)) or any(builds(part) for part in node))


def behind(cursor, name, receiver):
    """`private val <name>Value = ..`, the next declaration after the property: its value, and the values of the object it reads."""
    if [cursor.ahead(step).text for step in range(3)] != ["private", "val", name + "Value"]:
        cursor.fault("%s: `private val %sValue = ..` is not directly behind it" % (name, name))
    for _ in range(3):
        cursor.take()
    if cursor.skip(":"):
        skip_type(cursor)
    cursor.expect("=")
    value, asks = expression(cursor, name), []
    for path in paths(value):                           # no receiver here, so Kotlin asks for the longer name
        if len(path) == 1:
            cursor.fault("%s: %s in a private val: write %s.%s" % (name, path[0], receiver, path[0]))
        if len(path) == 2 and path[0] == receiver:
            del path[0]
            asks.append(path[0])
    return value, asks


def skip_type(cursor):
    cursor.name()
    while cursor.skip("."):
        cursor.name()
    if cursor.skip("<"):
        skip_type(cursor)
        while cursor.skip(","):
            skip_type(cursor)
        cursor.expect(">")
    cursor.skip("?")


def code(cursor):
    """The body of a function: { .. }, or = and one expression up to a line that begins a declaration."""
    if cursor.here("{"):
        cursor.block()
        return
    cursor.expect("=")
    while cursor.now.kind != "end":
        if cursor.here("(", "[", "{"):
            cursor.block()
        else:
            cursor.take()
        if cursor.now.first and (cursor.now.kind == "end" or cursor.here("@", "val", "var", "fun", "class", "enum", "data", "object", *WORDS)):
            return


# MARK: Expressions. Kotlin's order: a call or a property, * and /, + and -, a range, then shl and to.

def infix(cursor):
    left = ranged(cursor)
    while cursor.here("shl", "to"):
        word = cursor.take().text
        right = ranged(cursor)
        left = ("math", "<<", left, right) if word == "shl" else ("to", left, right)
    return left


def ranged(cursor):
    left = binary(cursor, 0)
    if cursor.here(".") and cursor.ahead().text == "." and cursor.ahead().start == cursor.now.start + 1:
        cursor.take()
        cursor.take()
        return ("range", left, binary(cursor, 0))
    return left


def binary(cursor, level):
    if level == 2:
        return unary(cursor)
    left = binary(cursor, level + 1)
    while cursor.here(*(("+", "-"), ("*", "/"))[level]) and not cursor.now.first:
        left = ("math", cursor.take().text, left, binary(cursor, level + 1))
    return left


def unary(cursor):
    if cursor.skip("-"):
        return ("minus", unary(cursor))
    found = primary(cursor)
    while cursor.here(".") and cursor.ahead().text != ".":
        cursor.take()
        unit = cursor.name()
        if unit not in UNITS:
            cursor.fault(".%s is not known in a value" % unit)
        found = ("time", found, UNITS[unit])
    return found


def primary(cursor):
    token = cursor.now
    if token.kind == "number":
        cursor.take()
        hexed = token.text[:2].lower() == "0x"
        if token.text.rstrip("L")[-1] in "uU":
            cursor.fault("an unsigned number", token)
        value = number(token.text.rstrip("L") if hexed else token.text.rstrip("fFL"))
        if token.text[-1] in "fF" and not hexed:
            return ("number", Number(float(value), "Float"))
        if isinstance(value, float):
            return ("number", Number(value, "Double"))
        return ("number", Number(value, "Long" if token.text[-1] == "L" or value >= 1 << 31 else "Int"))
    if token.kind in ("string", "char"):
        cursor.take()
        if token.value is None:
            cursor.fault("a string with code or many lines in it is not a value", token)
        return ("text", token.value)
    if cursor.here("true", "false", "null"):
        return ("plain", {"true": True, "false": False, "null": None}[cursor.take().text])
    if token.kind == "name":
        names = [cursor.name()]
        while cursor.here(".") and cursor.ahead().kind == "name" and cursor.ahead().text not in UNITS:
            cursor.take()
            names.append(cursor.name())
        if cursor.skip("<"):
            skip_type(cursor)
            while cursor.skip(","):
                skip_type(cursor)
            cursor.expect(">")
        if not cursor.here("(") or cursor.now.first:
            return ("path", names)
        cursor.take()
        parts = []
        while not cursor.skip(")"):
            label = None
            if cursor.now.kind == "name" and cursor.ahead().text == "=":
                label = cursor.name()
                cursor.take()
            parts.append((label, infix(cursor)))
            if not cursor.here(")"):
                cursor.expect(",")
        if names[-1] not in LISTS and not names[-1][0].isupper():
            cursor.fault("%s() is not known in a value" % ".".join(names), token)
        return ("call", names, parts)
    if cursor.skip("("):
        inside = infix(cursor)
        cursor.expect(")")
        return inside
    cursor.fault("%r is not known in a value" % token)


class Values:
    def __init__(self, names, wanted):
        self.names, self.wanted, self.busy = names, wanted, set()

    def of(self, name):
        member = self.names[name]
        if name in self.busy:
            raise Fault(member.path, member.line, "%s needs itself" % name)
        self.busy.add(name)
        try:
            return self.value(member.value)
        except (ValueError, ZeroDivisionError, TypeError) as wrong:
            raise Fault(member.path, member.line, "%s: %s" % (name, wrong))
        finally:
            self.busy.discard(name)

    def value(self, node):
        kind = node[0]
        if kind == "number":
            return fits(*node[1])
        if kind in ("text", "plain"):
            return node[1]
        if kind == "minus":
            if node[1] == ("number", Number(1 << 31, "Long")):
                raise ValueError("-2147483648 without an L: this script does not tell which type it has")
            inside = self.value(node[1])
            return length(-inside.nanos) if isinstance(inside, Time) else fits(-counted(inside).value, inside.type)
        if kind == "time":
            count = counted(self.value(node[1]))
            return length(count.value * node[2])
        if kind == "to":
            return Pair(self.value(node[1]), self.value(node[2]))
        if kind == "range":
            return Range(self.value(node[1]), self.value(node[2]))
        if kind == "math":
            return self.math(node[1], self.value(node[2]), self.value(node[3]))
        if kind == "path":
            names = node[1]
            if names == ["Duration", "ZERO"]:
                return Time(0)
            if len(names) == 1:
                if names[0] in self.names and self.names[names[0]].kind == "val":
                    return self.of(names[0])
                raise ValueError("%s is no value of this object" % names[0])
            if names[0] == "this" or self.wanted in names:
                raise ValueError("%s: write the bare name; this script does not follow a longer one" % ".".join(names))
            return Case(names[-1])
        names, parts = node[1], [(label, self.value(part)) for label, part in node[2]]
        if names[-1] == "Localized":
            if len(names) != 1 or len(parts) != 1 or parts[0][0] or not isinstance(parts[0][1], str):
                raise ValueError('a translated word is Localized("its English text")')
            return Localized(parts[0][1])
        if names[-1] not in LISTS:
            return Made(parts)
        if any(label for label, _ in parts):
            raise ValueError("%s with a named argument" % names[-1])
        return Group(LISTS[names[-1]], [part for _, part in parts])

    def math(self, sign, left, right):
        if isinstance(left, Time) or isinstance(right, Time):
            both = isinstance(left, Time) and isinstance(right, Time)
            if both and sign in ("+", "-"):
                return length(calculate(sign, left.nanos, right.nanos))
            if both or sign not in ("*", "/") or (sign == "/" and isinstance(right, Time)):
                raise ValueError("%s is not known between these lengths of time" % sign)
            time, count = (left, counted(right)) if isinstance(left, Time) else (right, counted(left))
            return length(calculate(sign, time.nanos, count.value))
        left, right = counted(left), counted(right)
        kinds = {left.type, right.type}
        if "Float" in kinds:
            raise ValueError("Float arithmetic: this script does not round as a Float does")
        if "Double" in kinds:
            return fits(calculate(sign, float(left.value), float(right.value)), "Double")
        if sign == "<<":
            if right.type != "Int" or not 0 <= right.value < WIDTHS[left.type]:
                raise ValueError("a shift by %s: Kotlin does not shift past the width of the number" % right.value)
            return fits(left.value << right.value, left.type)
        return fits(calculate(sign, left.value, right.value), "Long" if "Long" in kinds else "Int")


def counted(value):
    if not isinstance(value, Number):
        raise ValueError("%s is not a number" % (value,))
    return value


def fits(value, type_):
    """A number, unless Kotlin would silently wrap it around."""
    if type_ in WIDTHS and not -1 << WIDTHS[type_] - 1 <= value < 1 << WIDTHS[type_] - 1:
        raise ValueError("%s does not fit %s in Kotlin; write a part of it with an L" % (value, type_))
    return Number(value, type_)


def length(nanos):
    if abs(nanos) >= 1 << 62:
        raise ValueError("a length of time that Kotlin does not keep to the nanosecond")
    whole = round(nanos)
    if abs(nanos - whole) > 0.001:                      # nearer than that, every way of rounding gives the same
        raise ValueError("%s nanoseconds: this script does not round as Kotlin does; write a whole number of nanoseconds" % nanos)
    return Time(whole)
