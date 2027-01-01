"""tools/blocklists: the licences of the crates, the index of the engine files, and what is asked of the library for the phone."""
import contextlib
import hashlib
import io
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import quiet_git  # noqa: F401

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/blocklists"))
import crates  # noqa: E402
import identity  # noqa: E402
import index  # noqa: E402
import library  # noqa: E402
import store  # noqa: E402

REGISTRY = 'source = "registry+https://github.com/rust-lang/crates.io-index"\n'


class Crates(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.lock = f'version = 4\n\n[[package]]\nname = "ours"\nversion = "0.0.0"\n\n[[package]]\nname = "a"\nversion = "1.0.0"\n{REGISTRY}checksum = "aa"\n'
        self.rows = "# a line\na\t1.0.0\taa\tapp\tMIT OR GPL-2.0\n"
        self.toml = '[workspace.dependencies]\na = "=1.0.0"\nb = { version = "=2.0.0", features = [] }\n\n[profile.release]\nlto = "fat"\n'

    def faults(self):
        for name, text in {"gradle/licenses.tsv": "# x\nMIT\tmit\nApache-2.0\tapache\nclosed\tx\n", f"{crates.RUST}/Cargo.lock": self.lock,
                           f"{crates.RUST}/crates.tsv": self.rows, f"{crates.RUST}/Cargo.toml": self.toml}.items():
            path = self.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text)
        return crates.faults(self.root)

    def test_right(self):
        self.assertEqual(self.faults(), [])

    def test_a_crate_without_a_row_and_a_row_without_a_crate(self):
        self.rows = self.rows.replace("1.0.0", "1.0.1")
        self.assertEqual(len(self.faults()), 2)

    def test_another_checksum(self):
        self.rows = self.rows.replace("aa", "ab")
        self.assertEqual(len(self.faults()), 1)

    def test_a_licence_that_may_not_be_linked(self):
        self.rows = self.rows.replace("MIT OR GPL-2.0", "MIT AND GPL-2.0")
        self.assertEqual(len(self.faults()), 1)
        self.rows = self.rows.replace("\tapp\t", "\tbuild\t")
        self.assertEqual(self.faults(), [], "it only helps the build")
        self.rows = self.rows.replace("MIT AND GPL-2.0", "none")
        self.assertEqual(len(self.faults()), 1)

    def test_a_crate_from_elsewhere(self):
        self.lock = self.lock.replace("registry+https://github.com/rust-lang/crates.io-index", "git+https://example.org/a")
        self.assertEqual(len(self.faults()), 1)

    def test_a_version_that_moves_by_itself(self):
        for loose in ('a = "1.0.0"', 'a = { version = "1.0.0" }'):
            self.toml = f"[workspace.dependencies]\n{loose}\n"
            self.assertEqual(len(self.faults()), 1, loose)

    def test_expressions(self):
        allowed = {"MIT", "Apache-2.0", "Unicode-3.0"}
        for text, wanted in {"MIT": True, "MIT/Apache-2.0": True, "GPL-2.0 OR MIT": True, "GPL-2.0 AND MIT": False, "(MIT OR GPL-2.0) AND Unicode-3.0": True,
                             "(MIT OR Apache-2.0) AND GPL-2.0": False, "": False, "none": False, "MIT OR": True, "(MIT": False, "MIT MIT": False}.items():
            self.assertEqual(crates.fits(text, allowed), wanted, text)


class Index(unittest.TestCase):
    def test_the_lines_that_the_app_reads(self):
        with tempfile.TemporaryDirectory() as name:
            folder = Path(name)
            for file, text in {"b.engine": "B", "a.txt": "AA", "NOTICE.txt": "n", "index.tsv": "old"}.items():
                (folder / file).write_text(text)
            hashed = lambda text: hashlib.sha256(text.encode()).hexdigest()
            self.assertEqual(index.index(folder, "B"), f"build\tB\na.txt\t{hashed('AA')}\t2\nb.engine\t{hashed('B')}\t1\n")


