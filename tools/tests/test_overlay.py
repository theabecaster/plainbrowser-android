"""tools/contract/overlay.py: what our export tests write reaches contract/ only when it is whole, new and the same twice.
The iOS repo and `swift` are stand-ins made here."""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import quiet_git  # noqa: F401

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/contract"))
import contract  # noqa: E402
import overlay  # noqa: E402

A, B = "contract/vectors/messages/a.json", "contract/vectors/storage/b.json"
SWIFT = """#!/bin/sh
echo "$@" >>"$CALLS"
[ "$1" = build ] && exit ${BUILD:-0}
[ -d "$PLAIN_CONTRACT_KEPT" ] || [ -n "$FIRST" ] || exit 9
%s
exit 0
"""
GOOD = 'mkdir -p "$PLAIN_CONTRACT_OUT/messages" "$PLAIN_CONTRACT_OUT/storage"; echo "{\\"v\\": [1]}" >"$PLAIN_CONTRACT_OUT/messages/a.json"; echo "[2]" >"$PLAIN_CONTRACT_OUT/storage/b.json"'


def kotlin(name, readers="mac CoreTests", state="ready"):
    return "\t".join(["vector", "android", state, overlay.ANDROID + name, "-", ":core:messages-core", readers, "05", "-", "-", "kotlin"])


READS = """python3 - <<'P'
import hashlib, json, os
for name in "a.json", "b.json":
    data = open(os.path.join(os.environ["PLAIN_CONTRACT_IN"], name), "rb").read()
    open(os.path.join(os.environ["PLAIN_CONTRACT_OUT"], name), "w").write(json.dumps({"sha256": hashlib.sha256(data).hexdigest(), "opened": 2, "refused": 3}))
P"""


# What Kotlin wrote: a case with a fixed ephemeral key, and one of the app's own code. enc and blob are random in the second one.
FIXED = {"name": "fixed", "ephemeral_private": "00", "sig": "f1", "enc": "aa01", "ct": "aa02"}
RANDOM = {"name": "text, sealed by the app's own code", "sig": "f1", "enc": "bb01", "ct": "bb02"}


def cases(*more, fixed="aa", **change):
    return json.dumps({"answers": [{**FIXED, "enc": fixed + "01", "ct": fixed + "02"}, {**RANDOM, **change}, *more]})


def row(destination, writer="mac CoreTests", kind="vector", direction="swift", state="ready", ios="-"):
    return "\t".join([kind, "overlay", state, destination, ios, writer, "-", "05", "-", "-", direction])


def page_index(**change):
    """A small contract/test-pages/index.json: /go leads to /a, which counts its loads."""
    def answer(when, file=None, to=None):
        return {"when": when, "status": "200 OK", "headers": [{"name": "Location", "value": to}] if to else [], **({"body": {"file": file}} if file else {})}
    index = {
        "variants": {"first": ["Host: x"], "second": ["Host: x"], "range 0-1": ["Range: bytes=0-1"]},
        "routes": [{"request": "/a", "answers": [answer("first", "a.html"), answer("second", "a-second.html")], "as_first": ["range 0-1"]},
                   {"request": "/go", "answers": [answer("first", to="/a")], "as_first": ["second"]},
                   {"request": "/on", "answers": [answer("first", to="http://127.0.0.1:{{port}}/a")], "as_first": ["second"]},
                   {"request": "/out", "answers": [answer("first", to="https://example.com/")], "as_first": ["second"]}],
        "in_turn": [{"name": "n", "steps": [{"request": "/a", **answer("first", "a.html")}, {"request": "/a", **answer("second", "a-second.html")}]}],
    }
    return {**index, **change}


PAGES = {"variants": ["first", "second"], "ranges": {"/a": ["range 0-1"]}, "routes": {"/a": ["first", "second"], "/go": ["first"], "/on": ["first"], "/out": ["first"]},
         "in_turn": [[["/a", "first"], ["/a", "second"]]]}


