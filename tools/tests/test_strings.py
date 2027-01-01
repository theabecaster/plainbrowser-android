"""tools/strings/: the iPhone app's words as Android resources, and the lints around them.

The first half works on the pinned catalogs. It shows every text twice: as iOS would, read from the catalog by the few lines below, and as
Android would, read from the generated files by an unescape and a formatter that share nothing with the generator.
"""
import json
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TOOL = ROOT / "tools/strings/strings.py"
RES = "platform/strings/src/main/res/%s/strings.xml"
LOOKUP = "platform/strings/src/main/kotlin/com/plainbrowser/platform/strings/LocalizedStrings.kt"
COUNTS = (0, 1, 2, 5, 21, 1_000_000)
TABS = ("Its %lld open tabs, archived tabs, history, favorites, logins and site data go too. This can't be undone.")
COUNTED = {"%lld Photos, %lld Videos", "%lld addresses, %lld cards", "From %lld pages, written on this %@", TABS,
           "Messages and the key on this %@ are deleted. %lld unsent messages are deleted.",
           "Messages on this %@ are deleted. %lld unsent messages are deleted."}
NO_WORDS = {" ", "%@", "%@ · %@", "%@ — ", "%@%@", "%@%@%@", "%@, %@", "%lld", "@", "@%@", "•"}


def catalog(name="Localizable"):
    return json.loads((ROOT / "contract/strings" / (name + ".xcstrings")).read_text())["strings"]


# --- what the iPhone shows ---

def said(value):
    """A count as iOS writes it with the phone's language and region, here one that groups by commas: measured on 27.2 with String(localized:)."""
    return f"{value:,}" if isinstance(value, int) else str(value)


def ios_format(text, arguments):
    loose = iter(arguments)
    return re.sub(r"%(?:(\d)\$)?(?:lld|@)", lambda mark: said(arguments[int(mark[1]) - 1] if mark[1] else next(loose)), text)


def ios(key, about, language, arguments):
    """The iPhone's text: the form for the count, "other" where the catalog has none for it, and the key where English has nothing."""
    held = about.get("localizations", {}).get(language)
    if re.search(r"\$\{\w+\}", key):          # Apple's Shortcuts app puts the value in
        return re.sub(r"\$\{\w+\}", lambda _: arguments[0], held["stringUnit"]["value"] if held else key)
    if held is None:
        return ios_format(key, arguments)

    def form(plural, count):
        return plural["plural"]["one" if count == 1 else "other"]["stringUnit"]["value"]

    if "variations" in held:
        return ios_format(form(held["variations"], next(one for one in arguments if isinstance(one, int))), arguments)
    text = held["stringUnit"]["value"]
    for name, part in held.get("substitutions", {}).items():
        count = arguments[part["argNum"] - 1]
        text = text.replace("%%#@%s@" % name, form(part["variations"], count).replace("%arg", said(count)))
    if arguments or "substitutions" in held:
        return ios_format(text, arguments)
    return text


# --- what Android shows ---

def aapt(text):
    """aapt2's reading of the characters between two tags."""
    out, at, space = [], 0, True
    while at < len(text):
        here = text[at]
        if here == "\\":
            mark = text[at + 1]
            out.append({"n": "\n", "t": "\t"}.get(mark, mark) if mark != "u" else chr(int(text[at + 2:at + 6], 16)))
            at, space = at + (6 if mark == "u" else 2), False
            continue
        if here in "'\"" or (here in "@?" and not at):
            raise AssertionError("%r is not escaped in %r" % (here, text))
        if here.isspace():
            if not space:
                out.append(" ")
            space = True
        else:
            out.append(here)
            space = False
        at += 1
    whole = "".join(out)
    return whole[:-1] if space and whole and not text.endswith("\\u0020") else whole


def java(text, arguments):
    def one(mark):
        if mark[0] == "%%":
            return "%"
        value = arguments[int(mark[1]) - 1]
        if (mark[3] == "d") != isinstance(value, int) or (mark[2] and mark[3] != "d"):
            raise AssertionError("%r gets %r" % (text, value))
        return f"{value:,}" if mark[2] else str(value)
    if re.search(r"%(?!%|\d+\$(?:s|,?d))", text.replace("%%", "")):
        raise AssertionError("Java's formatter would stop at %r" % text)
    return re.sub(r"%(?:%|(\d+)\$(,?)([sd]))", one, text)


def quantity(language, count):
    """CLDR 48, cardinal, whole numbers. Android asks ICU for this."""
    if count == 1:
        return "one"
    return "many" if language == "es" and count and count % 1_000_000 == 0 else "other"


class Resources:
    def __init__(self, root, language):
        self.language, self.strings, self.plurals, self.marks = language, {}, {}, {}
        for found in ET.parse(root / (RES % {"en": "values", "es": "values-es"}[language])).getroot():
            if found.tag == "string":
                self.strings[found.get("name")] = aapt(found.text or "")
                self.marks[found.get("name")] = {mark: found.get(mark) for mark in ("translatable", "formatted") if found.get(mark)}
            else:
                self.plurals[found.get("name")] = {item.get("quantity"): aapt(item.text or "") for item in found}

    def show(self, name, arguments, parts=None):
        """What getString and getQuantityString give, the counted parts first."""
        if name in self.plurals:
            count = next(one for one in arguments if isinstance(one, int))
            return java(self.plurals[name][quantity(self.language, count)], arguments)
        ready = list(arguments)
        for part, number in (parts or {}).items():
            count = arguments[number - 1]
            ready[number - 1] = java(self.plurals["%s_%s" % (name, part)][quantity(self.language, count)], [count])
        return java(self.strings[name], ready) if ready else self.strings[name]


