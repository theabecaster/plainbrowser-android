#!/usr/bin/env python3
"""scripts/card-key-kit.sh and the refusals of scripts/card-key-emulator.sh, with a small repo and a build that only copies a source."""
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

import quiet_git  # noqa: F401

ROOT = Path(__file__).resolve().parents[2]
VAULT = "platform/android/src/main/kotlin/com/plainbrowser/platform/android/KeystoreCards.kt"
GRADLEW = f"""#!/bin/sh
out=platform/android/build/outputs/apk/androidTest/debug
mkdir -p $out && cp {VAULT} $out/android-debug-androidTest.apk
"""


class KitCase(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name).resolve() / "repo"
        self.kit = self.root.parent / "kit"
        for path, text in {VAULT: "if (!isChecked) delete()\n", "gradlew": GRADLEW}.items():
            (self.root / path).parent.mkdir(parents=True, exist_ok=True)
            (self.root / path).write_text(text)
        (self.root / "gradlew").chmod(0o755)
        (self.root / "scripts").mkdir()
        for name in ("card-key-kit.sh", "card-key-emulator.sh"):
            shutil.copy(ROOT / "scripts" / name, self.root / "scripts" / name)
        self.git("init", "-q")
        self.git("add", ".")
        self.git("-c", "user.name=a", "-c", "user.email=a", "commit", "-qm", "a")

    def git(self, *words):
        return subprocess.run(["git", *words], cwd=self.root, check=True, capture_output=True, text=True).stdout.strip()

    def build(self, *words):
        return subprocess.run(["zsh", "-f", "scripts/card-key-kit.sh", str(self.kit), *words], cwd=self.root, capture_output=True, text=True)

    def start(self):
        # No adb is there: whatever gets as far as asking for it fails in another way.
        settings = {**os.environ, "ANDROID_SERIAL": "emulator-1", "ANDROID_HOME": str(self.root / "nowhere")}
        return subprocess.run(["zsh", "-f", str(self.kit / "card-key-emulator.sh")], capture_output=True, text=True, env=settings)

    def test_a_kit_says_what_it_was_built_from(self):
        self.assertEqual(self.build().returncode, 0)
        source = (self.kit / "source").read_text()
        self.assertIn(f"commit {self.git('rev-parse', 'HEAD')}\n", source)
        self.assertIn("broken: nothing", source)
        self.assertEqual((self.kit / "tests.apk").read_text(), "if (!isChecked) delete()\n")
        self.assertIn(source, self.start().stdout)

    def test_a_tree_that_is_not_committed_is_refused(self):
        (self.root / VAULT).write_text("if (false) delete()\n")
        self.assertEqual(self.build().returncode, 2)
        self.git("checkout", VAULT)
        (self.root / "new.kt").write_text("")
        self.assertEqual(self.build().returncode, 2)
        self.assertFalse(self.kit.exists())

    def test_a_red_build_leaves_the_tree_alone_and_says_so(self):
        self.assertEqual(self.build(VAULT, "!isChecked", "false").returncode, 0)
        self.assertEqual((self.kit / "tests.apk").read_text(), "if (false) delete()\n")
        self.assertIn("broken: " + VAULT, (self.kit / "source").read_text())
        self.assertEqual(self.git("status", "--porcelain"), "")

    def test_a_break_that_hits_nothing_is_refused(self):
        self.assertEqual(self.build(VAULT, "not there", "false").returncode, 2)

    def test_another_apk_or_no_kit_is_not_run(self):
        self.build()
        (self.kit / "tests.apk").write_text("another")
        self.assertEqual(self.start().returncode, 2)
        self.assertIn("no whole kit", self.start().stderr)
        (self.kit / "sums").unlink()
        self.assertIn("no whole kit", self.start().stderr)


if __name__ == "__main__":
    unittest.main()
