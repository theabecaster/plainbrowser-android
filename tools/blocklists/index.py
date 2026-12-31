#!/usr/bin/env python3
"""Writes index.tsv into a folder of engine files and raw lists: what they were built from, then name, sha256 and size of each file.

    python3 tools/blocklists/index.py <folder> <the word of identity.py>
"""
import hashlib
import sys
from pathlib import Path


def index(folder, build):
    files = sorted(path for path in folder.iterdir() if path.suffix in (".engine", ".txt") and path.name != "NOTICE.txt")
    return f"build\t{build}\n" + "".join(f"{path.name}\t{hashlib.sha256(path.read_bytes()).hexdigest()}\t{path.stat().st_size}\n" for path in files)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    folder = Path(sys.argv[1])
    (folder / "index.tsv").write_text(index(folder, sys.argv[2]))