class Overlay(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root, self.ios, self.bin = (Path(folder.name, name) for name in ("android", "ios", "bin"))
        self.write(self.ios / overlay.TESTS / "CoreTests/Their.swift", "theirs\n")
        self.write(self.ios / overlay.TESTS / "StoreTests/Their.swift", "theirs\n")
        self.git("init", "-q")
        self.pin = self.commit()
        self.write(self.root / overlay.SOURCES / "Shared/PlainContractWriter.swift", "shared\n")
        self.write(self.root / overlay.SOURCES / "Tests/CoreTests/PlainContractA.swift", "a\n")
        self.write(self.root / overlay.SOURCES / "Tests/StoreTests/PlainContractB.swift", "b\n")
        self.rows = [row(overlay.MADE_BY, "ios-overlay.sh", "asset", "-"), row(A), row(B, "mac StoreTests")]
        self.manifest()
        self.calls = Path(folder.name, "calls")
        self.swift(GOOD)
        change = mock.patch.dict(os.environ, {"PATH": "%s:%s" % (self.bin, os.environ["PATH"]), "CALLS": str(self.calls), "FIRST": "1"})
        change.start()
        self.addCleanup(change.stop)

    def git(self, *args):
        return subprocess.run(["git", "-C", self.ios, "-c", "user.name=t", "-c", "user.email=t@t.invalid", *args],
                              check=True, capture_output=True, text=True).stdout.strip()

    def commit(self):
        self.git("add", "-A")
        self.git("commit", "-qm", "x")
        return self.git("rev-parse", "HEAD")

    def write(self, path, text):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text)

    def swift(self, does):
        self.write(self.bin / "swift", SWIFT % does)
        (self.bin / "swift").chmod(0o755)

    def manifest(self):
        self.write(self.root / contract.MANIFEST, "\n".join(["\t".join(contract.COLUMNS), *self.rows]) + "\n")

    def read(self):
        return contract.read_manifest((self.root / contract.MANIFEST).read_text())

    def sync(self, pin=None):
        contract.sync(self.root, self.ios, pin or self.pin)

    def export(self, pin=None):
        overlay.export(self.root, pin or self.pin, self.read(), "mac")

    def made(self):
        with self.assertRaisesRegex(contract.Fault, "ios-overlay.sh mac"):
            self.sync()
        self.export()
        self.sync()
        contract.lint(self.root)

    def test_the_files_come_from_a_run_and_our_tests_go_only_into_the_copy(self):
        self.made()
        self.assertEqual(json.loads((self.root / A).read_text()), {"v": [1]})
        self.assertEqual(json.loads((self.root / overlay.MADE_BY).read_text())["ios"], self.pin)
        self.assertEqual(self.git("status", "--porcelain"), "")
        self.assertIn(r"^(CoreTests|StoreTests)\.PlainContractExport", self.calls.read_text())

    def test_both_halves_go_into_each_target_and_an_old_one_goes_away(self):
        self.assertRaises(contract.Fault, self.sync)
        folder = self.root / ".ios-ref" / self.pin / overlay.TESTS / "CoreTests"
        self.write(folder / "PlainContractOld.swift", "old\n")
        self.export()
        self.assertEqual({p.name for p in folder.iterdir()}, {"Their.swift", "PlainContractWriter.swift", "PlainContractA.swift"})

    def test_a_second_sync_needs_no_run(self):
        self.made()
        before = (self.root / "contract.lock").read_bytes()
        contract.clean(self.root)
        self.sync()
        self.assertEqual((self.root / "contract.lock").read_bytes(), before)

    def test_a_run_that_writes_nothing_or_not_everything_or_more_fails(self):
        self.assertRaises(contract.Fault, self.sync)
        for does, says in ((":", "was not written"), (GOOD.split(";")[0] + ";" + GOOD.split(";")[1], "b.json was not written"),
                           (GOOD + '; echo "[1]" >"$PLAIN_CONTRACT_OUT/more.json"', "more.json has no row"),
                           (GOOD + '; echo "{}" >"$PLAIN_CONTRACT_OUT/messages/a.json"', "a.json is empty"),
                           (GOOD + '; : >"$PLAIN_CONTRACT_OUT/messages/a.json"', "a.json is no JSON"),
                           (GOOD + '; echo "[$$]" >"$PLAIN_CONTRACT_OUT/messages/a.json"', r"not the same on a second run: '\[\d+\]\\n' \| '\[\d+\]"),
                           (GOOD + "; exit 1", "test: ended with 1")):
            with self.subTest(says):
                self.swift(does)
                with mock.patch("sys.stderr"), self.assertRaisesRegex(overlay.Fault, says):
                    self.export()
                self.assertFalse((self.root / ".ios-ref/made").exists())

    def test_the_second_pass_keeps_what_the_first_one_made(self):
        self.assertRaises(contract.Fault, self.sync)
        self.swift(GOOD + '; old="$PLAIN_CONTRACT_KEPT/messages/a.json"; if [ -f "$old" ]; then cat "$old"; else echo "[$$]"; fi >"$PLAIN_CONTRACT_OUT/messages/a.json.new"; '
                          'mv "$PLAIN_CONTRACT_OUT/messages/a.json.new" "$PLAIN_CONTRACT_OUT/messages/a.json"')
        self.export()
        self.sync()
        first = (self.root / A).read_bytes()
        self.export()
        self.sync()
        self.assertEqual((self.root / A).read_bytes(), first)

    def test_a_changed_test_of_ours_fails_the_lint_until_the_run_is_done_again(self):
        self.made()
        for name in ("Shared/PlainContractWriter.swift", "Tests/StoreTests/PlainContractB.swift"):
            with self.subTest(name):
                self.write(self.root / overlay.SOURCES / name, "changed " + name)
                self.assertRaisesRegex(contract.Fault, "StoreTests.*ios-overlay.sh mac", contract.lint, self.root)
                self.assertRaisesRegex(contract.Fault, "ios-overlay.sh mac", self.sync)
                self.export()
                self.sync()
                contract.lint(self.root)

    def test_a_new_pin_needs_a_new_run(self):
        self.made()
        self.write(self.ios / "more.txt", "x")
        pin = self.commit()
        before = (self.root / "contract.lock").read_bytes()
        self.assertRaisesRegex(contract.Fault, "not made yet", self.sync, pin)
        self.assertEqual((self.root / "contract.lock").read_bytes(), before)
        self.export(pin)
        self.sync(pin)
        contract.lint(self.root)

    def test_a_run_counts_for_a_later_commit_that_changes_nothing_it_reads(self):
        self.made()
        self.export()
        first = self.pin
        for name, holds in (("docs/a.md", True), ("server/main.go", True), ("docs/server/a.md", True), ("Packages/docs/a.md", False)):
            with self.subTest(name):
                self.write(self.ios / name, name)
                self.pin = self.commit()
                if not holds:
                    self.assertRaisesRegex(contract.Fault, "not made yet", self.sync)
                    continue
                self.sync()
                contract.lint(self.root)
                self.assertEqual(json.loads((self.root / overlay.MADE_BY).read_text())["ios"], self.pin)
                self.assertEqual(json.loads((self.root / ".ios-ref/made/mac/made-by.json").read_text())["ios"], first)

    def test_a_server_run_reads_the_server_alone(self):
        self.write(self.ios / "server/main.go", "a")
        pins = [self.commit()]
        self.write(self.ios / "Packages/More.swift", "b")
        pins.append(self.commit())
        self.write(self.ios / "server/main.go", "c")
        pins.append(self.commit())
        for pin in pins:
            self.assertRaises(contract.Fault, self.sync, pin)       # it leaves the copy
        same = lambda run, a, b: overlay.same_for(self.root, run, pins[a], pins[b])
        self.assertEqual([same("server", 0, 1), same("server", 1, 2), same("mac", 0, 1), same("mac", 1, 2)], [True, False, False, True])
        self.assertFalse(overlay.same_for(self.root, "mac", "0" * 40, pins[0]))
        self.write(self.ios / "PlainUITests/Support/Server.swift", "d")
        pins.append(self.commit())
        self.assertRaises(contract.Fault, self.sync, pins[3])
        self.assertEqual([same(run, 2, 3) for run in ("mac", "pages", "simulator")], [True, False, False])
        self.write(self.root / ".ios-ref" / pins[1] / "docs/more.md", "edited")
        self.assertRaisesRegex(overlay.Fault, "not the pinned tree", same, "mac", 1, 2)

    def test_an_edited_file_is_not_taken_over(self):
        self.made()
        contract.clean(self.root)
        self.write(self.root / A, "[3]\n")
        self.assertRaisesRegex(contract.Fault, "a.json is not the pinned file", contract.lint, self.root)
        self.assertRaisesRegex(contract.Fault, "a.json: not made yet", self.sync)

    # Review r1, 1: what waits in made/ is taken over only as the two passes wrote it.
    def test_bytes_changed_after_the_run_are_not_taken_over(self):
        self.assertRaises(contract.Fault, self.sync)
        for text in ("", "[9]"):
            with self.subTest(text):
                self.export()
                (self.root / ".ios-ref/made/mac" / A).write_text(text)
                self.assertRaisesRegex(contract.Fault, "a.json: .*not as the run wrote it", self.sync)
                self.assertFalse((self.root / A).exists())

    def test_what_waits_without_a_hash_is_not_taken_over(self):
        self.assertRaises(contract.Fault, self.sync)
        self.export()
        path = self.root / ".ios-ref/made/mac/made-by.json"
        about = json.loads(path.read_text())
        del about["files"]
        path.write_text(json.dumps(about))
        self.assertRaisesRegex(contract.Fault, "not as the run wrote it", self.sync)

    # Review r1, 2: made-by.json counts only with the hash and the pin of the lock.
    def test_an_edited_made_by_adopts_nothing(self):
        self.made()
        self.write(self.ios / "more.txt", "x")
        pin = self.commit()
        contract.clean(self.root)
        path = self.root / overlay.MADE_BY
        path.write_text(path.read_text().replace(self.pin, pin))
        self.assertRaisesRegex(contract.Fault, "not made yet", self.sync, pin)
        path.write_text(path.read_text().replace(pin, self.pin) + " ")
        self.assertRaisesRegex(contract.Fault, "not made yet", self.sync)

    def test_files_made_for_another_pin_of_the_lock_are_not_taken_over(self):
        self.made()
        rows, old = self.read(), contract.read_lock(self.root)[1]
        contract.clean(self.root)
        self.assertTrue(overlay.take(self.root, self.pin, rows, old, self.pin))
        self.assertRaisesRegex(overlay.Fault, "not made yet", overlay.take, self.root, self.pin, rows, old, "0" * 40)

    # Review r1, 3: the copy must be the pinned tree, whole, right before our files go in.
    def test_a_changed_copy_of_the_tree_is_not_used(self):
        self.assertRaises(contract.Fault, self.sync)
        self.export()                                            # our own files are in it now, and that is no fault
        self.export()
        tree = self.root / ".ios-ref" / self.pin
        theirs = tree / overlay.TESTS / "CoreTests/Their.swift"
        def edit(): theirs.write_text("theirs, edited\n")
        def more(): self.write(tree / "Packages/PlainKit/Sources/New.swift", "new\n")
        def ours_elsewhere(): self.write(tree / "Packages/PlainKit/Sources/PlainContractNew.swift", "new\n")
        def gone(): theirs.unlink()
        def runs(): theirs.chmod(0o755)
        def no_commit(): (self.root / ".ios-ref" / (self.pin + ".commit")).write_text("tree 0\n")
        for change in (edit, more, ours_elsewhere, gone, runs, no_commit):
            with self.subTest(change.__name__):
                change()
                self.calls.write_text("")
                self.assertRaisesRegex(overlay.Fault, "not the pinned tree", self.export)
                self.assertEqual(self.calls.read_text(), "")
                self.sync()
                self.export()

    # Review r1, 4: both passes against the manifest, and no list of cases is empty.
    def test_a_second_pass_that_writes_more_or_less_fails(self):
        self.assertRaises(contract.Fault, self.sync)
        for does, says in ((GOOD + '; case "$PLAIN_CONTRACT_OUT" in */second/*) echo "[1]" >"$PLAIN_CONTRACT_OUT/more.json";; esac', "more.json has no row"),
                           (GOOD + '; case "$PLAIN_CONTRACT_OUT" in */second/*) rm "$PLAIN_CONTRACT_OUT/messages/a.json";; esac', "a.json was not written")):
            with self.subTest(says):
                self.swift(does)
                self.assertRaisesRegex(overlay.Fault, says, self.export)

    def test_a_file_with_an_empty_list_of_cases_fails(self):
        self.assertRaises(contract.Fault, self.sync)
        for text in ('{"_note": "x", "answers": []}', '{"answers": [1], "more": {}}', '{"_note": "x"}', '"x"', "[]"):
            with self.subTest(text):
                self.swift(GOOD + "; echo '%s' >\"$PLAIN_CONTRACT_OUT/messages/a.json\"" % text)
                self.assertRaisesRegex(overlay.Fault, "a.json (has no cases|is empty)", self.export)

    def test_a_row_says_run_and_target(self):
        for wrong in (row(A, "CoreTests"), row(A, "moon CoreTests"), row("contract/x.json"), row(A, ios="docs/a.json"), row(A, state="ported"),
                      row(overlay.MADE_BY, "me", "asset", "-")):
            with self.subTest(wrong):
                self.assertRaises(contract.Fault, contract.read_manifest, "\t".join(contract.COLUMNS) + "\n" + wrong + "\n")

    def coming(self):
        self.assertRaises(contract.Fault, self.sync)
        self.rows += [kotlin("a.json", state="pending SP-2"), kotlin("b.json", "SomeKotlinTest, mac StoreTests", "pending SP-2"), kotlin("c.json", "-"),
                      "\t".join(["asset", "android", "ready", overlay.OPENED, "-", "ios-overlay.sh", "-", "01", "-", "-", "-"])]
        self.manifest()
        self.export()
        self.sync()
        contract.lint(self.root)                                 # Kotlin wrote nothing yet
        for name in ("a.json", "b.json"):
            self.write(self.root / overlay.ANDROID / name, cases(fixed="a" + name[0], enc="bb" + name[0] + "1", ct="bb" + name[0] + "2"))
        self.assertRaisesRegex(contract.Fault, "a.json is there: .*say ready", contract.lint, self.root)
        self.rows = [line.replace("pending SP-2", "ready") for line in self.rows]
        self.manifest()
        self.sync()
        self.swift(READS)

    def come_in(self, given=None):
        overlay.come_in(self.root, self.pin, self.read(), given)

    def test_what_the_pinned_swift_opened_is_recorded_and_the_lint_holds_kotlin_to_it(self):
        self.coming()
        self.assertRaisesRegex(contract.Fault, "a.json: the pinned Swift has not opened it", contract.lint, self.root)
        self.come_in()
        self.assertIn(r"^(CoreTests|StoreTests)\.PlainContractImport", self.calls.read_text())
        contract.lint(self.root)
        good = (self.root / overlay.OPENED).read_bytes()
        same = (self.root / overlay.ANDROID / "b.json").read_text()
        self.write(self.root / overlay.ANDROID / "b.json", cases(fixed="ab", enc="cc01", ct="cc02"))
        self.assertRaisesRegex(contract.Fault, "b.json: the pinned Swift has not opened it", contract.lint, self.root)
        self.write(self.root / overlay.ANDROID / "b.json", same)
        contract.lint(self.root)
        tests = self.root / overlay.SOURCES / "Tests/CoreTests/PlainContractImportA.swift"
        self.write(tests, "import\n")                            # changes no export, and asks for another import
        with self.assertRaises(contract.Fault) as caught:
            contract.lint(self.root)
        self.assertEqual(str(caught.exception).count("\n"), 0)
        self.assertIn("a.json: the pinned Swift", str(caught.exception))
        self.come_in()
        contract.lint(self.root)
        tests.unlink()
        (self.root / overlay.OPENED).write_bytes(good)
        contract.lint(self.root)

    # Review r2, 2: the whole set, in the folder and in the record.
    def test_the_lint_wants_every_file_and_every_entry(self):
        self.coming()
        self.come_in()
        record, file = self.root / overlay.OPENED, self.root / overlay.ANDROID / "a.json"
        good, text = json.loads(record.read_text()), file.read_text()
        less = {**good, "files": {name: value for name, value in good["files"].items() if not name.endswith("a.json")}}
        more = {**good, "files": {**good["files"], overlay.ANDROID + "old.json": {}}}
        for about, here, says in ((good, None, "a.json is missing"), (less, None, "a.json is missing"), (less, text, "a.json: the pinned Swift has not opened"),
                                  (more, text, "old.json is in .* and in no row"), (None, None, "a.json is missing")):
            with self.subTest(says):
                record.write_text(json.dumps(about)) if about else record.unlink()
                file.write_text(text) if here else (file.unlink() if file.exists() else None)
                self.assertRaisesRegex(contract.Fault, says, contract.lint, self.root)
        (self.root / overlay.ANDROID / "b.json").unlink()            # all of them gone is no way out
        self.assertRaisesRegex(contract.Fault, "b.json is missing", contract.lint, self.root)

    # Review r2, 1: a random seal is Kotlin's own. The Swift files hold a seal of the same message under another name.
    def test_a_seal_that_is_a_copy_is_refused_by_the_run_and_by_the_lint(self):
        self.swift(GOOD + """; echo '{"answers": [{"name": "fixed", "enc": "dd01", "sig": "f9", "more": [{"enc": "dd05", "blob": "dd02", "ct": "dd03"}]}]}' >"$PLAIN_CONTRACT_OUT/messages/a.json\"""")
        self.coming()
        self.come_in()
        path = self.root / overlay.ANDROID / "a.json"
        other = json.loads((self.root / overlay.ANDROID / "b.json").read_text())["answers"][1]
        for text, says in ((cases(enc="dd01"), "enc of .* is in contract/vectors/"), (cases(enc="DD05"), "enc of .* is in contract/vectors/"),
                           (cases(ct="dd03"), "ct of .* is in contract/vectors/"), (cases(blob="dd02"), "blob of .* is in contract/vectors/"),
                           (cases(sig="f9"), "sig of .* is in contract/vectors/"), (cases(enc="dd01", ephemeral_private="00"), "enc of .* is in contract/vectors/"),
                           (cases(enc="aa01"), "enc of .* is also"), (cases(ct="aa02"), "ct of .* is also"),
                           (cases({**RANDOM, "name": "third", "ct": "ee"}), "enc of .* is also"), (cases(enc=other["enc"]), "enc of .* is also"), ("no json", "a.json is no JSON")):
            with self.subTest(says=says, text=text):
                path.write_text(text)
                self.calls.write_text("")
                self.assertRaisesRegex(overlay.Fault, says, self.come_in)
                self.assertEqual(self.calls.read_text(), "")
                self.assertRaisesRegex(contract.Fault, says, contract.lint, self.root)
        path.write_text(json.dumps({"answers": [{**FIXED, "enc": "dd01", "ct": "dd03"}, {**RANDOM, "enc": "ee01", "ct": "ee02"}]}))      # fixed keys give the same bytes
        self.come_in()
        contract.lint(self.root)

    # A file of an app target, which no test target can import.
    def test_a_file_of_an_app_goes_beside_ours_unchanged(self):
        self.write(self.ios / "PlainShare/Input.swift", "input\n")
        self.pin = self.commit()
        with self.assertRaises(contract.Fault):                    # nothing is made yet, but the export is there
            self.sync()
        tree, name = self.root / overlay.EXPORTS / self.pin, "Tests/CoreTests/PlainContractA.swift"
        self.write(self.root / overlay.SOURCES / name, "// Beside it: PlainShare/Input.swift\na\n")
        for _ in range(2):                                         # a second run finds its own copy and is not stopped by it
            overlay.install(self.root, tree, ["CoreTests"])
            self.assertEqual((tree / overlay.TESTS / "CoreTests/PlainContractBesideInput.swift").read_text(), "input\n")
        self.write(self.root / overlay.SOURCES / name, "a\n")
        overlay.install(self.root, tree, ["CoreTests"])
        self.assertFalse((tree / overlay.TESTS / "CoreTests/PlainContractBesideInput.swift").exists())
        for wrong in ("PlainShare/None.swift", "../Input.swift"):
            self.write(self.root / overlay.SOURCES / name, "// Beside it: %s\n" % wrong)
            self.assertRaisesRegex(overlay.Fault, "the pin has no file", overlay.install, self.root, tree, ["CoreTests"])

    # Review r2, 3: the bytes that Swift opened are the bytes that are recorded.
    def test_the_record_is_of_the_bytes_that_swift_read(self):
        self.coming()
        path, real = self.root / overlay.ANDROID / "a.json", overlay.install
        good, bad = path.read_bytes(), cases(enc="cc01", ct="cc02").encode()
        kept = self.root / "good"
        kept.write_bytes(good)

        def install(*args):
            real(*args)
            path.write_bytes(bad)
        self.swift("cp '%s' '%s'; " % (kept, path) + READS)
        with mock.patch.object(overlay, "install", install):
            self.come_in()
        self.assertEqual(json.loads((self.root / overlay.OPENED).read_text())["files"][overlay.ANDROID + "a.json"]["sha256"], overlay.digest(good))
        (self.root / overlay.OPENED).unlink()
        with mock.patch.object(overlay, "install", install):
            self.swift(READS)                                      # Swift reads the good bytes, and the file is another one at the end
            self.assertRaisesRegex(overlay.Fault, "a.json changed during the run", self.come_in)
        self.assertFalse((self.root / overlay.OPENED).exists())

    def test_an_import_that_read_nothing_or_not_everything_fails_and_records_nothing(self):
        self.coming()
        for does, says in ((":", "a.json: no Swift test read it"), (READS.replace(', "b.json"', ","), "b.json: no Swift test read it"),
                           (READS.replace('"opened": 2', '"opened": 0'), "opened 0 cases"), (READS.replace('"refused": 3', '"refused": 0'), "refused 0"),
                           (READS.replace("sha256(data)", "sha256(b'')"), "read other bytes"), (READS + "; exit 1", "test: ended with 1")):
            with self.subTest(says):
                self.swift(does)
                with mock.patch("sys.stderr"), self.assertRaisesRegex(overlay.Fault, says):
                    self.come_in()
                self.assertFalse((self.root / overlay.OPENED).exists())

    def test_a_missing_or_empty_input_fails_before_anything_runs(self):
        self.coming()
        self.calls.write_text("")
        (self.root / overlay.ANDROID / "a.json").write_text("")
        self.assertRaisesRegex(overlay.Fault, "a.json is missing or empty", self.come_in)
        (self.root / overlay.ANDROID / "a.json").unlink()
        self.assertRaisesRegex(overlay.Fault, "a.json is missing or empty", self.come_in)
        self.assertEqual(self.calls.read_text(), "")

    def pages(self, does):
        """The server of the UI tests, built by a stand-in for swiftc. `does` is what the program does."""
        support = self.ios / "PlainUITests/Support"
        for name in overlay.SERVER + ["media-clip.mp4"]:
            self.write(support / name, name)
        self.pin = self.commit()
        self.write(self.root / overlay.SOURCES / "Tests/PlainUITests/PlainContractPages.swift", "p\n")
        self.rows = [row(overlay.MADE_BY, "ios-overlay.sh", "asset", "-")] + [row("contract/test-pages/" + name, "pages PlainUITests", "asset", "-") for name in ("a.html", "a-second.html", "index.json")]
        self.write(self.root / overlay.SOURCES / "pages.json", json.dumps(PAGES))
        self.write(self.bin / "index.json", json.dumps(page_index()))
        self.manifest()
        self.assertRaisesRegex(contract.Fault, "ios-overlay.sh pages", self.sync)
        self.write(self.bin / "program", "#!/bin/sh\ncd \"$PLAIN_CONTRACT_OUT\" || exit 9\n%s\n" % does)
        self.write(self.bin / "xcrun", """#!/bin/sh
case "$*" in *--show-sdk-path) echo /sdk; exit;; esac
echo "$@" >>"$CALLS"
while [ "$1" != -o ]; do shift; done
cp "%s/program" "$2" && chmod 755 "$2"
""" % self.bin)
        (self.bin / "xcrun").chmod(0o755)

    def test_the_pages_run_builds_the_pinned_server_with_our_main_part_and_saves_what_it_answers(self):
        self.pages("""grep -q TestServer "$1" && [ -f "$(dirname "$0")/media-clip.mp4" ] || exit 8; echo page >a.html; echo 2 >a-second.html; cp "%s/index.json" .""" % self.bin)
        overlay.export(self.root, self.pin, self.read(), "pages")
        self.sync()
        contract.lint(self.root)
        self.assertEqual((self.root / "contract/test-pages/a.html").read_text(), "page\n")
        for name in overlay.SERVER + ["PlainContractPages.swift", "PlainContractWriter.swift"]:
            self.assertIn("/" + name, self.calls.read_text())
        self.assertEqual(self.git("status", "--porcelain"), "")
        self.write(self.root / overlay.SOURCES / "pages.json", json.dumps({**PAGES, "routes": {**PAGES["routes"], "/b": ["first"]}}))
        self.assertRaisesRegex(contract.Fault, "/b is not in it", contract.lint, self.root)
        self.write(self.root / overlay.SOURCES / "pages.json", json.dumps(PAGES))
        self.write(self.root / overlay.SOURCES / "Tests/PlainUITests/PlainContractPages.swift", "other\n")
        self.assertRaisesRegex(contract.Fault, "ios-overlay.sh pages", contract.lint, self.root)

    def test_a_pages_run_that_is_not_whole_leaves_nothing(self):
        index = "echo 2 >a-second.html; echo '%s' >index.json" % json.dumps(page_index())
        self.pages("")
        for does, says in ((index, "a.html was not written"), (index + "; : >a.html", "a.html is empty"), (index + "; date +%s%N >a.html; echo $$ >>a.html", "not the same"),
                           (index + "; echo page >a.html; echo page >b.html", "b.html has no row"), ("echo page >a.html; echo '{\"routes\": []}' >index.json", "no cases"),
                           ("echo 'pages: a route is new'; exit 1", "ended with 1")):
            with self.subTest(says):
                self.write(self.bin / "program", "#!/bin/sh\ncd \"$PLAIN_CONTRACT_OUT\" || exit 9\n%s\n" % does)
                with mock.patch("sys.stderr"), self.assertRaisesRegex(overlay.Fault, says):
                    overlay.export(self.root, self.pin, self.read(), "pages")
                self.assertFalse((self.root / ".ios-ref/made").exists())
        tree = self.root / ".ios-ref" / self.pin
        self.write(tree / "PlainUITests/Support/TestServer.swift", "edited")
        self.assertRaisesRegex(overlay.Fault, "not the pinned tree", overlay.export, self.root, self.pin, self.read(), "pages")

    def test_a_pages_run_that_lacks_an_answer_in_both_passes_leaves_nothing(self):
        self.pages("echo page >a.html; echo 2 >a-second.html; cp \"%s/index.json\" ." % self.bin)
        whole = page_index()
        a, go, on, out = whole["routes"]
        def with_a(**change): return {"routes": [{**a, **change}, go, on, out]}
        cases = (
            ("/go is not in it", {"routes": [a, on, out]}),
            ("/new is not in tools/ios-overlay/pages.json", {"routes": whole["routes"] + [{**go, "request": "/new"}]}),
            ("/a is in it twice", {"routes": [a] + whole["routes"]}),
            ("/a has other answers", with_a(answers=a["answers"][:1], as_first=["second", "range 0-1"])),
            ("/a answers these as the first: ; it has to be: range 0-1", with_a(as_first=[])),
            ("/a answers these as the first: range 0-1, second; ", with_a(as_first=["range 0-1", "second"])),      # one with an answer of its own
            ("/a answers these as the first: range 0-1, range 0-1; ", with_a(as_first=["range 0-1", "range 0-1"])),
            ("the variants are not", {"variants": {"first": []}}),
            ("the requests in turn are not", {"in_turn": [{"name": "n", "steps": page_index()["in_turn"][0]["steps"][:1]}]}),
            ("a-second.html belongs to no answer", with_a(answers=[a["answers"][0], {**a["answers"][1], "body": {"count": 1}}]) | {"in_turn": [{"name": "n", "steps": [
                {"request": "/a", "when": "first", "headers": []}, {"request": "/a", "when": "second", "headers": []}]}]}),
            ("b.html is not there", with_a(answers=[{**a["answers"][0], "body": {"file": "b.html"}}, a["answers"][1]])),
            ("/go leads to /b, which has no answer", {"routes": [a, {**go, "answers": [{**go["answers"][0], "headers": [{"name": "Location", "value": "/b"}]}]}, on, out]}),
            ("/on leads to /a\\?x, which has no answer", {"routes": [a, go, {**on, "answers": [{**on["answers"][0], "headers": [
                {"name": "Location", "value": "http://127.0.0.1:{{port}}/a?x"}]}]}, out]}),
        )
        for says, change in cases:
            with self.subTest(says):
                self.write(self.bin / "index.json", json.dumps(page_index(**change)))
                self.assertRaisesRegex(overlay.Fault, says, overlay.export, self.root, self.pin, self.read(), "pages")
                self.assertFalse((self.root / ".ios-ref/made").exists())

    # Rules review, 4: a smaller export is no smaller contract. rules.json is kept by hand and says how much there is.
    def test_a_file_of_rules_that_lost_cases_is_refused_by_the_run_and_by_the_lint(self):
        def step(do="open", after=("w", "t", "p"), **more): return {"do": do, "answer": None, "sent": [], "after": list(after), **more}
        def rules(steps, **more): return {"scripts": [{"name": "one", "steps": steps}, {"name": "two", "steps": [step("ask", answers=["yes"]) | {}]}], **more}
        part = {"members": ["a: false, true"], "new": {"x": "0"}, "cases": {"new": "", "a": "x=1"}, "tables": {"x": {"inputs": ["a"], "answers": ["0", "1"], "table": "01"}}}
        def asked(value):
            for one in value["scripts"][1]["steps"]:
                one.pop("answer", None)
            return value
        whole = asked(rules([step(), step(after=("w", "p", "p")), step(after=("w", "p", "p"))], chrome=part, unread=[1, 2]))
        self.write(self.root / overlay.RULES, json.dumps({"files": {A: overlay.measure(whole)}}))
        self.assertEqual(overlay.measure(whole)["calls, and those that did something"], {"open": [3, 2], "ask": [1, 1]})
        text = self.root / "rules.json"
        self.swift('mkdir -p "$PLAIN_CONTRACT_OUT/messages" "$PLAIN_CONTRACT_OUT/storage"; cp "%s" "$PLAIN_CONTRACT_OUT/messages/a.json"; echo "[2]" >"$PLAIN_CONTRACT_OUT/storage/b.json"' % text)
        self.assertRaises(contract.Fault, self.sync)
        text.write_text(json.dumps(whole))
        self.export()
        self.sync()
        contract.lint(self.root)
        cases = (
            ("scripts/one is 2, and .* says 3", {**whole, "scripts": [{"name": "one", "steps": whole["scripts"][0]["steps"][:2]}, whole["scripts"][1]]}),
            ("scripts/two is null", {**whole, "scripts": whole["scripts"][:1]}),
            (r"open is \[3, 1\]", {**whole, "scripts": [{"name": "one", "steps": [step(), step(), step()]}, whole["scripts"][1]]}),
            ("a step without all its parts", {**whole, "scripts": [{"name": "one", "steps": [step(after=())] * 3}, whole["scripts"][1]]}),
            ("chrome/cases is", {**whole, "chrome": {**part, "cases": {"new": ""}}}),
            ("chrome/new is", {**whole, "chrome": {**part, "new": {"y": "0"}}}),
            ("chrome/tables/x is", {**whole, "chrome": {**part, "tables": {"x": {**part["tables"]["x"], "table": "0"}}}}),
            ("chrome/members is", {**whole, "chrome": {**part, "members": ["a: false"]}}),
            ("unread is 1", {**whole, "unread": [1]}),
            ("more is 1, and .* says null", {**whole, "more": [1]}),
        )
        for says, value in cases:
            with self.subTest(says):
                text.write_text(json.dumps(value))
                self.assertRaisesRegex(overlay.Fault, says, self.export)
        lost = json.loads((self.root / overlay.RULES).read_text())
        lost["files"][A]["unread"] = 3
        (self.root / overlay.RULES).write_text(json.dumps(lost))
        self.assertRaisesRegex(contract.Fault, "unread is 2, and .* says 3", contract.lint, self.root)

    def test_the_simulator_run_goes_through_the_pinned_script_and_its_build_folder_is_no_edit_of_the_copy(self):
        self.write(self.ios / "scripts/test.sh", """#!/bin/sh
echo "test.sh $@" >>"$CALLS"
[ -s "$XCODE_XCCONFIG_FILE" ] && [ -n "$TEST_RUNNER_PLAIN_CONTRACT_KEPT" ] && [ -f build/pkg/product ] || exit 8
mkdir -p "$TEST_RUNNER_PLAIN_CONTRACT_OUT/messages" "$TEST_RUNNER_PLAIN_CONTRACT_OUT/../web-scripts"
echo '{"v": [1]}' >"$TEST_RUNNER_PLAIN_CONTRACT_OUT/messages/a.json"
echo 'a()' >"$TEST_RUNNER_PLAIN_CONTRACT_OUT/../web-scripts/a.js"
""")
        (self.ios / "scripts/test.sh").chmod(0o755)
        self.pin = self.commit()
        self.write(self.bin / "xcodebuild", """#!/bin/sh
echo "xcodebuild $@" >>"$CALLS"
grep -q enable-private-imports "$XCODE_XCCONFIG_FILE" || exit 8
while [ "$1" != -derivedDataPath ]; do shift; done
mkdir -p "$2" && echo x >"$2/product"
""")
        (self.bin / "xcodebuild").chmod(0o755)
        self.write(self.root / overlay.SOURCES / "Tests/CoreTests/PlainContractA.swift", "struct PlainContractExportA {\nstruct PlainContractExportB {\n")
        self.rows = [row(overlay.MADE_BY, "ios-overlay.sh", "asset", "-"), row(A, "simulator CoreTests"), row("contract/web-scripts/a.js", "simulator CoreTests", "asset", "-")]
        self.manifest()
        self.assertRaisesRegex(contract.Fault, "ios-overlay.sh simulator", self.sync)
        for _ in range(2):
            overlay.export(self.root, self.pin, self.read(), "simulator")
        self.sync()
        contract.lint(self.root)
        self.assertEqual((self.root / "contract/web-scripts/a.js").read_text(), "a()\n")
        calls = [line for line in self.calls.read_text().splitlines() if line.startswith("test.sh")]
        self.assertEqual(calls, ["test.sh --swift none --no-ui --no-retry --devices 17 --package-ios CoreTests/PlainContractExportA,CoreTests/PlainContractExportB"] * 4)
        self.write(self.root / ".ios-ref" / self.pin / "scripts/build/x", "edited")
        self.assertRaisesRegex(overlay.Fault, "not the pinned tree", overlay.export, self.root, self.pin, self.read(), "simulator")

    def test_a_file_whose_run_must_wait_is_left_out_until_its_exporter_changes(self):
        self.made()
        name, ours = overlay.VECTORS + "messages/late.json", self.root / overlay.SOURCES / "Tests/CoreTests/PlainContractLate.swift"
        self.write(ours, '#if canImport(UIKit)\nContract.write("messages/late.json")\n')
        def mark(text):
            self.rows = self.rows[:3] + [row(name, "simulator CoreTests").replace("\tready\t", "\t%s\t" % text)]
            self.manifest()
        mark("ready")
        self.assertRaisesRegex(contract.Fault, "late.json: not made yet", self.sync)
        mark("waits " + overlay.digest(ours.read_bytes())[:12])
        self.sync()                                               # the mac run's files of the same target are not old by it
        contract.lint(self.root)
        self.assertFalse((self.root / name).exists())
        self.write(ours, '#if canImport(UIKit)\nContract.write("messages/late.json", 2)\n')
        self.assertRaisesRegex(contract.Fault, "older than PlainContractLate.swift", self.sync)
        self.assertRaisesRegex(contract.Fault, "older than PlainContractLate.swift", contract.lint, self.root)

    def test_cases_by_hand_after_the_pin_are_copied_and_held(self):
        self.made()
        name = overlay.VECTORS + "messages/new.json"
        self.rows.append("\t".join(["vector", "design", contract.AFTER, name, "-", "by hand", "-", "05", "-", "-", "none"]))
        self.manifest()
        self.assertRaisesRegex(contract.Fault, "new.json is missing", self.sync)
        self.write(self.root / contract.BY_HAND / "messages/new.json", "1\n")
        self.sync()
        contract.lint(self.root)
        self.assertEqual((self.root / name).read_text(), "1\n")
        self.write(self.root / contract.BY_HAND / "messages/new.json", "2\n")
        self.assertRaisesRegex(contract.Fault, "is not as in", contract.lint, self.root)

    def test_the_go_side_runs_every_test_of_ours(self):
        self.write(self.ios / "server/internal/ids/ids.go", "package ids\n")
        self.pin = self.commit()
        self.manifest()
        self.assertRaises(contract.Fault, self.sync)
        self.write(self.root / overlay.SOURCES / "server/internal/ids/plaincontract_test.go", "package ids\nfunc TestPlainContractA(t *testing.T) {\nfunc TestPlainContractB(t *testing.T) {\n")
        said = "--- PASS: TestPlainContractA (0.00s)\n"
        for more in ("", "--- PASS: TestPlainContractB (0.00s)\n"):
            self.write(self.bin / "go", "#!/bin/sh\ntest -f internal/ids/plaincontract_test.go -a -f internal/ids/ids.go -a -n \"$PLAIN_CONTRACT\" || exit 9\nprintf -- '%s'\n" % (said + more).replace("\n", "\\n"))
            (self.bin / "go").chmod(0o755)
            if more:
                overlay.agree(self.root, self.pin, self.read(), self.root / overlay.VECTORS)
            else:
                self.assertRaisesRegex(overlay.Fault, "did not run: TestPlainContractB", overlay.agree, self.root, self.pin, self.read(), self.root / overlay.VECTORS)
        self.assertFalse((self.root / ".ios-ref" / self.pin / "server/internal/ids/plaincontract_test.go").exists())

    def test_another_folder_is_read_and_not_recorded(self):
        self.coming()
        self.come_in(self.root / overlay.ANDROID)
        self.assertFalse((self.root / overlay.OPENED).exists())

    def test_a_name_that_could_be_theirs_is_refused(self):
        self.assertRaises(contract.Fault, self.sync)
        self.write(self.root / overlay.SOURCES / "Tests/CoreTests/Their.swift", "ours\n")
        self.assertRaisesRegex(overlay.Fault, "begins with PlainContract", self.export)


if __name__ == "__main__":
    unittest.main()