class Pinned(unittest.TestCase):
    """Android's files as they are generated without android.json: the words of iOS alone."""

    @classmethod
    def setUpClass(cls):
        folder = tempfile.TemporaryDirectory()
        cls.addClassCleanup(folder.cleanup)
        cls.root = Path(folder.name)
        (cls.root / "contract/generated").mkdir(parents=True)
        shutil.copy(ROOT / "contract/generated/strings.json", cls.root / "contract/generated/strings.json")
        cls.list = json.loads((cls.root / "contract/generated/strings.json").read_text())
        cls.names = {about["key"]: name for name, about in cls.list["strings"].items()}
        sys.path.insert(0, str(TOOL.parent))
        from strings import APPLE
        ours = {about["key"]: "test" for about in cls.list["strings"].values() if APPLE.search(json.dumps([about["en"], about.get("es")]))}
        (cls.root / "tools/strings").mkdir(parents=True)
        (cls.root / "tools/strings/android.json").write_text(json.dumps({"changed": {}, "own": {}, "not on Android": {}, "Apple's own": ours}))
        done = subprocess.run([sys.executable, TOOL, "make", cls.root], capture_output=True, text=True)
        if done.returncode:
            raise AssertionError(done.stderr)
        cls.made = {language: Resources(cls.root, language) for language in ("en", "es")}

    def same(self, name, key, about):
        """Every form of one text, in every language it has."""
        kinds = self.list["strings"][name]["arguments"]
        held = about.get("localizations", {})
        parts = {part: one["argNum"] for part, one in held.get("en", {}).get("substitutions", {}).items()}
        for language in ("en", "es") if "es" in held else ("en",):
            for count in COUNTS:
                for other in COUNTS if kinds.count("count") > 1 else (3,):
                    counts = iter((count, other))
                    arguments = [next(counts) if kind == "count" else "Ana%d's 50%%" % at for at, kind in enumerate(kinds)]
                    with self.subTest(key=key, language=language, arguments=arguments):
                        self.assertEqual(self.made[language].show(name, arguments, parts), ios(key, about, language, arguments))
                if "count" not in kinds:
                    break

    def test_every_text_says_what_the_iphone_says(self):
        for key, about in catalog().items():
            self.same(self.names[key], key, about)

    def test_the_numbers_of_the_plan(self):
        self.assertEqual(self.list["counts"], {"Localizable": 1617, "with Spanish": 1606, "nothing to translate": 11, "plurals": 49,
                                               "with a counted part": 6, "InfoPlist": 7, "AppShortcuts": 12})

    def test_all_49_plurals(self):
        plurals = {key: about for key, about in catalog().items() if '"plural"' in json.dumps(about)}
        self.assertEqual(len(plurals), 49)
        for key, about in plurals.items():
            name = self.names[key]
            self.same(name, key, about)
            for one in [name] if name in self.made["en"].plurals else [each for each in self.made["en"].plurals if each.startswith(name)]:
                self.assertEqual(set(self.made["en"].plurals[one]), {"one", "other"}, key)
                self.assertEqual(set(self.made["es"].plurals[one]), {"one", "many", "other"}, key)
                self.assertEqual(self.made["es"].plurals[one]["many"], self.made["es"].plurals[one]["other"], key)

    def test_the_six_sentences_with_a_counted_part(self):
        found = {key for key, about in catalog().items() if '"substitutions"' in json.dumps(about)}
        self.assertEqual(found, COUNTED)
        for key in found:
            name = self.names[key]
            self.assertIn(name, self.made["en"].strings)
            self.same(name, key, catalog()[key])
        name = self.names["%lld Photos, %lld Videos"]
        parts = {"photos": 1, "videos": 2}
        self.assertEqual(self.made["en"].show(name, [1, 2], parts), "1 Photo, 2 Videos")
        self.assertEqual(self.made["es"].show(name, [3, 1], parts), "3 fotos, 1 video")
        name = self.names["Messages on this %@ are deleted. %lld unsent messages are deleted."]
        self.assertEqual(self.made["es"].show(name, ["iPhone", 1], {"unsent": 2}),
                         "Se eliminan los mensajes de este iPhone. Se elimina 1 mensaje sin enviar.")

    def test_one_count_inside_other_words(self):
        name = self.names[TABS]
        self.assertEqual(self.list["strings"][name]["arguments"], ["count"])
        self.assertEqual([one for one in self.made["en"].plurals if one.startswith(name)], [name + "_tabs"])
        self.assertEqual(self.made["en"].show(name, [1], {"tabs": 1}),
                         "Its 1 open tab, archived tabs, history, favorites, logins and site data go too. This can't be undone.")
        self.assertEqual(self.made["es"].show(name, [1], {"tabs": 1}), "También se eliminan su 1 pestaña abierta, las archivadas, el historial, "
                         "los favoritos, los inicios de sesión y los datos de sitios. No se puede deshacer.")
        self.assertIn("eliminan sus 1,000,000 pestañas abiertas, las", self.made["es"].show(name, [1_000_000], {"tabs": 1}))

    def test_the_eleven_keys_with_nothing_to_translate(self):
        found = {key for key, about in catalog().items() if "es" not in about.get("localizations", {})}
        self.assertEqual(found, NO_WORDS)
        for key in found:
            name = self.names[key]
            self.assertEqual(self.made["en"].marks[name].get("translatable"), "false", key)
            self.assertNotIn(name, self.made["es"].strings)
        marked = [name for name, marks in self.made["en"].marks.items() if "translatable" in marks]
        self.assertEqual(len(marked), 11)
        self.assertEqual(self.made["en"].strings[self.names["%@ — "]], "%1$s — ")
        self.assertEqual(self.made["en"].strings[self.names[" "]], " ")

    def test_signs_that_android_reads_as_its_own(self):
        raw = (self.root / (RES % "values")).read_text()
        for key, written in {"@": r"\@", "@%@": r"\@%1$s", " ": r"\u0020", "%@ — ": r"%1$s —\u0020", "%lld\nleft": r"%1$,d\nleft",
                             "%@ can't": r"%1$s can\'t", "Settings › Apple Intelligence & Siri": "Settings › Apple Intelligence &amp; Siri",
                             "Packages, *tracked*": "Packages, *tracked*", "%@ named the group “%@”.": "%1$s named the group “%2$s”."}.items():
            self.assertRegex(raw, r'<string name="%s"[^>]*>%s</string>' % (self.names[key], re.escape(written)))
        for key in ("MEGA SALE · 70% OFF", "https://example.com/search?q=%s"):
            self.assertEqual(self.made["en"].marks[self.names[key]], {"formatted": "false"})
            self.assertEqual(self.made["es"].strings[self.names[key]], catalog()[key]["localizations"]["es"]["stringUnit"]["value"])

    def test_permission_texts_and_phrases(self):
        for file, change in (("InfoPlist", str), ("AppShortcuts", lambda text: text.replace("${applicationName}", "Plain"))):
            for key, about in catalog(file).items():
                name = self.names[key]
                for language in ("en", "es"):
                    text = about["localizations"].get(language, {"stringUnit": {"value": key}})["stringUnit"]["value"]
                    self.assertEqual(self.made[language].show(name, ["Plain"] if file == "AppShortcuts" else []), change(text))

    def test_names_are_the_plans(self):
        import hashlib
        for name, about in self.list["strings"].items():
            self.assertRegex(name, r"^s(_[a-z0-9_]+)?_%s$" % hashlib.sha256(about["key"].encode()).hexdigest()[:8])
        self.assertEqual(self.names["Settings"][:11], "s_settings_")


