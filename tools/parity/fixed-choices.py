#!/usr/bin/env python3
"""The values Plain decides on the iPhone, and ours against them (docs/plan/01, 2.6).

    fixed-choices.py write <iOS tree> <file>   every declaration of FixedChoices in the pinned Swift, as JSON
                                               (scripts/contract-sync.sh runs it)
    fixed-choices.py check [<repo root>]       the Kotlin `object FixedChoices` has the same names and values

A length of time (TimeInterval, Duration) is a Duration in Kotlin; a tuple is a small data class; points are plain numbers; a
translated word, String(localized: "Settings"), is Localized("Settings"). Numbers are equal exactly.
Functions, computed values and types inside are compared by name only: the ported iOS tests judge what they do.
parity/fixed-choices-overrides.json holds what differs on purpose:
    "different":      {name: {"iOS": value, "Android": value, "reason": text}}, both values as this script writes them
    "not on Android": {name: reason}
    "Android only":   {name: reason}
    "time":           {name: {"unit": "seconds", "reason": text}}, a plain number on iOS that is a length of time, so a Duration
"""
import sys

import kotlin
import source
import swift
from command import command, fault_list, read_json, write_json

OUTPUT = "contract/generated/fixed-choices.json"
OVERRIDES = "parity/fixed-choices-overrides.json"
PARTS = ["different", "not on Android", "Android only", "time"]


def write(tree, out):
    names = swift.members(tree, "FixedChoices")
    worked = swift.Values(names, "FixedChoices", tree)
    values, code = {}, {}
    for name, member in names.items():
        if member.kind == "let":
            type_, value = worked.of(name)
            entry = values[name] = {"file": member.path, "type": swift.type_text(type_), "value": value}
        else:
            entry = code[name] = {"file": member.path, "kind": member.kind, "sha256": swift.fingerprint(member.tokens)}
        if member.condition:
            entry["only in"] = member.condition
    paths = {member.path for member in names.values()}
    write_json(out, {"count": len(values), "files": sorted(paths), "values": values, "code": code})


def same(ios, type_, ours, unit=None):
    """Is this Kotlin value the iOS value? unit: what a plain number of iOS counts, when it is marked as time."""
    name, inside = type_
    if name == "?":
        return ours is None if ios is None else same(ios, inside[0], ours, unit)
    if name in ("TimeInterval", "Duration"):
        return isinstance(ours, kotlin.Time) and nanos(ios["seconds"] if name == "Duration" else ios, "seconds") == ours.nanos
    if name in swift.NUMBERS:
        if unit:
            return isinstance(ours, kotlin.Time) and nanos(ios, unit) == ours.nanos
        return isinstance(ours, kotlin.Number) and ours.value == ios and (name in swift.FLOATS or ours.type in kotlin.WIDTHS)
    if name == "Bool":
        return ours is ios
    if name == "()":
        if not isinstance(ours, kotlin.Made) or len(ours.parts) != len(inside):
            return False
        return all(mine in (None, label) and same(value, part, own, unit)
                   for (label, value), (_, part), (mine, own) in zip(ios["tuple"], inside, ours.parts))
    if name == "ClosedRange":
        return isinstance(ours, kotlin.Range) and same(ios["from"], inside[0], ours.first, unit) and same(ios["through"], inside[0], ours.last, unit)
    if name in ("[]", "Set", "[:]"):
        kind, items = {"[]": ("list", ios), "Set": ("set", ios), "[:]": ("map", ios)}[name]
        items = items["set"] if name == "Set" else items["map"] if name == "[:]" else items
        if not isinstance(ours, kotlin.Group) or ours.kind != kind or len(ours.items) != len(items):
            return False
        if name == "[]":
            return all(same(one, inside[0], own, unit) for one, own in zip(items, ours.items))
        def equal(one, own):
            if name == "Set":
                return same(one, inside[0], own, unit)
            return isinstance(own, kotlin.Pair) and same(one[0], inside[0], own.first, unit) and same(one[1], inside[1], own.second, unit)
        return all(any(equal(one, own) for own in ours.items) for one in items) and all(any(equal(one, own) for one in items) for own in ours.items)
    if isinstance(ios, dict) and "case" in ios:
        return isinstance(ours, kotlin.Case) and plain_case(ours.name) == plain_case(ios["case"])
    if isinstance(ios, dict) and "localized" in ios:
        return isinstance(ours, kotlin.Localized) and ours.text == ios["localized"]
    return isinstance(ios, str) and isinstance(ours, str) and ours == ios


def nanos(count, unit):
    return round(count * kotlin.UNITS[unit])


def only_numbers(type_):
    """Whether a type holds plain numbers and nothing else: only such a value can be marked as time."""
    name, inside = type_
    parts = [part for _, part in inside] if name == "()" else inside
    return all(map(only_numbers, parts)) if parts else name in swift.NUMBERS - {"TimeInterval"}


def plain_case(name):
    return name.replace("_", "").lower()


