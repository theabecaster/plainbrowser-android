#!/usr/bin/env python3
"""What SQLite's C code looks up by name must keep that name in an app that R8 has shrunk: without it Plain ends at the first look at its database."""
import re
import unittest
from pathlib import Path

MODULE = Path(__file__).resolve().parents[2] / "core/sqlite-native/src/main"
PACKAGE = "com.plainbrowser.core.sqlitenative."


class Names(unittest.TestCase):
    def test_every_name_of_the_c_code_is_kept(self):
        code = (MODULE / "c/plain_sqlite.c").read_text()
        rules = (MODULE / "resources/META-INF/proguard/plain-sqlite.pro").read_text()
        kept = dict(re.findall(r"^-keep class " + re.escape(PACKAGE) + r"(\w+) \{([^}]*)\}", rules, re.M))
        self.assertEqual(set(kept), set(re.findall(r'TYPE\("(\w+)"\)', code)))
        self.assertIn("native <methods>;", kept["SQLiteNative"])
        members = {"java.failureClass": "NativeFailure", "function": "NativeFunction", "trace": "NativeTrace"}
        found = re.findall(r'find_(method|field)\(env, ([\w.]+), "(\w+)"', code)
        self.assertEqual({where for _, where, _ in found if "java." not in where} | {"java.failureClass"}, set(members))
        for kind, where, name in found:
            if where in members:
                self.assertRegex(kept[members[where]], rf"\b{name}{re.escape('(') if kind == 'method' else ';'}")


if __name__ == "__main__":
    unittest.main()