def unit(text, state="translated"):
    return {"stringUnit": {"state": state, "value": text}}


def forms(one, other):
    return {"variations": {"plural": {"one": unit(one), "other": unit(other)}}}


def part(number, one, other, kind="lld"):
    return {"argNum": number, "formatSpecifier": kind, **forms(one, other)}


SMALL = {
    "Close Tab": {"localizations": {"es": unit("Cerrar pestaña")}},
    "Settings": {"localizations": {"es": unit("Configuración")}},
    "On your iPhone": {"localizations": {"es": unit("En tu iPhone")}},
    "Bring it to %@": {"localizations": {"es": unit("Llévalo a %@")}},
    "%lld tabs": {"localizations": {"en": forms("%lld tab", "%lld tabs"), "es": forms("%lld pestaña", "%lld pestañas")}},
}
EMPTY = {"changed": {}, "own": {}, "not on Android": {}, "Apple's own": {}}
PHONE = {"ios": {"en": "On your iPhone", "es": "En tu iPhone"}, "en": "On your phone", "es": "En tu teléfono", "reason": "another phone", "owner": "proposed"}


class Case(unittest.TestCase):
    """A small iOS tree and Android repo, and the tool run on them."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.ios, self.root = Path(folder.name, "ios"), Path(folder.name, "android")
        self.strings = json.loads(json.dumps(SMALL))
        self.android = json.loads(json.dumps(EMPTY))
        self.android["changed"]["On your iPhone"] = dict(PHONE)

    def put(self, path, text):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def run_tool(self, *args):
        return subprocess.run([sys.executable, TOOL, *args], capture_output=True, text=True)

    def write(self):
        for path, strings in (("Localization/Localizable", self.strings), ("Plain/InfoPlist", {}), ("Plain/AppShortcuts", {})):
            self.put(self.ios / (path + ".xcstrings"), json.dumps({"sourceLanguage": "en", "strings": strings, "version": "1.0"}))
        (self.root / "contract/generated").mkdir(parents=True, exist_ok=True)
        return self.run_tool("write", self.ios, self.root / "contract/generated/strings.json")

    def refuses(self, key, about, *words):
        """The generator stops at this entry and writes nothing."""
        before, self.strings = self.strings, {**self.strings, key: about}
        shutil.rmtree(self.root, ignore_errors=True)
        done = self.write()
        self.strings = before
        self.assertEqual(done.returncode, 1, key)
        self.assertNotIn("Traceback", done.stderr)
        for word in words:
            self.assertIn(word, done.stderr)
        self.assertFalse((self.root / "contract/generated/strings.json").exists())

    def ready(self):
        """Everything written and fresh."""
        done = self.write()
        self.assertEqual(done.returncode, 0, done.stderr)
        self.put(self.root / "tools/strings/android.json", json.dumps(self.android))
        return self.run_tool("make", self.root)

    def passes(self, *words):
        made = self.ready()
        self.assertEqual(made.returncode, 0, made.stderr)
        done = self.run_tool("check", self.root)
        self.assertEqual(done.returncode, 0, done.stderr)
        for word in words:
            self.assertIn(word, done.stdout)

    def fails(self, *words, make=True, args=()):
        """check fails and says why; where make can run, it runs first, so only the lint is to blame."""
        if make:
            self.ready()
        done = self.run_tool("check", *args, self.root)
        self.assertEqual(done.returncode, 1, done.stdout)
        self.assertNotIn("Traceback", done.stderr)
        for word in words:
            self.assertIn(word, done.stderr)

    def resource(self, language, key):
        found = json.loads((self.root / "contract/generated/strings.json").read_text())["strings"]
        name = next(name for name, about in found.items() if about["key"] == key)
        return name, Resources(self.root, language)


class Generator(Case):
    def test_a_text_without_spanish(self):
        self.refuses("Open", {}, "'Open'", "no Spanish")
        self.refuses("%@ / %@", {}, "nothing to translate")
        self.refuses("•", {"localizations": {"es": unit("•")}}, "it has Spanish now")

    def test_spanish_that_is_not_settled(self):
        self.refuses("Open", {"localizations": {"es": unit("Abrir", "needs_review")}}, "needs_review")
        self.refuses("Open", {"extractionState": "stale", "localizations": {"es": unit("Abrir")}}, "stale")

    def test_arguments_that_differ_between_the_languages(self):
        for key, spanish in {"%@ is here": "Está aquí", "Hi %@": "Hola %lld", "%@ and %@": "%1$@ y %1$@", "Now": "Ahora %@"}.items():
            self.refuses(key, {"localizations": {"es": unit(spanish)}}, "Spanish")

    def test_arguments_that_one_language_says_twice(self):
        self.refuses("%1$@ is", {"localizations": {"es": unit("%1$@ y %1$@")}}, "as often")
        self.refuses("%1$@ and %1$@", {"localizations": {"es": unit("%1$@")}}, "as often")
        self.refuses("%1$@: %2$lld", {"localizations": {"en": forms("%1$@: %2$lld", "%1$@: %2$lld"),
                                                       "es": forms("%1$@: %2$lld", "%1$@, %1$@: %2$lld")}}, "as often")
        self.strings["%1$@ and %1$@ of %2$@"] = {"localizations": {"es": unit("%2$@: %1$@ y %1$@")}}
        self.passes()

    def test_the_order_may_differ(self):
        self.strings["%@ from %lld"] = {"localizations": {"es": unit("De %2$lld, %1$@")}}
        self.passes()
        for language, text in (("en", "Ana from 3"), ("es", "De 3, Ana")):
            name, made = self.resource(language, "%@ from %lld")
            self.assertEqual(made.show(name, ["Ana", 3]), text)

    def test_marks_it_does_not_know(self):
        for text in ("%d tabs %@", "%.2f %@", "%@ is 50% of it", "%1$@ and %@", "100%% sure", "%2$@ alone"):
            self.refuses(text, {"localizations": {"es": unit(text)}})
        self.strings["100% wool"] = {"localizations": {"es": unit("100% lana")}}
        self.passes()

    def test_plurals_in_another_form(self):
        spanish = forms("%lld gato", "%lld gatos")
        self.refuses("%lld cats", {"localizations": {"es": {"variations": {"plural": {"other": unit("%lld gatos")}}}}}, "not one and other")
        self.refuses("%lld cats", {"localizations": {"es": {"variations": {"device": {"iphone": unit("%lld gatos")}}}}}, "device")
        self.refuses("%lld cats", {"localizations": {"en": forms("a cat", "%lld cats"), "es": spanish}}, "same arguments")
        self.refuses("%@ cats", {"localizations": {"en": forms("%@ cat", "%@ cats"), "es": forms("%@ gato", "%@ gatos")}}, "exactly one count")
        self.refuses("%lld cats", {"localizations": {"en": forms("%lld cat", "%lld cats"), "es": unit("%lld gatos")}}, "same forms")

    def test_english_without_forms_says_the_same_for_every_count(self):
        self.strings["%lld hours"] = {"localizations": {"es": forms("%lld hora", "%lld horas")}}
        self.passes()
        name, made = self.resource("en", "%lld hours")
        self.assertEqual([made.show(name, [count]) for count in (1, 2)], ["1 hours", "2 hours"])

    def test_counted_parts_in_another_form(self):
        def sentence(text, **parts):
            return {**unit(text), "substitutions": parts}
        good = sentence("%#@cats@ here", cats=part(1, "%arg cat", "%arg cats"))
        for wrong, word in ((sentence("%#@cats@ here", cats=part(1, "a cat", "%arg cats")), "%arg"),
                            (sentence("%#@cats@ here", cats=part(1, "%arg cat", "%arg cats", "@")), "lld"),
                            (sentence("%#@dogs@ here", cats=part(1, "%arg cat", "%arg cats")), "dogs"),
                            (sentence("Cats here", cats=part(1, "%arg cat", "%arg cats")), ""),
                            (sentence("%#@cats@ here", cats=part(2, "%arg cat", "%arg cats")), "")):
            self.refuses("%lld cats here", {"localizations": {"en": good, "es": wrong}}, word)

    def test_styled_words(self):
        self.refuses("Pick *one*", {"localizations": {"es": unit("Elige *uno")}}, "second *")
        self.refuses("Pick *one*", {"localizations": {"es": unit("Elige uno")}}, "style")
        self.strings["Pick *one* now"] = {"localizations": {"es": unit("*Ahora* elige uno")}}
        self.passes()

    def test_signs_nobody_sees(self):
        text = "'a' \"b\" \\n  two\u00a0hard\u202fones\u200b <b>&amp;\ttab \n end "
        self.strings["odd"] = {"localizations": {"en": unit(text), "es": unit("?" + text)}}
        self.passes()
        for language, wanted in (("en", text), ("es", "?" + text)):
            name, made = self.resource(language, "odd")
            self.assertEqual(made.strings[name], wanted)
        raw = (self.root / (RES % "values")).read_text()
        for written in (r"\u00a0", r"\u202f", r"\u200b", r"\u0009", r"\u0020\u0020", r"\\n"):
            self.assertIn(written, raw)

    def test_a_token_of_shortcuts_is_an_argument(self):
        self.strings["Open ${url} in ${app}"] = {"localizations": {"es": unit("En ${app}, abrir ${url}")}}
        self.passes()
        name, made = self.resource("es", "Open ${url} in ${app}")
        self.assertEqual(made.show(name, ["a.com", "Plain"]), "En Plain, abrir a.com")
        self.refuses("Open ${url}", {"localizations": {"es": unit("Abrir ${uri}")}}, "${..}")


class AndroidWords(Case):
    def test_a_changed_text_is_what_the_app_says(self):
        self.passes("1 changed for Android", "1 wait for the owner")
        name, made = self.resource("es", "On your iPhone")
        self.assertEqual(made.strings[name], "En tu teléfono")

    def test_a_word_of_apples(self):
        self.android["changed"] = {}
        self.fails("'On your iPhone' says iPhone")
        self.android["Apple's own"]["On your iPhone"] = "a real iPhone"
        self.passes()
        self.android["Apple's own"]["Close Tab"] = "why"
        self.fails("names nothing of Apple's")

    def test_a_word_of_apples_in_spanish_or_in_our_own_text(self):
        self.android["changed"]["On your iPhone"]["es"] = "En tu iPhone, sí"
        self.fails("says iPhone")
        self.android["changed"]["On your iPhone"]["es"] = "En tu teléfono"
        self.android["own"]["lock"] = {"en": "Use Face ID", "es": "Usa Face ID", "reason": "r", "owner": "yes"}
        self.fails("'lock' says Face ID")

    def test_not_on_android(self):
        self.android["changed"] = {}
        out = {"ios": PHONE["ios"], "reason": "no such line"}
        self.android["not on Android"]["On your iPhone"] = out
        self.passes("1 not on Android")
        self.assertNotIn("iPhone", (self.root / (RES % "values")).read_text())
        self.android["not on Android"]["On your iPhone"] = {**out, "reason": " "}
        self.fails("On your iPhone", "none empty")
        self.android["not on Android"]["On your iPhone"] = "no such line"
        self.fails("On your iPhone", "none empty")

    def test_ios_changed_under_an_exclusion(self):
        self.android["changed"] = {}
        self.android["not on Android"]["On your iPhone"] = {"ios": PHONE["ios"], "reason": "no such line"}
        self.passes()
        self.strings["On your iPhone"] = {"localizations": {"es": unit("En tu nuevo iPhone")}}
        self.fails("not on Android: 'On your iPhone' is not what it was on iOS", "En tu nuevo iPhone")
        self.strings["On your iPhone"] = {"localizations": {"en": unit("On your new iPhone"), "es": unit("En tu iPhone")}}
        self.fails("not on Android: 'On your iPhone' is not what it was on iOS", "On your new iPhone")

    def test_ios_changed_under_our_text(self):
        self.strings["On your iPhone"] = {"localizations": {"es": unit("En tu nuevo iPhone")}}
        self.fails("is not what it was on iOS", "En tu nuevo iPhone")
        del self.strings["On your iPhone"]
        self.fails("no text of the iPhone app (any more)")

    def test_a_changed_text_that_does_not_fit(self):
        entry = self.android["changed"]["On your iPhone"]
        for change, word in (({"en": "On your %@", "es": "En tu %@"}, "does not take the arguments"), ({"es": "En tu %@"}, "Spanish"),
                             ({"reason": ""}, "none empty"), ({"en": "On your iPhone", "es": "En tu iPhone"}, "says the same")):
            self.android["changed"]["On your iPhone"] = {**entry, **change}
            self.fails(word)

    def test_our_own_texts(self):
        self.android["own"]["word"] = {"en": "phone", "es": "teléfono", "reason": "r", "owner": "yes"}
        self.passes("1 more of Android's own")
        self.assertIn(">teléfono<", (self.root / (RES % "values-es")).read_text())
        self.android["own"] = {"Close Tab": {"en": "Close", "es": "Cerrar", "reason": "r", "owner": "yes"}}
        self.fails("belongs under changed")


class Lints(Case):
    def setUp(self):
        super().setUp()
        self.passes("5 not used yet")
        self.name = json.loads((self.root / "contract/generated/strings.json").read_text())["strings"]
        self.name = {about["key"]: name for name, about in self.name.items()}

    def kotlin(self, body, path="ui/shell/src/main/kotlin/Shell.kt"):
        self.put(self.root / path, "package a\n" + body + "\n")

    def test_a_file_edited_by_hand(self):
        for path in (RES % "values", RES % "values-es", LOOKUP):
            with self.subTest(path):
                before = (self.root / path).read_text()
                self.put(self.root / path, before.replace("Cerrar", "Cierra").replace("Close", "Shut").replace("else ->", "else  ->"))
                self.fails(path, "make", make=False)
                self.put(self.root / path, before)
        self.put(self.root / (RES % "values-fr"), "<resources/>")
        self.fails("holds only what the generator writes", make=False)

    def test_android_json_edited_without_make(self):
        self.android["changed"]["On your iPhone"]["en"] = "On this phone"
        self.put(self.root / "tools/strings/android.json", json.dumps(self.android))
        self.fails("run tools/strings/strings.py make", make=False)

    def test_use_is_counted_and_a_release_wants_all(self):
        self.kotlin("val a = R.string.%s // R.string.%s\nval b = R.plurals.%s" % (self.name["Close Tab"], self.name["Settings"], self.name["%lld tabs"]))
        self.passes("3 not used yet")
        self.put(self.root / "ui/shell/src/main/res/xml/x.xml", '<a android:label="@string/%s"/>' % self.name["Bring it to %@"])
        self.passes("2 not used yet")
        self.fails("'Settings': no code uses it", "'On your iPhone' waits for the owner", args=["--complete"])
        self.kotlin("val a = listOf(%s)" % ", ".join("R.string." + name for name in self.name.values()))
        self.android["changed"]["On your iPhone"]["owner"] = "the owner, 2026-12-27"
        self.ready()
        self.assertEqual(self.run_tool("check", "--complete", self.root).returncode, 0)

    def test_localized_is_found_and_has_a_string(self):
        self.kotlin('val a = Localized("Settings")', "core/browser-core/src/main/kotlin/A.kt")
        self.passes("4 not used yet")
        self.assertIn('"Settings" -> getString(R.string.%s)' % self.name["Settings"], (self.root / LOOKUP).read_text())
        for wrong, word in (('Localized("Setings")', "Setings"), ('Localized("Bring it to %@")', "takes a text"),
                            ('Localized("On $x")', "one written text"), ("Localized(word)", "one written text")):
            self.kotlin("val a = " + wrong, "core/browser-core/src/main/kotlin/A.kt")
            self.fails(word)

    def test_localized_inside_a_text(self):
        path = "core/browser-core/src/main/kotlin/A.kt"
        for line in ('val a = "${say(Localized("Settings").english)}"', 'val a = "x ${if (b) "y ${say(Localized("Settings"))}" else ""}"',
                     'val a = """${say(Localized("Settings"))}"""', 'val a = "${say(mapOf(1 to "}").size, Localized("Settings"))}"'):
            with self.subTest(line):
                self.kotlin(line, path)
                self.passes("4 not used yet")
                self.assertIn('"Settings" -> getString(R.string.%s)' % self.name["Settings"], (self.root / LOOKUP).read_text())
        self.kotlin('val a = "\\${Localized(\\"Settings\\")} $Localized"', path)
        self.passes("5 not used yet")
        self.kotlin('val a =\n "a ${\n say(Localized("Setings"))}"', path)
        self.fails("A.kt:4", "Setings")
        self.kotlin('val a = "${getString(R.string.%s)}"' % self.name["Settings"])
        self.kotlin("", path)
        self.passes("4 not used yet")

    def test_a_count_that_is_missing_or_too_much(self):
        """Every call is looked at, not only the first one of a text."""
        path = "core/browser-core/src/main/kotlin/A.kt"
        for wrong in ('Localized("%lld tabs")', 'Localized("%lld tabs",)', 'Localized("%lld tabs", null)', 'Localized("Settings", 2)',
                      'Localized("Settings", count = n)'):
            right = 'Localized("%lld tabs", 2)' if "tabs" in wrong else 'Localized("Settings")'
            for body, line in (("val a = " + wrong, 2), ("val a = %s\nval b = %s" % (right, wrong), 3), ("val a = %s\nval b = %s" % (wrong, right), 2)):
                with self.subTest(body):
                    self.kotlin(body, path)
                    self.fails("A.kt:%d" % line, "a number" if "tabs" in wrong else "no number")
        self.kotlin('val a = Localized("Settings",)\nval b = Localized("%lld tabs", count = maxOf(1, n),)', path)
        self.passes()

    def test_a_text_the_lookup_does_not_know(self):
        """In a debug build it throws; in a release the person reads the English text, and the app goes on."""
        self.kotlin('val a = Localized("Settings")')
        self.passes()
        text = (self.root / LOOKUP).read_text()
        self.assertIn("fun Context.localizedString(english: String, arguments: List<Any>): String", text)
        self.assertEqual(text.count("else -> missing(english)"), 2)
        self.assertRegex(text, r"FLAG_DEBUGGABLE[^\n]*\n?[^\n]*throw IllegalArgumentException")
        self.assertRegex(text, r"throw IllegalArgumentException\(english\)\n    return english\n")

    def test_a_localized_with_a_count(self):
        """A plain text takes the number, a plural picks its form; a text without a number stays in the first list."""
        self.strings["Tab %lld"] = {"localizations": {"es": unit("Pestaña %lld")}}
        words = 'val a = Localized("Tab %lld", 3)\nval b = Localized("%lld tabs", count)\nval c = Localized("Settings")'
        self.kotlin(words, "core/browser-core/src/main/kotlin/A.kt")
        self.passes()
        text = (self.root / LOOKUP).read_text()
        plain, counted = text.split("} else when (english) {")
        self.assertIn('"Settings" -> getString(R.string.%s)' % self.name["Settings"], plain)
        self.assertRegex(counted, r'"Tab %lld" -> getString\(R\.string\.s_tab_\w+, arguments\[0\] as Int\)')
        self.assertIn('"%%lld tabs" -> counted(R.plurals.%s, arguments[0] as Int)' % self.name["%lld tabs"], counted)

    def test_a_localized_with_texts_and_with_two_counts(self):
        path = "core/browser-core/src/main/kotlin/A.kt"
        self.strings["%@ by %@"] = {"localizations": {"en": unit("%1$@ by %2$@"), "es": unit("%2$@: %1$@")}}
        self.kotlin('val a = Localized("Bring it to %@", listOf("a", "b").joinToString(", "))\nval b = Localized("%@ by %@", name, if (x) say(1, 2) else "c",)', path)
        self.passes()
        text = (self.root / LOOKUP).read_text()
        self.assertIn('"Bring it to %%@" -> getString(R.string.%s, arguments[0])' % self.name["Bring it to %@"], text)
        self.assertRegex(text, r'"%@ by %@" -> getString\(R\.string\.s_by_\w+, arguments\[0\], arguments\[1\]\)')
        for wrong in ('Localized("%@ by %@", a)', 'Localized("%@ by %@", say(a, b))', 'Localized("%@ by %@", a, b, c)', 'Localized("%@ by %@")'):
            with self.subTest(wrong):
                self.kotlin("val a = " + wrong, path)
                self.fails("A.kt:2", "takes a text, a text")

    def test_the_kotlin_of_a_sentence_with_counted_parts(self):
        sys.path.insert(0, str(TOOL.parent))
        from strings import found_in
        list_ = json.loads((ROOT / "contract/generated/strings.json").read_text())["strings"]
        name = next(name for name, about in list_.items() if about["key"] == "%lld addresses, %lld cards")
        self.assertEqual(found_in(name, list_[name]), "getString(R.string.{0}, counted(R.plurals.{0}_addresses, arguments[0] as Int), "
                                                      "counted(R.plurals.{0}_cards, arguments[1] as Int))".format(name))

    def test_a_short_word_in_a_visible_place(self):
        for shown in ('Text("OK")', 'Text("retry")', 'Text("iPhone")', 'Text("${if (ready) "Open now" else "Try again"}")',
                      'Text("${if (ready) "ok" else say("x")}")', 'Text(text = "ok", modifier = m)', 'Text(if (a) "on" else b)', 'Text(a ?: "ok")',
                      'view.contentDescription = "close"', 'view.text = if (a) "on" else ""', 'Field(placeholder = "name")',
                      'view.text = when (a) {\n 1 -> "one"\n else -> b\n}', 'Toast.makeText(context, "saved", 0).show()', 'builder.setContentTitle("news")',
                      'Text("$count tabs")', 'Text(\n    "ok",\n)', 'val a = "${if (b) "Open now" else ""}"', 'Text("""ok""")'):
            with self.subTest(shown):
                self.kotlin(shown)
                self.fails("Shell.kt:", "written by hand")

    def test_a_key_is_not_a_visible_text(self):
        for ours in ('Text(words, Modifier.testTag("title"))', 'Text(words, style = style("body"))', 'Text(map["ok"])', 'Text(say(key = "ok"))',
                     'Text(if (mode == say("ok")) a else b)', 'if (text == "ok") a()', 'val title = "inbox"', 'put(key = "title")',
                     'Text(words, fontFamily = "serif")', 'animateFloatAsState(a, label = "fade")', 'Log.d("tag", "${if (a) "Open now" else "b c"}")',
                     'Text("$count")', 'Text("${a.b} · $c")', 'Text(if (mode == "ok") a else b)', 'view.text = a\nopen("inbox")',
                     'view.text = when (mode) {\n "ok" -> a\n else -> b\n}', 'Text("${getString(names["ok"])}")', 'error("${if (a) "Not open" else "b"}")',
                     '@Deprecated(message = "gone", level = X) val a = 1', 'trace("a ${say("b")}") { c() }'):
            with self.subTest(ours):
                self.kotlin(ours)
                self.passes()

    def test_text_written_by_hand_in_kotlin(self):
        for shown in ('Text("Close this tab")', 'view.text = "Listo"', 'toast("Saved $count pages")', 'Button(label = "Try again…") {}',
                      'val x = if (a) "Not now" else ""', 'trace("a.b") { Text("Hello there") }', 'title("""Two\n words""")',
                      'require(a) { "for us" }.also { show("For the person") }'):
            with self.subTest(shown):
                self.kotlin(shown)
                self.fails("Shell.kt:", "written by hand")
        for ours in ('error("No such tab here")', 'require(a) { "a tab without a page" }', 'throw IllegalStateException("Not open yet")',
                     'Log.w(TAG, "the page is gone")', '@Suppress("Unused thing here") val a = 1', 'trace("tab switch") { b() }',
                     'val a = "tab.switch"', 'val a = "https://a.b/c d"', '// Text("Close this tab")', 'db("SELECT a FROM b")', 'val a = "camelCase"'):
            with self.subTest(ours):
                self.kotlin(ours)
                self.passes()

    def test_tests_may_write_text(self):
        self.kotlin('Text("Close this tab")', "ui/shell/src/test/kotlin/A.kt")
        self.kotlin('Text("Close this tab")', "testing/support/src/main/kotlin/A.kt")
        self.passes()

    def test_what_nobody_sees_needs_a_line_and_a_reason(self):
        path = "ui/shell/src/main/kotlin/Shell.kt"
        self.kotlin('val folder = "Plain Files"')
        self.put(self.root / "tools/strings/not-shown.txt", "# why\n%s\tPlain Files\ta folder on disk\n" % path)
        self.passes()
        self.kotlin('val folder = "files"')
        self.fails("nothing in %s needs this line" % path)
        self.put(self.root / "tools/strings/not-shown.txt", "%s\tPlain Files\n" % path)
        self.fails("the reason")

    def test_text_written_by_hand_in_xml_and_gradle(self):
        for path, text, word in (("ui/shell/src/main/res/layout/a.xml", '<TextView android:text="Close"/>', "android:text"),
                                 ("app/src/main/AndroidManifest.xml", '<activity android:label="Plain page"/>', "android:label"),
                                 ("ui/shell/src/main/res/values/strings.xml", '<resources><string name="a">b</string></resources>', "outside"),
                                 ("ui/shell/src/main/res/values/a.xml", '<resources><item type="string" name="a">b</item></resources>', "outside"),
                                 ("ui/shell/src/main/res/values/b.xml", "<resources><item name='a'\n type='string'>b</item></resources>", "outside"),
                                 ("ui/shell/src/main/res/values/c.xml", '<style name="a"><item name="android:text">b</item></style>', "android:text"),
                                 ("ui/shell/src/main/res/layout/d.xml", "<TextView android:text='Close'/>", "android:text"),
                                 ("app/build.gradle.kts", 'android { resValue("string", "a", "b") }', "made by the build")):
            with self.subTest(path):
                self.put(self.root / path, text)
                self.fails(path, word)
                (self.root / path).unlink()
        self.put(self.root / "ui/shell/src/main/res/values/ids.xml", '<resources><item type="id" name="a"/></resources>')
        self.put(self.root / "app/src/main/AndroidManifest.xml", '<!-- android:label="No" --><a android:label="${appLabel}" tools:text="Hi you"/>')
        self.passes()


class Compiled(unittest.TestCase):
    """compiled.py knows what a text should say without the generator's help, so a mistake in the generator shows."""

    @classmethod
    def setUpClass(cls):
        sys.path.insert(0, str(TOOL.parent))

    def compare(self, broken=None):
        import catalog as tool
        import compiled
        import strings
        right = tool.android
        try:
            tool.android = broken or right
            texts = strings.android_texts(ROOT)[0]
            with tempfile.TemporaryDirectory() as folder:
                for language in ("en", "es"):
                    path = Path(folder) / (RES % {"en": "values", "es": "values-es"}[language])
                    path.parent.mkdir(parents=True)
                    path.write_text(strings.resources(texts, language))
                made = {language: Resources(Path(folder), language) for language in ("en", "es")}
            return compiled.compare(ROOT, {"" if language == "en" else language: {**one.strings, **one.plurals} for language, one in made.items()}, True)
        finally:
            tool.android = right

    def test_the_pinned_words(self):
        self.assertIn("3255 resources", self.compare())

    def test_a_generator_that_swaps_the_arguments(self):
        import catalog as tool
        right = tool.android

        def swapped(form):
            def swap(text):
                return text.replace("%1$s", "%0$s").replace("%2$s", "%1$s").replace("%0$s", "%2$s")
            made = right(form)
            return swap(made) if isinstance(made, str) else {key: swap(one) if isinstance(one, str) else one for key, one in made.items()}

        for broken in (swapped, lambda form: json.loads(json.dumps(right(form)).replace("$,d", "$d")),
                       lambda form: json.loads(json.dumps(right(form)).replace("%1$s", "%2$s"))):
            with self.assertRaisesRegex(Exception, "not '"):
                self.compare(broken)


if __name__ == "__main__":
    unittest.main()
