#!/usr/bin/env python3
"""Reads Plain's words back from compiled resources: what aapt2 made of them is what they should say, sign by sign.

    compiled.py              compiles :platform:strings with the SDK's aapt2 (ANDROID_HOME) and reads that; about a second
    compiled.py <app.apk>    reads a finished debug app, which also must have no third language

scripts/check.sh --lint runs the first form. A release build has only the strings that its code uses: it is not for this.
"""
import json
import os
import re
import struct
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

from strings import ANDROID, FILES, Fault, Faults, android_texts, fault_list

QUANTITIES = {0x01000004: "other", 0x01000005: "zero", 0x01000006: "one", 0x01000007: "two", 0x01000008: "few", 0x01000009: "many"}
POOL, PACKAGE, TYPE = 0x0001, 0x0200, 0x0201
TEXT = 0x03


def chunks(data, at, end):
    while at < end:
        kind, head, size = struct.unpack_from("<HHI", data, at)
        if size < 8 or at + size > end:
            raise Fault("resources.arsc", at, "a part with a wrong size")
        yield kind, at, head, size
        at += size


def pool(data, at):
    count, _, flags, start, _ = struct.unpack_from("<5I", data, at + 8)
    found = []
    for offset in struct.unpack_from("<%dI" % count, data, at + 28):
        here = at + start + offset
        if flags & 0x100:                                   # UTF-8: first the length in UTF-16, then the one in bytes
            here += 2 if data[here] & 0x80 else 1
            size, here = (((data[here] & 0x7f) << 8 | data[here + 1]), here + 2) if data[here] & 0x80 else (data[here], here + 1)
            text = data[here:here + size].decode("utf-8", "surrogatepass")
            found.append(text.encode("utf-16-le", "surrogatepass").decode("utf-16-le"))
        else:
            size = struct.unpack_from("<H", data, here)[0]
            if size & 0x8000:
                size, here = (size & 0x7fff) << 16 | struct.unpack_from("<H", data, here + 2)[0], here + 2
            found.append(data[here + 2:here + 2 + 2 * size].decode("utf-16-le"))
    return found


def table(data):
    """{language ("" is the default): {name: text, or {quantity: text}}} of a resources.arsc."""
    texts, found = [], {}
    for kind, at, head, size in chunks(data, struct.unpack_from("<H", data, 2)[0], len(data)):
        if kind == POOL:
            texts = pool(data, at)
        elif kind == PACKAGE:
            type_names, key_names = (pool(data, at + struct.unpack_from("<I", data, at + place)[0]) for place in (268, 276))
            for inner, start, inner_head, _ in chunks(data, at + head, at + size):
                if inner == TYPE:
                    number, flags, _, count, entries = struct.unpack_from("<BBHII", data, start + 8)
                    if type_names[number - 1] in ("string", "plurals"):
                        language = data[start + 28:start + 30].rstrip(b"\0").decode("ascii", "replace")
                        found.setdefault(language, {}).update(read_type(data, start, inner_head, flags, count, entries, texts, key_names))
    return found


def read_type(data, start, head, flags, count, entries, texts, key_names):
    made = {}
    for index in range(count):
        if flags & 1:                                       # only the entries that are there, each with its number
            offset = struct.unpack_from("<HH", data, start + head + 4 * index)[1] * 4
        elif flags & 2:
            offset = struct.unpack_from("<H", data, start + head + 2 * index)[0]
            offset = None if offset == 0xffff else offset * 4
        else:
            offset = struct.unpack_from("<I", data, start + head + 4 * index)[0]
            offset = None if offset == 0xffffffff else offset
        if offset is None:
            continue
        at = start + entries + offset
        size, marks, key = struct.unpack_from("<HHI", data, at)
        if marks & 8:                                       # the short form: the value stands in the entry
            if marks >> 8 == TEXT:
                made[key_names[size]] = texts[key]
        elif marks & 1:
            forms = {}
            for form in range(struct.unpack_from("<I", data, at + 12)[0]):
                name, _, _, kind, value = struct.unpack_from("<IHBBI", data, at + size + 12 * form)
                if name in QUANTITIES and kind == TEXT:
                    forms[QUANTITIES[name]] = texts[value]
            made[key_names[key]] = forms
        else:
            kind, value = struct.unpack_from("<BI", data, at + size + 3)
            if kind == TEXT:
                made[key_names[key]] = texts[value]
    return made


MARK = re.compile(r"%(?:(\d+)\$)?(lld|@)|%#@(\w+)@|(%arg)|(\$\{\w+\})")


