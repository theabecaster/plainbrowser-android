"""tools/help/help.py: the help of the Android app from the pinned iOS file and the overrides."""
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TOOL = ROOT / "tools/help/help.py"
OUTPUT = "ui/feature/sheets/src/main/res/raw/help.json"


def article(name, english, spanish, **more):
    return {"id": name, "title": english, "titles": {"en": english, "es": spanish}, "keys": {"en": ["iphone tabs"], "es": ["pestañas"]},
            "answer": {"en": english + ".", "es": spanish + "."}, "body": {"en": english + ". So.", "es": spanish + ". Así."},
            "place": "tabs.menu", "kind": "howto", "since": 2612091530, "changed": [], **more}


class Help(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.ios = {"build": 7, "places": ["tabs.menu", "settings.appIcon"], "phrases": {"en": {"safety": ["help me"]}, "es": {"safety": ["ayuda"]}},
                    "lines": {"en": {"hello": "Hey."}, "es": {"hello": "Hola."}},
                    "articles": [article("tabs", "Tabs", "Pestañas"), article("lock", "Use Face ID", "Usa Face ID"),
                                 article("icon", "App icon", "Ícono", place="settings.appIcon")]}
        self.ours = {"articles": {}, "places": {"not on Android": {}, "Android's own": {}}, "lines": {}}

    def put(self, path, value):
        path = self.root / path
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(value, ensure_ascii=False))

    def run_tool(self, *args):
        self.put("contract/help/help.json", self.ios)
        self.put("tools/help/android-overrides.json", self.ours)
        return subprocess.run([sys.executable, TOOL, *args, self.root], capture_output=True, text=True)

    def read(self, name, **answer):
        """Somebody read this article as it is now."""
        sys.path.insert(0, str(TOOL.parent))
        import help as tool
        now = next(one for one in self.ios["articles"] if one["id"] == name)
        self.ours["articles"][name] = {"ios": tool.fingerprint(now), **answer}

    def made(self):
        done = self.run_tool("make")
        self.assertEqual(done.returncode, 0, done.stderr)
        return json.loads((self.root / OUTPUT).read_text())

    def passes(self, *words):
        self.made()
        done = self.run_tool("check")
        self.assertEqual(done.returncode, 0, done.stderr)
        for word in words:
            self.assertIn(word, done.stdout)

    def fails(self, *words, args=()):
        self.run_tool("make")
        done = self.run_tool("check", *args)
        self.assertEqual(done.returncode, 1, done.stdout)
        self.assertNotIn("Traceback", done.stderr)
        for word in words:
            self.assertIn(word, done.stderr)

    def test_only_what_somebody_read_ships(self):
        self.read("tabs", keep=True)
        made = self.made()
        self.assertEqual([one["id"] for one in made["articles"]], ["tabs"])
        self.assertEqual(made["articles"][0]["body"], {"en": "Tabs. So.", "es": "Pestañas. Así."})
        self.assertEqual((made["build"], made["phrases"], made["lines"]), (0, self.ios["phrases"], self.ios["lines"]))
        self.assertFalse({"since", "changed"} & set(made["articles"][0]))
        self.passes("1 articles in the app", "2 not read")
        self.fails("lock: nobody has read", args=["--complete"])

    def test_an_article_changed_under_its_override(self):
        for answer in ({"keep": True}, {"not on Android": "why"},
                       {"words": {"answer": {"en": "Tap Tabs.", "es": "Toca Pestañas."}}, "reason": "r", "owner": "yes"}):
            with self.subTest(answer):
                self.read("tabs", **answer)
                self.passes()
                before = json.dumps(self.ios)
                self.ios["articles"][0]["body"]["es"] = "Otra cosa."
                self.fails("tabs changed on iOS after it was read for Android", "help.py show tabs")
                self.read("tabs", **answer)
                self.passes()
                self.ios = json.loads(before)

    def test_an_article_that_is_gone(self):
        self.read("tabs", keep=True)
        self.ios["articles"].pop(0)
        self.fails("tabs is no article of the iPhone app (any more)")

    def test_new_words(self):
        words = {"titles": {"en": "Unlock", "es": "Desbloquear"}, "answer": {"en": "Tap Unlock.", "es": "Toca Desbloquear."},
                 "body": {"en": "Tap Unlock.", "es": "Toca Desbloquear."}}
        self.read("lock", words=words, reason="no Face ID", owner="proposed")
        self.assertEqual(self.made()["articles"][0]["answer"]["es"], "Toca Desbloquear.")
        self.passes("1 texts wait")
        self.fails("lock: its words wait", args=["--complete"])
        for wrong, word in (({"answer": {"en": "Tap."}}, "both languages"), ({"answer": {"en": "Tap.", "es": ""}}, "empty"),
                            ({"since": {"en": "a", "es": "b"}}, "no field"), ({"keys": {"en": "a", "es": "b"}}, "form")):
            self.read("lock", words=wrong, reason="r", owner="yes")
            self.fails("lock", word)
        self.read("lock", words=words)
        self.fails("a reason and an owner")

    def test_a_word_of_apples(self):
        self.read("lock", keep=True)
        self.fails("lock says Face ID")
        self.read("lock", **{"keep": True, "Apple's own": "a real iPhone"})
        self.passes()

    def test_what_a_person_types_may_name_an_iphone(self):
        self.read("tabs", keep=True)
        self.assertEqual(self.made()["articles"][0]["keys"]["en"], ["iphone tabs"])

    def test_places(self):
        self.read("icon", keep=True)
        self.ours["places"]["not on Android"]["settings.appIcon"] = "no such page"
        self.fails("icon opens settings.appIcon, which Android does not have")
        self.read("icon", keep=True, place="settings.tiles")
        self.ours["places"]["Android's own"]["settings.tiles"] = "Quick Settings"
        self.assertEqual(self.made()["places"], ["tabs.menu", "settings.tiles"])
        self.ours["places"]["not on Android"]["nowhere"] = "why"
        self.fails("nowhere is no place")

    def test_a_line(self):
        self.ios["lines"]["en"]["newer"], self.ios["lines"]["es"]["newer"] = "Get it in the App Store.", "Está en la App Store."
        self.fails("the line newer says App Store")
        was = {"en": "Get it in the App Store.", "es": "Está en la App Store."}
        self.ours["lines"]["newer"] = {"ios": was, "en": "Get it in Google Play.", "es": "Está en Google Play.", "reason": "r", "owner": "yes"}
        self.assertEqual(self.made()["lines"]["es"]["newer"], "Está en Google Play.")
        self.ios["lines"]["es"]["newer"] = "Búscalo en la App Store."
        self.fails("lines: newer is not what it was on iOS")

    def test_a_file_edited_by_hand(self):
        self.passes()
        self.put(OUTPUT, {"articles": []})
        self.assertEqual(self.run_tool("check").returncode, 1)

    def test_the_pinned_help(self):
        """All 150 articles go through as they are, were they all kept; without a word of Apple's list they would ship."""
        self.ios = json.loads((ROOT / "contract/help/help.json").read_text())
        self.assertEqual((len(self.ios["articles"]), len(self.ios["places"])), (150, 46))
        self.ours["lines"] = json.loads((ROOT / "tools/help/android-overrides.json").read_text())["lines"]
        for one in self.ios["articles"]:
            self.read(one["id"], **{"keep": True, "Apple's own": "test"})
        made = self.made()
        self.assertEqual(len(made["articles"]), 150)
        for was, now in zip(self.ios["articles"], made["articles"]):
            for field in ("titles", "keys", "asks", "context", "answer", "body", "place", "kind"):
                self.assertEqual(was.get(field), now.get(field), was["id"])


if __name__ == "__main__":
    unittest.main()
