"""tools/licences/licences.py: what the app contains against the texts that it carries."""
import io
import json
import shutil
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/licences"))
import licences  # noqa: E402

LOCK = "# a line\na.b:both:1=devBrowserReleaseRuntimeClasspath,devFullReleaseRuntimeClasspath\na.b:test:1=debugUnitTestRuntimeClasspath\ncom.google.android.gms:closed:2=devFullReleaseRuntimeClasspath,prodFullReleaseRuntimeClasspath\nempty=x\n"
APACHE = "Apache License\nVersion 2.0, January 2004\n" + "Terms and more terms. " * 20
POM = "<project><licenses><license><name>{}</name><url>{}</url></license></licenses></project>"


class Licences(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root, self.home = Path(folder.name) / "repo", Path(folder.name) / "home"
        self.put("app/gradle.lockfile", LOCK)
        self.put("gradle/licenses.tsv", "Apache-2.0\twww.apache.org/licenses/license-2.0.txt\nMIT\tmit\nclosed-group\tcom.google.android.gms\n")
        self.put(licences.CRATES, "# name\nfree\t1.0\t00\tapp\tMIT OR Apache-2.0\nlone\t2.0\t00\tapp\tMIT\nmoz\t3.0\t00\tapp\tMPL-2.0\ntool\t1.0\t00\tbuild\tMIT\n")
        self.put("contract/web-scripts/Apache-2.0.txt", APACHE)
        self.put("contract/MPL.txt", "the MPL")
        self.put("ui/x/src/main/res/font/one.ttf", "a font")
        self.put("tools/licences/own.tsv", "Apache\tApache-2.0\tcontract/web-scripts/Apache-2.0.txt > Apache-2.0-license.txt\t-\nMPL\tMPL-2.0\tcontract/MPL.txt > MPL-2.0-license.txt\t-\nA base\tpublic domain\t-\tui/x/src/main/res/font/one.ttf\n")
        self.library("a.b:both:1", POM.format("The Apache Software License", "http://www.apache.org/licenses/LICENSE-2.0.txt"), {"META-INF/LICENSE": APACHE, "META-INF/NOTICE": "Made by Ann", "lint.jar": self.box({"NOTICE": "the studio's"})})
        parts = ["First text\n", "Second text\n", "First  text\n"]
        at = {name: {"start": sum(map(len, parts[:n])), "length": len(parts[n])} for n, name in enumerate(["Zoe", "Bob", "Ann"])}
        self.library("com.google.android.gms:closed:2", "<project/>", {"third_party_licenses.json": json.dumps(at), "third_party_licenses.txt": "".join(parts)})
        for crate, files in {"free-1.0": {"LICENSE-MIT": "not taken"}, "lone-2.0": {"Cargo.toml": 'authors = ["Ann <ann@a.example>", "Bob"]\n'}, "moz-3.0": {"LICENSE": "the MPL"}}.items():
            for name, text in files.items():
                self.put(f".cargo/registry/src/index/{crate}/{name}", text, self.home)
        licences.write(self.root, licences.Caches(self.home))

    def put(self, path, text, root=None):
        file = (root or self.root) / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_bytes(text if isinstance(text, bytes) else text.encode())

    def box(self, files):
        out = io.BytesIO()
        with zipfile.ZipFile(out, "w") as box:
            for name, text in files.items():
                box.writestr(name, text)
        return out.getvalue()

    def library(self, name, pom, files):
        group, artifact, version = name.split(":")
        place = f".gradle/caches/modules-2/files-2.1/{group}/{artifact}/{version}"
        self.put(f"{place}/00/{artifact}-{version}.pom", pom, self.home)
        self.put(f"{place}/01/{artifact}-{version}.aar", self.box({"classes.jar": self.box(files)} if group == "a.b" else files), self.home)

    def read(self, folder, name):
        return (self.root / folder / name).read_text()

    def test_each_has_its_text(self):
        self.assertEqual([], licences.faults(self.root))
        main, full = (licences.listed(self.root / folder / name) for folder, name in licences.INDEX.items())
        self.assertEqual(("Apache-2.0", ["Apache-2.0-license.txt", "both-license.txt"]), main["a.b:both:1"])
        self.assertEqual("Made by Ann", self.read(licences.MAIN, "both-license.txt"))
        self.assertEqual(("Apache-2.0", ["Apache-2.0-license.txt"]), main["free 1.0"])
        self.assertTrue(self.read(licences.MAIN, "lone-license.txt").startswith("Copyright (c) Ann, Bob\n\nMIT License"))
        self.assertIn("https://crates.io/crates/moz/3.0", self.read(licences.MAIN, "moz-license.txt"))
        self.assertEqual({"com.google.android.gms:closed:2"}, set(full))
        self.assertEqual("== Ann, Zoe\n\nFirst text\n\n== Bob\n\nSecond text\n", self.read(licences.FULL, "google-licenses.txt"))
        self.assertFalse({"a.b:test:1", "tool 1.0"} & (set(main) | set(full)))

    def fault(self, words):
        found = licences.faults(self.root)
        self.assertTrue(any(words in one for one in found), f"{words}: {found}")

    def test_a_new_library(self):
        self.put("app/gradle.lockfile", LOCK + "a.b:new:1=prodBrowserReleaseRuntimeClasspath\n")
        self.fault("a.b:new:1 is in the app and has no entry")

    def test_a_new_library_of_google_alone(self):
        self.put("app/gradle.lockfile", LOCK + "com.google.android.gms:new:1=prodFullReleaseRuntimeClasspath\n")
        self.fault(f"com.google.android.gms:new:1 is in the app and has no entry in {licences.FULL}")

    def test_another_version(self):
        self.put("app/gradle.lockfile", LOCK.replace("both:1", "both:2"))
        self.fault("a.b:both:2 is in the app")
        self.fault("a.b:both:1 has an entry")

    def test_a_new_crate(self):
        self.put(licences.CRATES, "new\t1.0\t00\tapp\tMIT\n")
        self.fault("new 1.0 is in the app and has no entry")

    def test_a_font_of_nobody(self):
        self.put("ui/x/src/main/res/font/two.ttf", "a font")
        self.fault("two.ttf goes into the app, and own.tsv does not say whose it is")

    def test_a_text_that_changed_or_went(self):
        self.put("contract/MPL.txt", "another")
        self.fault("MPL-2.0-license.txt in the app is not contract/MPL.txt")
        (self.root / licences.MAIN / "lone-license.txt").unlink()
        self.fault("lone 2.0: lone-license.txt is not there")
        self.put(f"{licences.MAIN}/old-license.txt", "old")
        self.fault("old-license.txt belongs to nothing in the list")

    def test_a_licence_that_nobody_knows(self):
        self.library("a.b:both:1", POM.format("My own", "https://a.example/mine"), {})
        with self.assertRaises(SystemExit):
            licences.write(self.root, licences.Caches(self.home))

    def test_nothing_was_written(self):
        shutil.rmtree(self.root / licences.FULL)
        self.fault("is not there")


if __name__ == "__main__":
    unittest.main()
