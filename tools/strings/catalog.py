"""Reads a text of the iPhone app and turns it into the Android form: arguments, names, escapes (docs/plan/01, 2.6).

A text is one of three forms, in both languages the same one:

    "Close Tab"                                             a plain text
    {"one": "%lld tab", "other": "%lld tabs"}               a count decides
    {"sentence": "%#@photos@, %#@videos@", "parts": {"photos": {"argument": 1, "one": "%arg Photo", "other": "%arg Photos"}, ..}}

The texts keep iOS's own placeholders everywhere but in the resource files. Whatever this file does not know is a Fault.
"""
import hashlib
import re
import sys
import unicodedata
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "parity"))
from source import Fault  # noqa: E402

CATALOGS = {"Localizable": "Localization/Localizable.xcstrings", "InfoPlist": "Plain/InfoPlist.xcstrings",
            "AppShortcuts": "Plain/AppShortcuts.xcstrings"}
LANGUAGES = ("en", "es")
# The keys that hold no word, by name: another key without Spanish is a mistake on iOS, and stops the generator.
NOTHING_TO_TRANSLATE = {" ", "%@", "%@ · %@", "%@ — ", "%@%@", "%@%@%@", "%@, %@", "%lld", "@", "@%@", "•"}
TOKEN = re.compile(r"\$\{\w+\}")            # ${applicationName} and ${url} in the texts for Siri and Shortcuts: arguments on Android
MARK = re.compile(r"%(?:(?:(\d+)\$)?(lld|@)|#@(\w+)@|(arg)|(%))")
TYPES = {"lld": "count", "@": "text"}
SLUG = 40


def name_of(key):
    """s_<slug>_<8 hex of the key's SHA-256>. The slug is only for the reader; the hash tells keys apart."""
    plain = unicodedata.normalize("NFKD", MARK.sub(" ", key)).encode("ascii", "ignore").decode().lower().replace("'", "")
    slug = re.sub(r"[^a-z0-9]+", "_", plain).strip("_")[:SLUG].strip("_")
    return "_".join(part for part in ("s", slug, hashlib.sha256(key.encode()).hexdigest()[:8]) if part)


def marks(text, where):
    """Splits a text: [str or (kind, number or part name)]. kind: count, text, part, arg or percent."""
    found, last, loose, numbered = [], 0, 0, False
    for mark in MARK.finditer(text):
        found.append(text[last:mark.start()])
        last = mark.end()
        number, kind, part, arg, percent = mark.groups()
        if kind:
            numbered = numbered or bool(number)
            loose += not number
            found.append((TYPES[kind], int(number) if number else loose))
        else:
            found.append(("part", part) if part else ("arg", 0) if arg else ("percent", 0))
    found.append(text[last:])
    if numbered and loose:
        raise Fault(where, 0, "some arguments have a number and some have none: %r" % text)
    held = [piece for piece in found if isinstance(piece, tuple)]
    if any("%" in piece for piece in found if isinstance(piece, str)) and held:
        raise Fault(where, 0, "a %% that is no argument this script knows, beside one that is: %r" % text)
    if held and all(kind == "percent" for kind, _ in held):
        raise Fault(where, 0, "%%%% in a text without arguments; iOS shows both signs: %r" % text)
    return found


def forms(text):
    """The parts of a text that are read on their own: [(label, str)]."""
    if isinstance(text, str):
        return [("", text)]
    if "sentence" in text:
        return [("sentence", text["sentence"])] + [("%s, %s" % (part, form), about[form])
                                                   for part, about in sorted(text["parts"].items()) for form in ("one", "other")]
    return [("one", text["one"]), ("other", text["other"])]


