#!/usr/bin/env python3
"""The iPhone's colours, asked of the pinned Swift itself (docs/plan/03, step P3-01).

    palette.py write <iOS tree> <file>   builds the pinned palette into a small Mac Catalyst program and writes what it answers, as JSON:
                                         every colour in each of the eight looks (scripts/contract-sync.sh runs it; needs Xcode's swiftc)
    palette.py check [<repo root>]       the file is there and whole. PaletteTests holds the Kotlin `Palette` to it.

Not here: the colours that are the system's (`label`, `secondaryLabel`). Catalyst answers with the Mac's, not the iPhone's.
"""
import re
import subprocess
import sys
import tempfile
from pathlib import Path

from command import command, fault_list, read_json, write_json
from source import Fault

OUTPUT = "contract/generated/palette.json"
FOLDER = "Packages/PlainKit/Sources/DesignSystem/"
FILES = ["Palette.swift", "Palette+Messages.swift", "BrandArt.swift", "SunArt.swift", "PrivateLook.swift"]
SYSTEM = {"textPrimary", "textSecondary", "placeholderInk"}      # placeholderInk by day is secondaryLabel; its dark looks stand in PaletteTests
LOOKS = ["light", "dark", "light private", "dark private", "light high", "dark high", "light private high", "dark private high"]
TOKEN = re.compile(r"^(\s*)public static let (\w+)", re.M)
MAIN = """
import Foundation
import UIKit
@main struct Answers {
    @MainActor static func main() {
        func all(_ color: UIColor) -> [String] {
            (0 ..< 8).map { look in
                let traits = UITraitCollection {
                    $0.userInterfaceStyle = look & 1 != 0 ? .dark : .light
                    $0[PrivateLook.self] = look & 2 != 0
                    $0.accessibilityContrast = look & 4 != 0 ? .high : .normal
                }
                var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
                color.resolvedColor(with: traits).getRed(&r, green: &g, blue: &b, alpha: &a)
                return ([a, r, g, b].map { String(format: "%%02X", Int(($0 * 255).rounded())) }).joined()
            }
        }
        let answers: [(String, [UIColor])] = [%s]
        for (name, colors) in answers { print(name, colors.map { all($0).joined(separator: " ") }.joined(separator: " | "), separator: "\\t") }
    }
}
"""


def tokens(text):
    """The names of a palette's colours, `Mark.sky` for one of the enum inside it, and whether each is a list."""
    names, mark = [], False
    for line in text.splitlines():
        if re.match(r"    public enum Mark\b", line):
            mark = True
        elif mark and line == "    }":
            mark = False
        found = re.match(r"\s*public static let (\w+)(: \[UIColor\])?", line)
        if found:
            names.append((("Mark." if mark else "") + found[1], bool(found[2])))
    return names


def write(tree, out):
    texts = {name: (tree / FOLDER / name).read_text() for name in FILES}
    names = [found for name in FILES[:2] for found in tokens(texts[name])]
    asked = [(name, many) for name, many in names if name not in SYSTEM]
    if len(names) < 80 or len(names) != sum(len(TOKEN.findall(texts[name])) for name in FILES[:2]):
        raise Fault(FOLDER + FILES[0], 0, "%d colours read, not the ones that are there" % len(names))
    with tempfile.TemporaryDirectory() as folder:
        folder = Path(folder)
        for name, text in texts.items():
            (folder / name).write_text(text)
        (folder / "Answers.swift").write_text(MAIN % ", ".join('("%s", %s)' % (name, "Palette.%s" % name if many else "[Palette.%s]" % name) for name, many in asked))
        sdk = subprocess.run(["xcrun", "--sdk", "macosx", "--show-sdk-path"], check=True, capture_output=True, text=True).stdout.strip()
        ios = sdk + "/System/iOSSupport"
        build = subprocess.run(["xcrun", "swiftc", "-swift-version", "6", "-parse-as-library", "-target", "arm64-apple-ios26.0-macabi", "-sdk", sdk,
                                "-Fsystem", ios + "/System/Library/Frameworks", "-I", ios + "/usr/lib/swift", "-L", ios + "/usr/lib/swift",
                                "-o", str(folder / "answers"), *[str(folder / name) for name in FILES + ["Answers.swift"]]], capture_output=True, text=True)
        if build.returncode:
            raise Fault(FOLDER + FILES[0], 0, "the pinned palette did not build:\n" + build.stderr[-3000:])
        said = subprocess.run([str(folder / "answers")], check=True, capture_output=True, text=True, timeout=60).stdout
    colors = {}
    for line in said.splitlines():
        name, values = line.split("\t")
        colors[name] = [dict(zip(LOOKS, value.split())) for value in values.split(" | ")]
    write_json(out, {"count": len(colors), "looks": LOOKS, "colors": colors, "of the system": sorted(SYSTEM)})


def check(root):
    made = read_json(root / OUTPUT)
    faults = ["%s: %s" % (name, "not eight looks") for name, colors in made["colors"].items()
              for color in colors if sorted(color) != sorted(LOOKS) or not all(re.fullmatch("[0-9A-F]{8}", value) for value in color.values())]
    if made["count"] != len(made["colors"]):
        faults.append("the count is not the number of colours")
    fault_list("palette", faults)
    return "palette: %d colours of the iPhone app" % made["count"]


if __name__ == "__main__":
    sys.exit(command(__doc__, write, check))
