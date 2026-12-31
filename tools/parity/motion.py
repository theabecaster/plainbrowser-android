#!/usr/bin/env python3
"""The iPhone's springs, durations and shares of motion, asked of the pinned Swift itself, and what its own SpringDriver
shows frame by frame (docs/plan/03, step P3-02).

    motion.py write <iOS tree> <file>   builds the pinned Motion and SpringDriver into a small Mac Catalyst program and writes what it answers,
                                        as JSON (scripts/contract-sync.sh runs it; needs Xcode's swiftc)
    motion.py check [<repo root>]       the file is there and whole. MotionTests and SpringTests hold the Kotlin to it.

A spring is Apple's `SwiftUI.Spring`, so the curves are its answers and nobody's formula. An `Animation` does not say its numbers: it is
compared with the spring of the same name, or with the one its declaration writes, and stands here as that spring.
"""
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path

from command import command, fault_list, read_json, write_json
from source import Fault

OUTPUT = "contract/generated/motion.json"
FOLDER = "Packages/PlainKit/Sources/DesignSystem/"
VOCABULARY = ["Motion.swift", "MotionKinds.swift", "MotionTracking.swift", "MotionEnsured.swift", "PaperMotion.swift"]
FILES = VOCABULARY + ["SpringDriver.swift", "Tokens.swift"]
NAMES = re.compile(r"^    public static let (\w+)", re.M)
FLICKED = re.compile(r"^    public static func (\w+)\(flicked: Bool\) -> Spring\b", re.M)
MAIN = Path(__file__).with_name("motion.swift")
NANOSECONDS = 1_000_000_000


def build(tree, folder):
    texts = {name: (tree / FOLDER / name).read_text() for name in FILES}
    names = [name for file in VOCABULARY for name in NAMES.findall(texts[file])]
    flicked = [name for file in VOCABULARY for name in FLICKED.findall(texts[file])]
    if len(names) < 60 or len(flicked) != 2 or len(set(names)) != len(names):
        raise Fault(FOLDER + FILES[0], 0, "%d constants and %d springs of a flick read, not the ones that are there" % (len(names), len(flicked)))
    # Of the paper only its numbers: the first extension. What draws it needs the rest of the design system.
    texts["PaperMotion.swift"] = texts["PaperMotion.swift"].split("\n}\n")[0] + "\n}\n#endif\n"
    for name, text in texts.items():
        (folder / name).write_text(text)
    asked = ['say("%s", Motion.%s)' % (name, name) for name in names]
    asked += ['say("%s%s", Motion.%s(flicked: %s))' % (name, "Flicked" if flick == "true" else "", name, flick) for name in flicked for flick in ("false", "true")]
    (folder / "Answers.swift").write_text(MAIN.read_text().replace("/* tokens */", "\n        ".join(asked)))
    sdk = subprocess.run(["xcrun", "--sdk", "macosx", "--show-sdk-path"], check=True, capture_output=True, text=True).stdout.strip()
    ios = sdk + "/System/iOSSupport"
    done = subprocess.run(["xcrun", "swiftc", "-swift-version", "6", "-default-isolation", "MainActor", "-parse-as-library", "-D", "DEBUG",
                           "-target", "arm64-apple-ios26.0-macabi", "-sdk", sdk,
                           "-Fsystem", ios + "/System/Library/Frameworks", "-I", ios + "/usr/lib/swift", "-L", ios + "/usr/lib/swift",
                           "-o", str(folder / "answers"), *[str(folder / name) for name in FILES + ["Answers.swift"]]], capture_output=True, text=True)
    if done.returncode:
        raise Fault(FOLDER + FILES[0], 0, "the pinned motion did not build:\n" + done.stderr[-3000:])
    return names


def number(value, kind):
    """A time in whole nanoseconds, as every length of time in contract/; a share or a distance as it is."""
    return {"ns": round(value * NANOSECONDS)} if kind == "TimeInterval" else {"value": value}


def write(tree, out):
    with tempfile.TemporaryDirectory() as folder:
        folder = Path(folder)
        names = build(tree, folder)
        done = subprocess.run([str(folder / "answers")], capture_output=True, text=True, timeout=120)
    if done.returncode:
        raise Fault(FOLDER + FILES[0], 0, "the pinned motion did not answer:\n" + done.stderr[-3000:])
    said = json.loads(done.stdout)
    unknown = [token["name"] for token in said["tokens"] if token["is"] == "unknown"]
    if unknown:
        raise Fault(FOLDER + FILES[0], 0, "a form this script does not know: " + ", ".join(unknown))
    tokens = {}
    for token in said["tokens"]:
        name, kind = token["name"], token["is"]
        if kind == "spring":
            tokens[name] = {"spring_ns": round(token["duration"] * NANOSECONDS), "bounce": round(token["bounce"], 9)}
            if token["delay"]:
                tokens[name]["delay_ns"] = round(token["delay"] * NANOSECONDS)
        elif kind == "ease":
            tokens[name] = {"curve": token["curve"], "ns": round(token["duration"] * NANOSECONDS)}
        elif kind == "curve":
            tokens[name] = {"curve": token["curve"]}
        else:
            tokens[name] = number(token["value"], kind)
    if len(tokens) != len(names) + 4:
        raise Fault(FOLDER + FILES[0], 0, "%d answers to %d names" % (len(tokens), len(names)))
    for trace in said["traces"]:        # in one line each: thousands of numbers
        trace["bounce"] = round(trace["bounce"], 9)
        trace["at"], trace["values"] = (" ".join(json.dumps(value) for value in trace[key]) for key in ("at", "values"))
    settling = [" ".join(json.dumps(value) for value in row) for row in said["settling"]]
    write_json(out, {"count": len(tokens), "tokens": tokens, "settling": settling, "traces": said["traces"]})


def check(root):
    made = read_json(root / OUTPUT)
    faults = ["%s says nothing" % name for name, token in made["tokens"].items() if not set(token) & {"spring_ns", "ns", "value", "curve"}]
    if made["count"] != len(made["tokens"]):
        faults.append("the count is not the number of tokens")
    faults += ["the trace %s does not end on its target" % trace["name"] for trace in made["traces"]
               if not trace["values"] or float(trace["values"].split()[-1]) != (trace["turn"] or trace)["to"] or trace["values"].count(" ") != trace["at"].count(" ")]
    rates = {trace["hz"] for trace in made["traces"]}
    if rates != {60, 90, 120}:
        faults.append("traces at %s Hz" % sorted(rates))
    fault_list("motion", faults)
    return "motion: %d constants and %d springs frame by frame of the iPhone app" % (made["count"], len(made["traces"]))


if __name__ == "__main__":
    sys.exit(command(__doc__, write, check))