def ios_forms(root):
    """{key: {language: text}} of the pinned catalogs, as iOS wrote them; a text is a string, one and other, or a sentence with parts.

    Read here a second time, on purpose: what the generator makes of a text cannot be judged by the generator's own code.
    """
    found = {}

    def plural(held):
        return {form: one["stringUnit"]["value"] for form, one in held["variations"]["plural"].items()}

    for path in sorted((root / "contract/strings").glob("*.xcstrings")):
        for key, about in json.loads(path.read_text(encoding="utf-8"))["strings"].items():
            found[key] = {"en": key}
            for language, held in about.get("localizations", {}).items():
                if "variations" in held:
                    text = plural(held)
                elif "substitutions" in held:
                    text = {"sentence": held["stringUnit"]["value"],
                            "parts": {part: {"argument": one["argNum"], **plural(one)} for part, one in held["substitutions"].items()}}
                else:
                    text = held["stringUnit"]["value"]
                found[key][language] = text
            if "es" in found[key] and isinstance(found[key]["en"], str) and isinstance(found[key]["es"], dict):
                found[key]["en"] = {form: found[key]["en"] for form in ("one", "other")}
    return found


def java(text, key, parts=()):
    """An iOS format as Java's formatter wants it. A %@ without a number is the next one; ${url} has its number from the key."""
    loose = 0

    def one(mark):
        nonlocal loose
        number, kind, part, count, token = mark.groups()
        if part:
            return "%%%d$s" % parts[part]["argument"]
        if count:
            return "%1$,d"
        if token:
            tokens = re.findall(r"\$\{\w+\}", key)
            return "%%%d$s" % (sorted(set(tokens), key=tokens.index).index(token) + 1)
        loose += 1
        return "%%%s$%s" % (number or loose, ",d" if kind == "lld" else "s")

    return MARK.sub(one, text)


def wanted(root, texts, language):
    """What each resource should say, without any escape."""
    ios, android = ios_forms(root), json.loads((root / ANDROID).read_text(encoding="utf-8"))
    found = {}
    for name, about in texts.items():
        key = about["key"]
        source = ios[key] if about["from"] == "ios" else android[about["from"]][key]
        if language not in source:
            continue
        text, plurals = source[language], {}
        if isinstance(text, str):
            found[name] = java(text, key)
        elif "sentence" in text:
            found[name] = java(text["sentence"], key, text["parts"])
            plurals = {"%s_%s" % (name, part): held for part, held in text["parts"].items()}
        else:
            plurals = {name: text}
        for one, held in plurals.items():
            forms = {form: java(held[form], key) for form in ("one", "other")}
            found[one] = {**forms, "many": forms["other"]} if language == "es" else forms
    return found


def newest(folder):
    held = sorted(folder.iterdir() if folder.is_dir() else [], key=lambda path: [int(part) for part in re.findall(r"\d+", path.name)])
    if not held:
        raise Fault(str(folder), 0, "is missing: set ANDROID_HOME (docs/development.md)")
    return held[-1]


def compiled(root):
    sdk = Path(os.environ.get("ANDROID_HOME", "/nowhere"))
    aapt2, platform = newest(sdk / "build-tools") / "aapt2", newest(sdk / "platforms") / "android.jar"
    with tempfile.TemporaryDirectory() as folder:
        manifest, flat, out = Path(folder, "AndroidManifest.xml"), Path(folder, "flat.zip"), Path(folder, "out.apk")
        manifest.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.plainbrowser.words"/>')
        for command in ([aapt2, "compile", "--dir", (root / FILES["en"]).parents[1], "-o", flat],
                        [aapt2, "link", "-I", platform, "--manifest", manifest, "-o", out, flat]):
            done = subprocess.run(command, capture_output=True, text=True)
            if done.returncode or done.stderr.strip():
                raise Fault(FILES["en"], 0, "aapt2: " + done.stderr.strip())
        return arsc(out)


def arsc(path):
    with zipfile.ZipFile(path) as archive:
        return table(archive.read("resources.arsc"))


def compare(root, found, app):
    texts, _, faults = android_texts(root)
    fault_list("strings", faults)
    count = 0
    for language, folder in (("en", ""), ("es", "es")):
        ours, theirs = wanted(root, texts, language), found.get(folder, {})
        faults += ["%s %s: %r, not %r" % (language, name, theirs.get(name), text) for name, text in ours.items() if theirs.get(name) != text]
        faults += ["%s %s: a string that nobody made" % (language, name) for name in theirs if re.match(r"s_.*[0-9a-f]{8}", name) and name not in ours]
        count += len(ours)
    faults += ["a language that Plain does not have: %s" % language for language in sorted(set(found) - {"", "en", "es"})] if app else []
    fault_list("compiled strings", faults)
    return "compiled strings: %d resources in two languages say what they should" % count


def main():
    root = Path(__file__).resolve().parents[2]
    if len(sys.argv) > 2 or sys.argv[1:2] in (["-h"], ["--help"]):
        print(__doc__.strip(), file=sys.stderr)
        return 2
    app = sys.argv[1] if len(sys.argv) == 2 else None
    try:
        print(compare(root, arsc(app) if app else compiled(root), bool(app)))
    except (Fault, Faults) as wrong:
        print(wrong, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
