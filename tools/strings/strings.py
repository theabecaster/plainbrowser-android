#!/usr/bin/env python3
"""Plain's words on Android, made from the iPhone app's catalogs (docs/plan/01, 2.6; docs/development.md, "Words").

    strings.py write <iOS tree> <file>       the three catalogs as one list, as JSON (scripts/contract-sync.sh runs it)
    strings.py make                          write :platform:strings again, from that list and tools/strings/android.json
    strings.py check [--complete] [<root>]   :platform:strings is what make writes, and the lints of 2.6
    strings.py owner                         the texts of android.json that wait for the owner

--complete also fails on an iOS text that no code uses and nobody ruled out, and on a text that waits for the owner: for a release.
"""
import json
import re
import sys
from pathlib import Path

import catalog
import kotlin_words
from catalog import Fault, escape, same_arguments

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "parity"))
from command import Faults, fault_list, read_json, write_json  # noqa: E402

LIST = "contract/generated/strings.json"
ANDROID = "tools/strings/android.json"
MODULE = "platform/strings/src/main"
FILES = {"en": MODULE + "/res/values/strings.xml", "es": MODULE + "/res/values-es/strings.xml"}
LOOKUP = MODULE + "/kotlin/com/plainbrowser/platform/strings/LocalizedStrings.kt"
SECTIONS = {"changed": {"ios", "en", "es", "reason", "owner"}, "own": {"en", "es", "reason", "owner"},
            "not on Android": {"ios", "reason"}, "Apple's own": None}
WAITS = "proposed"
# Words of Apple's (not apple.com) that mean nothing on an Android phone. Where a text means the real thing, "Apple's own" says so.
APPLE = re.compile(r"\b(?:iPhone|iPad|iPod|iOS|iPadOS|macOS|Mac|iCloud|Apple|Face ID|Touch ID|Optic ID|Safari|App Store|Siri|AirPlay|AirDrop|"
                   r"Dynamic Island|Keychain|Llavero|VoiceOver|TestFlight|Spotlight|Handoff)s?\b(?!\.\w)", re.IGNORECASE)
HEAD = "Written by tools/strings/strings.py make, from contract/generated/strings.json and tools/strings/android.json. Never edited by hand."


def write(tree, out):
    entries = {}
    for name, path in catalog.CATALOGS.items():
        for found, about in catalog.read(read_json(tree / path), name).items():
            if found in entries:
                raise Fault(path, 0, "%r has the name of %r" % (about["key"], entries[found]["key"]))
            entries[found] = about
    ours = [one for one in entries.values() if one["catalog"] == "Localizable"]
    counts = {name: sum(one["catalog"] == name for one in entries.values()) for name in catalog.CATALOGS}
    counts.update({"with Spanish": sum("es" in one for one in ours), "nothing to translate": sum("es" not in one for one in ours),
                   "plurals": sum(not isinstance(one["en"], str) for one in ours),
                   "with a counted part": sum("sentence" in one["en"] for one in ours if isinstance(one["en"], dict))})
    write_json(out, {"counts": counts, "strings": entries})


