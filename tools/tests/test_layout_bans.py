#!/usr/bin/env python3
"""scripts/lib/layout_bans.py."""
import importlib.util
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
made = importlib.util.spec_from_file_location("bans", ROOT / "scripts/lib/layout_bans.py")
bans = importlib.util.module_from_spec(made)
made.loader.exec_module(bans)

BANNED = (
    "Build.MODEL", "Build.BRAND", "Build.MANUFACTURER", "Build.DEVICE", "Build.PRODUCT", "import android.os.Build.MODEL",
    "resources.configuration.orientation", "newConfig.orientation", "getConfiguration().orientation", "configuration\n    .orientation", "view?.configuration?.orientation",
    "LocalConfiguration.current.orientation", "x == Configuration.ORIENTATION_LANDSCAPE", "ORIENTATION_PORTRAIT",
    "resources.displayMetrics.widthPixels", "metrics.heightPixels", "display.getRealSize(point)", "display.getRealMetrics(m)", "windowManager.defaultDisplay", "manager.getDefaultDisplay()",
    "windowManager.maximumWindowMetrics", "manager.getMaximumWindowMetrics()", "calculator.computeMaximumWindowMetrics(activity)",
    "configuration.smallestScreenWidthDp", "configuration.screenWidthDp", "configuration.screenHeightDp",
)
FREE = (
    "resources.displayMetrics.density", "LinearLayout(place).apply { orientation = LinearLayout.VERTICAL }", "fold.orientation == FoldingFeature.Orientation.VERTICAL",
    "Build.VERSION.SDK_INT >= 36", "Build.HARDWARE", "windowManager.currentWindowMetrics", "MeasureSpec.getSize(spec)", "view.display", "bitmap.width",
    "// never Build.MODEL", "/* widthPixels\n heightPixels */", "/** `Configuration.ORIENTATION_PORTRAIT` */",
)


class BansCase(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)

    def put(self, path, text=""):
        file = self.root / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text)
        return file

    def test_each_ban_alone(self):
        for code in BANNED:
            with self.subTest(code):
                self.put("ui/shell/src/main/kotlin/A.kt", f"\nval a = {code}\n")
                self.assertEqual(len(bans.faults(self.root)), 1, bans.faults(self.root))

    def test_what_is_free(self):
        for code in FREE:
            with self.subTest(code):
                self.put("ui/shell/src/main/kotlin/A.kt", code)
                self.assertEqual(bans.faults(self.root), [])

    def test_the_place_is_named(self):
        self.put("ui/shell/src/main/kotlin/A.kt", "/* one\n two */\nval page = \"https://a.example/\"; val a = metrics.widthPixels\n")
        [fault] = bans.faults(self.root)
        self.assertTrue(fault.startswith("ui/shell/src/main/kotlin/A.kt:3: 'widthPixels'"), fault)

    def test_where_it_holds(self):
        code = "val a = metrics.widthPixels"
        for path in ("platform/android/src/main/kotlin/A.kt", "ui/shell/src/androidTest/kotlin/A.kt", "app/src/testFullDebug/kotlin/A.kt", "uitests/src/main/kotlin/A.kt",
                     "testing/phone/src/main/kotlin/A.kt", "benchmark/src/main/kotlin/A.kt", "baselineprofile/src/main/kotlin/A.kt", "spikes/a/src/main/kotlin/A.kt",
                     "ui/shell/build/generated/A.kt", "build/a/A.kt", ".claude/worktrees/a/ui/shell/src/main/kotlin/A.kt"):
            self.put(path, code)
        self.assertEqual(bans.faults(self.root), [])
        self.put("app/src/devFullDebug/kotlin/A.kt", code)
        self.put("app/src/main/java/A.java", code)
        self.put("platform/strings/src/main/kotlin/A.kt", code)
        self.assertEqual(len(bans.faults(self.root)), 3)

    def test_folders_of_resources(self):
        for path in ("values-land", "layout-port", "values-sw600dp", "values-es-sw600dp-night"):
            with self.subTest(path):
                file = self.put(f"ui/shell/src/main/res/{path}/a.xml")
                self.assertEqual(len(bans.faults(self.root)), 1)
                file.unlink()
        for path in ("values-night", "values-w600dp", "values-es", "values"):
            self.put(f"ui/shell/src/main/res/{path}/a.xml")
        self.assertEqual(bans.faults(self.root), [])


if __name__ == "__main__":
    unittest.main()
