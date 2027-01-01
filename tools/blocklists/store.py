#!/usr/bin/env python3
"""Where a checkout finds the finished files of the blocker, which most computers cannot build: they need the one Rust of build.sh.

    python3 tools/blocklists/store.py put [<folder>]   build/blocker, or what came back from the Linux box, into the folder of the main checkout that all
                                                       worktrees share. A Mac's takes the place of the box's, never the other way around
    python3 tools/blocklists/store.py find             prints a folder that is whole and of this checkout; Gradle asks this
    python3 tools/blocklists/store.py carry            puts that into carry/blocker, which goes along with a job to another computer

The shared folder is build/blocker-store/<name>, and the name is the checksum of all that the files were built from (identity.py). Whatever is
found is checked as a whole all the same, so files of another state of the lists or the tool are never taken.
"""
import os
import shutil
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import identity  # noqa: E402

ROOT = identity.ROOT


def shared(root, name):
    """None where git does not know the folder, as in a copy on another computer."""
    done = subprocess.run(["git", "-C", root, "rev-parse", "--path-format=absolute", "--git-common-dir"], capture_output=True, text=True)
    return None if done.returncode else Path(done.stdout.strip()).parent / "build/blocker-store" / name.removeprefix(identity.WORD)


def find(root, name):
    """A folder, or None and what is wrong with each one that is there."""
    wrong = []
    for folder in (root / "build/blocker", root / "carry/blocker", shared(root, name)):
        if folder is None or not folder.is_dir():
            continue
        found = identity.faults(folder, name)
        if not found:
            return folder, []
        wrong += [f"{folder}: {one}" for one in found]
    return None, wrong


def of_a_mac(folder):
    """A Mac's files go before the Linux box's: a build on a Mac ships with them (docs/decisions.md)."""
    made = folder / "assets/made-on.txt"
    return made.is_file() and made.read_text().strip() == "mac"


def copy(source, target):
    """All of it or nothing: two may do it at once, and one may be stopped."""
    new = target.with_name(f".{target.name}-{os.getpid()}")
    target.parent.mkdir(parents=True, exist_ok=True)
    try:
        shutil.copytree(source, new, ignore=shutil.ignore_patterns(".*"))
        if target.exists():
            shutil.rmtree(target)
        new.rename(target)
    finally:
        shutil.rmtree(new, ignore_errors=True)


def main(arguments, root=ROOT):
    if arguments not in (["find"], ["carry"]) and not (arguments[:1] == ["put"] and len(arguments) < 3):
        sys.exit(__doc__)
    name = identity.identity(root)
    if arguments[0] == "put":
        source, target = Path(arguments[1]) if arguments[1:] else root / "build/blocker", shared(root, name)
        wrong = identity.faults(source, name)
        if wrong:
            sys.exit("\n".join(f"{source}: {one}" for one in wrong) + "\nrun engine/content-blocking/rust/build.sh, all three parts")
        if target is None:
            sys.exit(f"{root} is no checkout of git, so it shares with none")
    else:
        source, wrong = find(root, name)
        if source is None:
            sys.exit("\n".join(wrong + ["no files of the blocker for this checkout: run engine/content-blocking/rust/build.sh once (docs/development.md)"]))
        if arguments == ["find"]:
            return print(source)
        target = root / "carry/blocker"
    if not target.is_dir() or identity.faults(target, name) or of_a_mac(source) and not of_a_mac(target):
        copy(source, target)
    print(target)


if __name__ == "__main__":
    main(sys.argv[1:])
