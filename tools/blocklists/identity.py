#!/usr/bin/env python3
"""One name for what the blocker was built from: the matcher and the rules that share out the lists, the tool that writes the engines, the exact
crates (Cargo.lock has their checksums, and with the crate's version the format of its files), the compiler, and the raw lists.

    python3 tools/blocklists/identity.py                   prints it, for build.sh: it goes into the library and the index
    python3 tools/blocklists/identity.py check <folder>    build/blocker: every part is of this checkout, and no file differs from the index

Gradle runs the check before it packs the folder, and the library refuses engines of another build when they are loaded.
"""
import hashlib
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RUST, TOOL = "engine/content-blocking/rust", "tools/blocklists"
PLACES = [f"{RUST}/Cargo.toml", f"{RUST}/Cargo.lock", f"{RUST}/build.sh", f"{RUST}/blocker/Cargo.toml", f"{RUST}/blocker/src", f"{RUST}/jni/Cargo.toml", f"{RUST}/jni/src",
          f"{TOOL}/Cargo.toml", f"{TOOL}/src", f"{TOOL}/raw"]
WORD = "plain-blocker-build:"
LIBRARIES = ["jniLibs/arm64-v8a/libplainblocker.so", "jniLibs/x86_64/libplainblocker.so"]
ENGINES = {"network.engine", "pages.engine", "cookies.engine"}


def identity(root):
    whole = hashlib.sha256()
    for place in PLACES:
        path = root / place
        for file in sorted(path.rglob("*")) if path.is_dir() else [path]:
            if file.is_file() and not file.name.startswith("."):
                whole.update(f"{file.relative_to(root).as_posix()}\t{hashlib.sha256(file.read_bytes()).hexdigest()}\n".encode())
    return WORD + whole.hexdigest()


def faults(folder, name):
    index = folder / "assets/index.tsv"
    libraries = [*(folder / name for name in LIBRARIES), *sorted((folder / "host").glob("libplainblocker.*"))]
    if len(libraries) <= len(LIBRARIES) or not all(path.is_file() for path in [index, *libraries]):
        return ["a part is missing"]
    found = [f"{path.relative_to(folder)} is of another build" for path in libraries if name.encode() not in path.read_bytes()]
    first, *rows = index.read_text().splitlines()
    if first != f"build\t{name}":
        found.append("assets are of another build")
    named = {}
    for row in rows:
        file, digest, size = row.split("\t")
        named[file] = (digest, int(size))
    there = {path.name: path for path in index.parent.iterdir() if path.name not in ("index.tsv", "NOTICE.txt")}
    if set(named) != set(there) or len(named) != len(rows) or not ENGINES < set(named):
        found.append("the index names other files than there are")
    for file, path in there.items():
        data = path.read_bytes()
        if file in named and named[file] != (hashlib.sha256(data).hexdigest(), len(data)):
            found.append(f"{file} is not the file of the index")
    return found


def main(arguments):
    name = identity(ROOT)
    if not arguments:
        print(name)
    elif arguments[0] == "check" and len(arguments) == 2:
        found = faults(Path(arguments[1]), name)
        if found:
            sys.exit("\n".join(f"{arguments[1]}: {one}" for one in found) + "\nrun engine/content-blocking/rust/build.sh")
        print(name)
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main(sys.argv[1:])