def android_texts(root):
    """{name: entry} for Android, each with "from": ios, changed or own. And android.json itself."""
    entries = read_json(root / LIST)["strings"]
    ours = read_json(root / ANDROID)
    faults = []
    if set(ours) != set(SECTIONS):
        raise Fault(ANDROID, 0, "its sections are %s" % ", ".join(SECTIONS))
    names = {about["key"]: name for name, about in entries.items()}
    made = {name: {**about, "from": "ios"} for name, about in entries.items()}

    def there(section, key):
        if key not in names:
            faults.append("%s: %r is no text of the iPhone app (any more)" % (section, key))
        return key in names

    def changed_on_ios(section, key, about):
        was = {language: entries[names[key]].get(language) for language in catalog.LANGUAGES}
        if about["ios"] != was:
            faults.append("%s: %r is not what it was on iOS when somebody decided this. Read both again, then put the new iOS text "
                          "under \"ios\": %s" % (section, key, json.dumps(was, ensure_ascii=False)))
        return was

    for section, members in SECTIONS.items():
        for key, about in ours[section].items():
            if members is None:
                if not isinstance(about, str) or not about.strip():
                    faults.append("%s: %r has no reason" % (section, key))
            elif not isinstance(about, dict) or set(about) != members or not all(one.strip() if isinstance(one, str) else one for one in about.values()):
                faults.append("%s: %r has not exactly these, none empty: %s" % (section, key, ", ".join(sorted(members))))
                return made, ours, faults
    for key, about in ours["not on Android"].items():
        if there("not on Android", key):
            changed_on_ios("not on Android", key, about)
            del made[names[key]]
            faults += ["%r is in %s and not on Android" % (key, section) for section in ("changed", "Apple's own") if key in ours[section]]
    for key, about in ours["changed"].items():
        if not there("changed", key) or names[key] not in made:
            continue
        was = changed_on_ios("changed", key, about)
        if {language: about[language] for language in catalog.LANGUAGES} == was:
            faults.append("changed: %r says the same as on iOS" % key)
        made[names[key]] = own_entry(key, about, entries[names[key]]["catalog"], "changed")
        if made[names[key]]["arguments"] != entries[names[key]]["arguments"]:
            faults.append("changed: %r does not take the arguments it takes on iOS" % key)
    for key, about in ours["own"].items():
        if key in names or catalog.name_of(key) in made:
            faults.append("own: %r is a text of the iPhone app: it belongs under changed" % key)
        else:
            made[catalog.name_of(key)] = own_entry(key, about, "Android", "own")
    for name, about in made.items():
        apple = sorted({word for language in catalog.LANGUAGES if language in about for _, form in catalog.forms(about[language])
                        for word in APPLE.findall(form)})
        if apple and about["key"] not in ours["Apple's own"]:
            faults.append("%r says %s. Give it an Android text under changed, or say under \"Apple's own\" why it means the real thing"
                          % (about["key"], ", ".join(apple)))
        elif about["key"] in ours["Apple's own"] and not apple:
            faults.append("Apple's own: %r names nothing of Apple's" % about["key"])
    known = {about["key"] for about in made.values()} | set(ours["not on Android"])
    faults += ["Apple's own: %r is no text of ours" % key for key in ours["Apple's own"] if key not in known]
    return made, ours, faults


def own_entry(key, about, source, kind):
    where = "%s: %s: %r" % (ANDROID, kind, key)
    texts = {language: about[language] for language in catalog.LANGUAGES}
    for text in texts.values():
        plain = isinstance(text, str) or isinstance(text, dict) and (set(text) == {"one", "other"} or set(text) == {"sentence", "parts"})
        if not plain:
            raise Fault(where, 0, "a text is a string, one and other, or a sentence and its parts")
    if catalog.shape(texts["en"]) != catalog.shape(texts["es"]):
        raise Fault(where, 0, "English and Spanish do not have the same forms")
    return {"catalog": source, "key": key, "arguments": same_arguments(texts, where), "from": kind, **texts}


def resources(texts, language):
    """The resource file of one language."""
    lines = []

    def plural(name, text):
        lines.append('    <plurals name="%s">' % name)
        # Spanish asks for its own form at 1,000,000 ("un millón de"); iOS shows "other" there, and so do we.
        for form in ("one", "many", "other") if language == "es" else ("one", "other"):
            lines.append('        <item quantity="%s">%s</item>' % (form, escape(text["other" if form == "many" else form])))
        lines.append("    </plurals>")

    def single(name, text, about):
        marks = "" if "es" in about else ' translatable="false"'
        # Without arguments nobody formats the text, so its % is a plain sign.
        marks += ' formatted="false"' if "%" in text and not about["arguments"] else ""
        lines.append('    <string name="%s"%s>%s</string>' % (name, marks, escape(text)))

    for name, about in sorted(texts.items()):
        if language not in about:
            continue
        text = catalog.android(about[language])
        if isinstance(text, str):
            single(name, text, about)
        elif "sentence" in text:
            single(name, text["sentence"], about)
            for part in sorted(text["parts"]):
                plural("%s_%s" % (name, part), text["parts"][part])
        else:
            plural(name, text)
    return '<?xml version="1.0" encoding="utf-8"?>\n<!-- %s -->\n<resources>\n%s\n</resources>\n' % (HEAD, "\n".join(lines))