def arguments(text, where):
    """What the code hands over, in order: ["count", "text"]. Every form of a text takes the same."""
    parts = text.get("parts", {}) if isinstance(text, dict) else {}
    seen = {}

    def add(number, kind):
        if seen.setdefault(number, kind) != kind:
            raise Fault(where, 0, "argument %d is a %s and a %s" % (number, seen[number], kind))

    answers = []
    for label, form in forms(text):
        held = [piece for piece in marks(form, where) if isinstance(piece, tuple) and piece[0] != "percent"]
        inside = label.partition(", ")[0] if label.partition(", ")[2] else None
        if inside in parts:
            if held != [("arg", 0)]:
                raise Fault(where, 0, "the counted part %s holds its count once, as %%arg, and nothing else: %r" % (inside, form))
            continue
        if any(kind == "arg" for kind, _ in held):
            raise Fault(where, 0, "%%arg outside a counted part: %r" % form)
        seen = {}
        for kind, number in held:
            if kind == "part":
                if number not in parts:
                    raise Fault(where, 0, "the counted part %s is not there: %r" % (number, form))
                kind, number = "count", parts[number]["argument"]
            add(number, kind)
        answers.append(dict(seen))
    if any(answer != answers[0] for answer in answers):
        raise Fault(where, 0, "one and other do not take the same arguments")
    used = {piece[1] for piece in marks(text["sentence"], where) if isinstance(piece, tuple) and piece[0] == "part"} if parts else set()
    if used != set(parts):
        raise Fault(where, 0, "a counted part that the sentence does not hold: %s" % ", ".join(sorted(set(parts) - used)))
    if sorted(answers[0]) != list(range(1, len(answers[0]) + 1)):
        raise Fault(where, 0, "the arguments are not 1, 2, 3 and so on: %r" % forms(text)[0][1])
    found = [answers[0][number] for number in sorted(answers[0])]
    if isinstance(text, dict) and not parts and found.count("count") != 1:
        raise Fault(where, 0, "a count decides between one and other, so there is exactly one count")
    return found


def uses(text, where):
    """[(label, every argument of that form as often as it stands there)], in no order: a language may put them where it wants."""
    return [(label, sorted(piece for piece in marks(form, where) if isinstance(piece, tuple) and piece[0] != "percent"))
            for label, form in forms(text)]


def same_arguments(texts, where):
    """The arguments of a text in every language it has. A difference is a Fault: on Android it would crash."""
    found = {language: arguments(text, where) for language, text in texts.items()}
    if len({tuple(one) for one in found.values()}) > 1:
        raise Fault(where, 0, "English takes %s and Spanish %s" % tuple(", ".join(found[one]) or "nothing" for one in LANGUAGES))
    said = {language: dict(uses(text, where)) for language, text in texts.items()}
    for label, held in said["en"].items():
        for language in said:
            if said[language].get(label, held) != held:
                raise Fault(where, 0, "Spanish does not say each argument as often as English does: %r" % dict(forms(texts[language]))[label])
    stars = {language: [re.findall(r"\*+", form) for _, form in forms(text)] for language, text in texts.items()}
    if any(len(one) % 2 for every in stars.values() for one in every):
        raise Fault(where, 0, "a styled word without its second *")
    if len({str([sorted(one) for one in every]) for every in stars.values() if len(every) == len(stars["en"])}) > 1:
        raise Fault(where, 0, "English and Spanish do not style the same number of words")
    return found["en"]


def android(form):
    """One form as Java's formatter wants it: %1$s and %2$,d (iOS groups the thousands of a count).
    A counted part is a finished text, so it goes in as %1$s."""
    def write(piece, parts):
        if isinstance(piece, str):
            return piece
        kind, number = piece
        return {"part": "%%%s$s" % parts.get(number), "arg": "%1$,d", "percent": "%%", "count": "%%%s$,d" % number, "text": "%%%s$s" % number}[kind]

    def one(text, parts):
        return "".join(write(piece, parts) for piece in marks(text, "text"))

    if isinstance(form, str):
        return one(form, {})
    if "sentence" in form:
        numbers = {part: about["argument"] for part, about in form["parts"].items()}
        return {"sentence": one(form["sentence"], numbers),
                "parts": {part: {"one": one(about["one"], {}), "other": one(about["other"], {})} for part, about in form["parts"].items()}}
    return {"one": one(form["one"], {}), "other": one(form["other"], {})}


def escape(text):
    """The text between two tags of a resource file, so that aapt2 gives back exactly these characters.

    aapt2 makes one space of many, takes the ones at the ends away, and reads ' " \\ and a first @ or ? as its own signs. Spaces
    it would touch, and characters a reader cannot see, are written by number.
    """
    out = []
    for at, here in enumerate(text):
        before, after = text[at - 1:at], text[at + 1:at + 2]
        if here in "'\"\\" or (here in "@?" and not at):
            out.append("\\" + here)
        elif here == "\n":
            out.append("\\n")
        elif here == " " and before and after and not before.isspace() and not after.isspace():
            out.append(here)
        elif here.isspace() or unicodedata.category(here) in ("Cc", "Cf", "Zs", "Zl", "Zp"):
            if ord(here) > 0xffff:
                raise ValueError("a sign beyond \\uffff that nobody can see: %r" % text)
            out.append("\\u%04x" % ord(here))
        else:
            out.append({"&": "&amp;", "<": "&lt;", ">": "&gt;"}.get(here, here))
    return "".join(out)


