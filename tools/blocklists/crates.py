#!/usr/bin/env python3
"""The licences of the blocker's crates. crates.tsv has a row for every crate of Cargo.lock; gradle/licenses.tsv says which licences
may be linked into the app; what only a build needs has to name one.

    python3 tools/blocklists/crates.py check [root]     no network and no cargo: part of the lint
    python3 tools/blocklists/crates.py write            after a change of Cargo.lock; asks cargo, and reads every file of the crates in the app
"""
import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RUST = "engine/content-blocking/rust"
HEAD = """# The crates of Cargo.lock, written by tools/blocklists/crates.py: name, version, checksum, where, licence as the crate names it.
# "app": a part of libplainblocker.so. "build": runs on a Mac alone, as a macro, a build script or the tool in tools/blocklists.
"""


def locked(text):
    """(name, version) -> checksum, for the crates that are not our own."""
    found, strangers = {}, []
    for block in text.split("[[package]]")[1:]:
        values = dict(re.findall(r'^(\w+) = "(.*)"$', block, re.M))
        if "source" not in values:
            continue
        if values["source"] != "registry+https://github.com/rust-lang/crates.io-index":
            strangers.append(values["name"])
        found[values["name"], values["version"]] = values.get("checksum", "")
    return found, strangers


def fits(expression, allowed):
    """Whether one of the choices of an SPDX expression, all of its parts, is allowed. "/" is the old way to write OR."""
    words = re.findall(r"\(|\)|[\w.+-]+", expression.replace("/", " OR "))

    def either():
        found = both()
        while words[:1] == ["OR"]:
            words.pop(0)
            found = both() or found
        return found

    def both():
        found = one()
        while words[:1] == ["AND"]:
            words.pop(0)
            found = one() and found
        return found

    def one():
        word = words.pop(0) if words else ""
        if word == "(":
            found = either()
            return bool(words) and words.pop(0) == ")" and found
        return word in allowed

    return either() and not words


def rows(text):
    return [line.split("\t") for line in text.splitlines() if line and not line.startswith("#")]


def faults(root):
    allowed = {row[0] for row in rows((root / "gradle/licenses.tsv").read_text()) if not row[0].startswith("closed")}
    there, strangers = locked((root / RUST / "Cargo.lock").read_text())
    known = {(name, version): (checksum, where, licence) for name, version, checksum, where, licence in rows((root / RUST / "crates.tsv").read_text())}
    found = [f"{name} does not come from crates.io" for name in strangers]
    found += [f"{name} {version} is in Cargo.lock and has no row, or another checksum" for (name, version), checksum in there.items() if known.get((name, version), ("",))[0] != checksum]
    found += [f"{name} {version} has a row and is not in Cargo.lock" for name, version in known if (name, version) not in there]
    found += [f"{name} {version}: {licence} is not a licence that may be linked" for (name, version), (_, where, licence) in known.items() if (where != "build" or licence == "none") and not fits(licence, allowed)]
    # `^` lets cargo take another version by itself.
    for name, version in re.findall(r'^(\w+) = (?:\{ version = )?"([^"]+)"', (root / RUST / "Cargo.toml").read_text().split("[workspace.dependencies]")[1].split("\n[")[0], re.M):
        if not version.startswith("="):
            found.append(f"{name} is not pinned to one version in Cargo.toml")
    return found


def write():
    def cargo(*words):
        return subprocess.run(["cargo", *words], cwd=ROOT / RUST, check=True, capture_output=True, text=True).stdout

    packages = {(p["name"], p["version"]): p for p in json.loads(cargo("metadata", "--locked", "--format-version", "1"))["packages"]}
    tree = cargo("tree", "--locked", "-p", "blocker-jni", "--target", "aarch64-linux-android", "-e", "normal", "--prefix", "none", "--format", "{p}")
    # A macro comes with "(proc-macro)" and what only a macro needs comes below one, so the tree is read again without them.
    linked = set()
    for name, version in {tuple(line.split()[:2]) for line in tree.splitlines() if line.strip()}:
        targets = packages[name, version.removeprefix("v")]["targets"]
        if not any("proc-macro" in t["kind"] for t in targets) and name not in MACROS_NEED:
            linked.add((name, version.removeprefix("v")))
    there, _ = locked((ROOT / RUST / "Cargo.lock").read_text())
    lines = []
    for (name, version), checksum in sorted(there.items()):
        package = packages[name, version]
        if package["license"] == "MPL-2.0" or "MPL" in (package["license"] or ""):
            for file in Path(package["manifest_path"]).parent.rglob("*.rs"):
                if "Incompatible With Secondary Licenses" in file.read_text(errors="replace"):
                    sys.exit(f"{name}: {file.name} may not be combined with the AGPL")
        lines.append("\t".join([name, version, checksum, "app" if (name, version) in linked else "build", package["license"] or "none"]))
    (ROOT / RUST / "crates.tsv").write_text(HEAD + "\n".join(lines) + "\n")


MACROS_NEED = {"proc-macro2", "quote", "syn", "synstructure", "unicode-ident"}


def main(words):
    if words[:1] == ["write"]:
        return write()
    if words[:1] != ["check"]:
        sys.exit(__doc__)
    found = faults(Path(words[1]) if len(words) > 1 else ROOT)
    for one in found:
        print(f"crates: {one}", file=sys.stderr)
    if found:
        sys.exit(1)
    print("crates: every crate of the blocker has a licence that may be linked")


if __name__ == "__main__":
    main(sys.argv[1:])