def as_json(value):
    if isinstance(value, kotlin.Time):
        return {"seconds": value.nanos / kotlin.SECOND}
    if isinstance(value, kotlin.Number):
        return value.value
    if isinstance(value, kotlin.Localized):
        return {"localized": value.text}
    if isinstance(value, kotlin.Case):
        return {"case": value.name}
    if isinstance(value, kotlin.Range):
        return {"from": as_json(value.first), "through": as_json(value.last)}
    if isinstance(value, kotlin.Made):
        return {"tuple": [[label, as_json(part)] for label, part in value.parts]}
    if isinstance(value, kotlin.Pair):
        return [as_json(value.first), as_json(value.second)]
    if isinstance(value, kotlin.Group):
        items = [as_json(item) for item in value.items]
        return items if value.kind == "list" else {value.kind: items}
    return value


def check(root):
    ios = read_json(root / OUTPUT)
    overrides = read_json(root / OVERRIDES, {part: {} for part in PARTS})
    if sorted(overrides) != sorted(PARTS):
        raise source.Fault(OVERRIDES, 0, "it has the parts %s" % ", ".join(PARTS))
    different, gone, extra, time = [overrides[part] for part in PARTS]
    everything = {**ios["values"], **ios["code"]}
    faults = ["%s: %s has no reason" % (name, OVERRIDES) for part in (gone, extra) for name, reason in part.items() if not str(reason).strip()]
    faults += ["%s: %s names it, but iOS has no such value" % (name, OVERRIDES) for name in [*different, *gone]
               if name not in (ios["values"] if name in different else everything)]
    faults += ["%s: %s calls it Android's own, but iOS has it" % (name, OVERRIDES) for name in extra if name in everything]
    for name, entry in time.items():
        if set(entry) != {"unit", "reason"} or entry["unit"] not in kotlin.UNITS or not str(entry["reason"]).strip():
            faults.append("%s: a time has a unit (%s) and a reason (%s)" % (name, ", ".join(kotlin.UNITS), OVERRIDES))
        elif name not in ios["values"] or not only_numbers(type_of(ios["values"][name]["type"])):
            faults.append("%s: %s calls it time, but it is no plain number on iOS" % (name, OVERRIDES))
    for name, entry in different.items():
        if set(entry) != {"iOS", "Android", "reason"} or not str(entry["reason"]).strip() or name in gone:
            faults.append("%s: a difference has iOS, Android and a reason (%s)" % (name, OVERRIDES))
        elif name in ios["values"] and entry["iOS"] != ios["values"][name]["value"]:
            faults.append("%s: iOS has another value now than %s says; decide again" % (name, OVERRIDES))
    ours = kotlin.members(root, "FixedChoices")
    if ours is None:
        fault_list("fixed choices", faults)
        return "fixed choices: %d iOS values; no Kotlin `object FixedChoices` yet (step C1.1)" % ios["count"]
    worked, wanted = kotlin.Values(ours, "FixedChoices"), set()
    for name, entry in everything.items():
        short = name.split("(")[0]
        if "(" in name and short in ios["values"]:
            short += "("                # a value and a function of one name (kotlin.members)
        wanted.add(short)
        member = ours.get(short)
        if name in gone:
            if member:
                faults.append("%s: it is in the Kotlin, but %s says it is not on Android" % (name, OVERRIDES))
        elif member is None:
            faults.append("%s: missing in the Kotlin FixedChoices" % name)
        elif name in ios["code"]:
            continue
        elif member.kind != "val":
            faults.append("%s: %s:%d: a value on iOS, code here" % (name, member.path, member.line))
        else:
            value = worked.of(short)
            agreed = different.get(name)
            if agreed and "Android" in agreed:
                if as_json(value) != agreed["Android"]:
                    faults.append("%s: %s:%d: %s, but %s says %s" % (name, member.path, member.line, as_json(value), OVERRIDES, agreed["Android"]))
            elif not same(entry["value"], type_of(entry["type"]), value, time.get(name, {}).get("unit")):
                faults.append("%s: %s:%d: %s, but iOS has %s (%s)" % (name, member.path, member.line, as_json(value), entry["value"], entry["type"]))
    for name in extra:
        if name in ours and ours[name].kind == "val":
            worked.of(name)                             # nothing to compare with, but it must have a value that Kotlin keeps
    faults += ["%s: %s:%d: not in iOS's FixedChoices and not in %s" % (name, member.path, member.line, OVERRIDES)
               for name, member in ours.items() if name not in wanted and name not in extra]
    faults += ["%s: %s names it, but the Kotlin has no such value" % (name, OVERRIDES) for name in extra if name not in ours]
    fault_list("fixed choices", faults)
    return "fixed choices: %d values, %d different on purpose, %d not on Android, %d Android's own" % (
        ios["count"], len(different), len(gone), len(extra))


def type_of(text):
    return swift.parse_type(source.swift(text, OUTPUT))


if __name__ == "__main__":
    sys.exit(command(__doc__, write, check))