def read(data, catalog):
    """The entries of one String Catalog: {name: {catalog, key, comment, arguments, en, es}}."""
    path = CATALOGS[catalog]

    def known(value, where, *names):
        if not isinstance(value, dict) or set(value) - set(names):
            raise Fault(where, 0, "a form this script does not know: %s" % ", ".join(sorted(value)) if isinstance(value, dict) else repr(value))
        return value

    def unit(value, where):
        known(value, where, "stringUnit")
        held = known(value["stringUnit"], where, "state", "value")
        if held["state"] != "translated":
            raise Fault(where, 0, "the state is %s, not translated" % held["state"])
        return held["value"]

    def plural(value, where):
        known(value, where, "plural")
        if set(value["plural"]) != {"one", "other"}:
            raise Fault(where, 0, "the forms are %s, not one and other" % ", ".join(sorted(value["plural"])))
        return {form: unit(value["plural"][form], where) for form in ("one", "other")}

    def text(value, where):
        known(value, where, "stringUnit", "variations", "substitutions")
        if "variations" in value:
            known(value, where, "variations")
            return plural(value["variations"], where)
        whole = unit({"stringUnit": value["stringUnit"]}, where)
        if "substitutions" not in value:
            return whole
        parts = {}
        for part, about in value["substitutions"].items():
            known(about, where, "argNum", "formatSpecifier", "variations")
            if about["formatSpecifier"] != "lld" or not re.fullmatch(r"[a-z]\w*", part):
                raise Fault(where, 0, "the counted part %s is not a whole number (lld)" % part)
            parts[part] = {"argument": about["argNum"], **plural(about["variations"], where)}
        return {"sentence": whole, "parts": parts}

    known(data, path, "sourceLanguage", "strings", "version")
    if data["sourceLanguage"] != "en" or data["version"] != "1.0":
        raise Fault(path, 0, "not an English catalog of version 1.0")
    entries = {}
    for key, about in data["strings"].items():
        where = "%s: %r" % (path, key)
        known(about, where, "comment", "extractionState", "localizations")
        if about.get("extractionState", "manual") != "manual":
            raise Fault(where, 0, "its state is %s: iOS has not settled it" % about["extractionState"])
        held = known(about.get("localizations", {}), where, *LANGUAGES)
        texts = {language: text(held[language], where) for language in LANGUAGES if language in held}
        texts.setdefault("en", key)
        tokens = list(dict.fromkeys(TOKEN.findall(key)))
        if any(TOKEN.search(form) for one in texts.values() for _, form in forms(one)):
            texts = {language: numbered(one, tokens, where) for language, one in texts.items()}
        if "es" not in texts and key not in NOTHING_TO_TRANSLATE:
            raise Fault(where, 0, "no Spanish, and it is not one of the %d keys with nothing to translate" % len(NOTHING_TO_TRANSLATE))
        if "es" in texts and key in NOTHING_TO_TRANSLATE:
            raise Fault(where, 0, "it has Spanish now: take it off the list of keys with nothing to translate")
        entries[name_of(key)] = entry(catalog, key, texts, about.get("comment"), where)
    if len(entries) != len(data["strings"]):
        raise Fault(path, 0, "two keys have one name")
    return entries


def numbered(text, tokens, where):
    """A text with ${..} in it: each becomes an argument, numbered as in the key."""
    if not isinstance(text, str) or "%" in text or not set(TOKEN.findall(text)) <= set(tokens):
        raise Fault(where, 0, "${..} in a form this script does not know: %r" % (text,))
    return TOKEN.sub(lambda token: "%%%d$@" % (tokens.index(token[0]) + 1), text)


def entry(catalog, key, texts, comment, where):
    """One text with what the rest needs to know of it. Where only Spanish has forms, English says the same for each."""
    if "es" in texts and isinstance(texts["en"], str) and isinstance(texts["es"], dict) and "one" in texts["es"]:
        texts["en"] = {"one": texts["en"], "other": texts["en"]}
    if "es" in texts and shape(texts["en"]) != shape(texts["es"]):
        raise Fault(where, 0, "English and Spanish do not have the same forms")
    made = {"catalog": catalog, "key": key, "arguments": same_arguments(texts, where), **texts}
    if comment:
        made["comment"] = comment
    return made


def shape(text):
    if isinstance(text, str):
        return "text"
    return sorted((part, about["argument"]) for part, about in text["parts"].items()) if "sentence" in text else "count"