def resource_names(texts):
    """name -> the text it belongs to; a sentence with counted parts has one more for each part."""
    found = {}
    for name, about in texts.items():
        parts = about["en"].get("parts", {}) if isinstance(about["en"], dict) else {}
        for one in [name] + ["%s_%s" % (name, part) for part in parts]:
            if one in found:
                raise Fault(LIST, 0, "two resources are called %s" % one)
            found[one] = name
    return found


def lookup(texts, calls):
    """The Kotlin file that finds the string of a `Localized("…")`: a JVM module cannot name a resource."""
    by_key = {about["key"]: name for name, about in texts.items()}
    faults, plain, filled = [], [], []
    words = {}
    for word, gives, at in calls:
        words.setdefault(word, at)
        about = texts.get(by_key.get(word))
        if about and gives != len(about["arguments"]):
            takes = ", ".join("a number" if kind == "count" else "a text" for kind in about["arguments"]) or "no number and no text"
            faults.append("%s: Localized(%s): this text takes %s" % (at, json.dumps(word, ensure_ascii=False), takes))
    for word, at in sorted(words.items()):
        name = by_key.get(word)
        about = texts.get(name)
        if not about:
            faults.append("%s: Localized(%s): not a text of the iPhone app or of %s" % (at, json.dumps(word, ensure_ascii=False), ANDROID))
            continue
        (filled if about["arguments"] else plain).append("        %s -> %s" % (kotlin_words.literal(word), found_in(name, about)))
    text = ("package com.plainbrowser.platform.strings\n\nimport android.content.Context\nimport android.content.pm.ApplicationInfo\n\n// %s\n\n"
            "/**\n * The words of a `Localized` of :core:browser-core, by its English text and its arguments, each an `Int` or a `String`\n"
            " * (`word.read(context::localizedString)`). The lint finds a text without a string, so nobody should see [missing]: a debuggable build\n"
            " * stops there, and any other shows the English text, which is better than a crash over one word.\n */\n"
            "fun Context.localizedString(english: String, arguments: List<Any>): String =\n"
            "    if (arguments.isEmpty()) when (english) {\n%s\n        else -> missing(english)\n    } else when (english) {\n%s\n"
            "        else -> missing(english)\n    }\n\n"
            "private fun Context.counted(plural: Int, count: Int): String = resources.getQuantityString(plural, count, count)\n\n"
            "private fun Context.missing(english: String): String {\n"
            "    if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) throw IllegalArgumentException(english)\n    return english\n}\n"
            % (HEAD.replace(", from", ",\n// from"), "\n".join(plain), "\n".join(filled)))
    return text, faults


def found_in(name, about):
    """The Kotlin that finds one text, with its arguments from the list `arguments`."""
    kinds, english = about["arguments"], about["en"]
    # The lint of Android compares %d with the type of what is given, so a number is given as one.
    given = ["arguments[%d]%s" % (at, " as Int" if kind == "count" else "") for at, kind in enumerate(kinds)]
    if isinstance(english, dict) and "sentence" not in english:
        if kinds == ["count"]:
            return "counted(R.plurals.%s, %s)" % (name, given[0])
        return "resources.getQuantityString(R.plurals.%s, %s, %s)" % (name, given[kinds.index("count")], ", ".join(given))
    if isinstance(english, dict):
        for part, forms in english["parts"].items():
            at = forms["argument"] - 1
            given[at] = "counted(R.plurals.%s_%s, %s)" % (name, part, given[at])
    return "getString(%s)" % ", ".join(["R.string." + name] + given)