class Identity(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        for number, place in enumerate(identity.PLACES):
            path = self.root / place
            for file in [path / "a.rs", path / "deep/b.txt"] if "." not in path.name else [path]:
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_text(str(number))
        self.name = identity.identity(self.root)
        self.built = self.root / "built"
        self.assets = self.built / "assets"
        self.assets.mkdir(parents=True)
        for file in [*identity.ENGINES, "list.txt", "NOTICE.txt"]:
            (self.assets / file).write_text(file)
        (self.assets / "made-on.txt").write_text("mac\n")
        self.libraries = [*(self.built / name for name in identity.LIBRARIES), self.built / "host/libplainblocker.dylib"]
        for library in self.libraries:
            library.parent.mkdir(parents=True)
            library.write_bytes(b"\x00code" + self.name.encode() + b"code\x00")
        (self.assets / "index.tsv").write_text(index.index(self.assets, self.name))

    def test_every_place_is_there_and_every_file_of_it_counts(self):
        for place in identity.PLACES:
            self.assertTrue((ROOT / place).exists(), place)
        files = [path for place in identity.PLACES for path in ([self.root / place] if (self.root / place).is_file() else (self.root / place).rglob("*.*"))]
        self.assertGreater(len(files), len(identity.PLACES))
        for file in files:
            was = file.read_text()
            file.write_text(was + "x")
            self.assertNotEqual(identity.identity(self.root), self.name, file)
            file.write_text(was)
        self.assertEqual(identity.identity(self.root), self.name)
        files[-1].rename(files[-1].with_name("other.txt"))
        self.assertNotEqual(identity.identity(self.root), self.name)

    def test_a_whole_build(self):
        self.assertEqual(identity.faults(self.built, self.name), [])

    def test_sources_changed_since_the_build(self):
        self.assertEqual(len(identity.faults(self.built, "another")), 4)

    def test_one_part_of_another_build(self):
        for library in self.libraries:
            was = library.read_bytes()
            library.write_bytes(was.replace(self.name.encode(), b"another"))
            self.assertEqual(identity.faults(self.built, self.name), [f"{library.relative_to(self.built)} is of another build"])
            library.write_bytes(was)
        (self.assets / "index.tsv").write_text(index.index(self.assets, "another"))
        self.assertEqual(identity.faults(self.built, self.name), ["assets are of another build"])

    def test_files_that_are_not_the_index_own(self):
        (self.assets / "list.txt").write_text("other")
        self.assertEqual(identity.faults(self.built, self.name), ["list.txt is not the file of the index"])
        (self.assets / "list.txt").write_text("list.txt")
        (self.assets / "more.txt").write_text("more")
        self.assertEqual(identity.faults(self.built, self.name), ["the index names other files than there are"])
        (self.assets / "more.txt").unlink()
        (self.assets / "pages.engine").unlink()
        (self.assets / "index.tsv").write_text(index.index(self.assets, self.name))
        self.assertEqual(identity.faults(self.built, self.name), ["the index names other files than there are"])

    def test_a_part_is_missing(self):
        for part in ("host", "jniLibs", "assets"):
            shutil.move(self.built / part, self.root / "away")
            self.assertEqual(identity.faults(self.built, self.name), ["a part is missing"], part)
            shutil.move(self.root / "away", self.built / part)

    def ask(self, word, root=None):
        """What store.py says in [root], or the text that it ends with."""
        said = io.StringIO()
        try:
            with contextlib.redirect_stdout(said):
                store.main(word.split(), root or self.root)
        except SystemExit as end:
            return f"stopped: {end}"
        return said.getvalue().strip()

    def test_the_folder_that_all_worktrees_share(self):
        def git(*words):
            subprocess.run(["git", "-C", self.root, "-c", "user.name=a", "-c", "user.email=a@localhost", *words], check=True, capture_output=True)
        git("init", "-q")
        git("add", *identity.PLACES)
        git("commit", "-qm", "a")
        git("worktree", "add", "-q", "other")
        other = self.root / "other"
        self.assertIn("stopped: no files of the blocker for this checkout", self.ask("find", other))
        self.assertIn("a part is missing", self.ask("put"))
        (self.root / "build").mkdir()
        shutil.move(self.built, self.root / "build/blocker")
        shared = (self.root / "build/blocker-store" / self.name.removeprefix(identity.WORD)).resolve()
        self.assertEqual(self.ask("put"), str(shared))
        self.assertEqual(self.ask("find", other), str(shared))
        self.assertEqual(self.ask("carry", other), str(other / "carry/blocker"))
        self.assertEqual(identity.faults(other / "carry/blocker", self.name), [])
        self.assertEqual(self.ask("find", other), str(other / "carry/blocker"), "on another computer there is only this one")
        shutil.rmtree(other / "carry")
        # A file of it was damaged: it is not taken, and the next build puts a whole one there.
        (shared / "assets/pages.engine").write_text("x")
        self.assertIn("pages.engine is not the file of the index", self.ask("find", other))
        self.assertEqual(self.ask("put"), str(shared))
        self.assertEqual(self.ask("find", other), str(shared))
        # The Linux box's: the same sources, other bytes maybe. A Mac's is not given up for it, and takes its place.
        box = self.root / "box"
        shutil.copytree(shared, box)
        (box / "host/libplainblocker.dylib").rename(box / "host/libplainblocker.so")
        (box / "assets/made-on.txt").write_text("linux\n")
        (box / "assets/index.tsv").write_text(index.index(box / "assets", self.name))
        self.ask("put " + str(box))
        self.assertTrue((shared / "host/libplainblocker.dylib").is_file())
        shutil.rmtree(shared)
        self.ask("put " + str(box))
        self.assertTrue((shared / "host/libplainblocker.so").is_file())
        self.ask("put")
        self.assertEqual([path.name for path in (shared / "host").iterdir()], ["libplainblocker.dylib"])
        # Other lists: what was built before is not theirs, wherever it lies.
        (other / identity.PLACES[-1] / "a.rs").write_text("another list")
        self.assertIn("stopped: no files", self.ask("find", other))
        self.assertEqual([path.name for path in shared.parent.iterdir()], [shared.name], "nothing half made is left")

    def test_the_linux_box_has_the_same_compiler(self):
        wanted = re.search(r'^compiler = "(.*)"$', (ROOT / "engine/content-blocking/rust/Cargo.toml").read_text(), re.M)[1]
        self.assertIn(f"\nrust={wanted}\n", (ROOT / "scripts/linux/setup.sh").read_text())

    def test_the_build_stops_with_another_compiler(self):
        """And before it touches anything: the tools beside it are never asked."""
        (self.root / "bin").mkdir()
        (self.root / "bin/rustc").write_text("#!/bin/sh\necho 'rustc 1.0.0 (x 2020-01-01)'\n")
        (self.root / "bin/rustc").chmod(0o755)
        done = subprocess.run(["zsh", ROOT / "engine/content-blocking/rust/build.sh", "host"], capture_output=True, text=True,
                              env={"PATH": f"{self.root}/bin:/usr/bin:/bin", "HOME": str(self.root)})
        self.assertEqual((done.returncode, done.stdout), (1, ""))
        self.assertIn("rustc 1.0.0", done.stderr)


def elf(machine=183, align=0x4000, sections=("", ".dynstr", ".shstrtab"), functions=("one",), more=b""):
    """The smallest file that has what is looked at."""
    names = b"\0".join(s.encode() for s in sections) + b"\0"
    text = b"\0" + b"".join(library_name(f) + b"\0" for f in functions)
    header, segment = 64, struct.pack("<IIQQQQQQ", 1, 5, 0, 0, 0, 1, 1, align)
    names_at, text_at = header + 56, header + 56 + len(names)
    table_at = text_at + len(text) + len(more)
    table, at = b"", 0
    for name in sections:
        where = (text_at, len(text)) if name == ".dynstr" else (names_at, len(names))
        table += struct.pack("<IIQQQQIIQQ", at, 3, 0, 0, *where, 0, 0, 1, 0)
        at += len(name) + 1
    head = b"\x7fELF\x02\x01\x01" + bytes(9) + struct.pack("<HHIQQQIHHHHHH", 3, machine, 1, 0, 64, table_at, 0, 64, 56, 1, 64, len(sections), len(sections) - 1)
    return head + segment + names + text + more + table


def library_name(function):
    return b"Java_com_plainbrowser_engine_contentblocking_BlockerNative_" + function.encode()


class Library(unittest.TestCase):
    def test_right(self):
        self.assertEqual(library.faults(elf(), {"one"}, "arm64-v8a"), [])
        self.assertEqual(library.faults(elf(machine=62), {"one"}, "x86_64"), [])

    def test_each_fault(self):
        for made, word in [
            (elf(machine=62), "arm64"), (elf(align=0x1000), "16 KB"), (elf(sections=("", ".symtab", ".dynstr", ".shstrtab")), "symbol table"),
            (elf(functions=("one", "two")), "two"), (elf(functions=()), "one"), (elf(more=b"/Users/somebody/x"), "path"),
        ]:
            found = library.faults(made, {"one"}, "arm64-v8a")
            self.assertEqual(len(found), 1, found)
            self.assertIn(word, found[0])
        self.assertEqual(len(library.faults(b"MZ", {"one"}, "x86_64")), 1)


if __name__ == "__main__":
    unittest.main()