def outputs(root):
    texts, ours, faults = android_texts(root)
    resource_names(texts)
    kotlin, more = lookup(texts, kotlin_words.localized(root, LOOKUP))
    files = {path: resources(texts, language) for language, path in FILES.items()}
    files[LOOKUP] = kotlin
    return texts, ours, files, faults + more


def make(root):
    _, _, files, faults = outputs(root)
    fault_list("strings", faults)
    for path, text in files.items():
        (root / path).parent.mkdir(parents=True, exist_ok=True)
        (root / path).write_text(text, encoding="utf-8")


def check(root, complete=False):
    texts, ours, files, faults = outputs(root)
    for path, text in files.items():
        if not (root / path).is_file() or (root / path).read_text(encoding="utf-8") != text:
            faults.append("%s is not what the generator writes: run tools/strings/strings.py make" % path)
    folder = root / MODULE
    faults += ["%s: :platform:strings holds only what the generator writes" % path.relative_to(root).as_posix()
               for path in sorted(folder.rglob("*")) if path.is_file() and path.name != ".DS_Store" and path.relative_to(root).as_posix() not in files]
    faults += kotlin_words.lint(root, set(files))
    names = resource_names(texts)
    used = {names[one] for one in kotlin_words.names(root, set(files)) if one in names}
    by_key = {about["key"]: name for name, about in texts.items()}
    used |= {by_key[word] for word, _, _ in kotlin_words.localized(root, LOOKUP) if word in by_key}
    unused = sorted(about["key"] for name, about in texts.items() if name not in used and about["from"] != "own")
    waiting = waits(ours)
    if complete:
        faults += ["%r: no code uses it, and nobody said why it is not on Android" % key for key in unused]
        faults += ["%r waits for the owner" % key for key in waiting]
    fault_list("strings", faults)
    return ("strings: %d texts of the iPhone app, %d changed for Android, %d not on Android; %d more of Android's own. "
            "Open: %d not used yet, %d wait for the owner"
            % (len(read_json(root / LIST)["strings"]), len(ours["changed"]), len(ours["not on Android"]), len(ours["own"]), len(unused), len(waiting)))


def waits(ours):
    return sorted(key for section in ("changed", "own") for key, about in ours[section].items() if about["owner"] == WAITS)


def owner(root):
    """A list to read: what iOS says, and what is proposed."""
    ours = read_json(root / ANDROID)
    lines = []
    for section in ("changed", "own"):
        for key, about in ours[section].items():
            if about["owner"] == WAITS:
                shown = [language + ": " + " / ".join(form for _, form in catalog.forms(about[language])) for language in catalog.LANGUAGES]
                lines += [key, *("    " + one for one in shown), "    why: " + about["reason"]]
    return "\n".join(lines)


def main():
    words = sys.argv[1:]
    here = Path(__file__).resolve().parents[2]
    try:
        if len(words) == 3 and words[0] == "write":
            write(Path(words[1]), Path(words[2]))
        elif words == ["make"]:
            make(here)
        elif words == ["owner"]:
            print(owner(here))
        elif words[:1] == ["check"]:
            complete = "--complete" in words
            rest = [word for word in words[1:] if word != "--complete"]
            if len(rest) > 1:
                print(__doc__.strip(), file=sys.stderr)
                return 2
            print(check(Path(rest[0]) if rest else here, complete))
        elif len(words) == 2 and words[0] == "make":
            make(Path(words[1]))
        else:
            print(__doc__.strip(), file=sys.stderr)
            return 2
    except (Fault, Faults) as wrong:
        print(wrong, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
