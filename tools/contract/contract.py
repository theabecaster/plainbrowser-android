#!/usr/bin/env python3
"""The pinned copy of the iOS files Android is built against (docs/plan/01, 2.9 and 4.2).

    contract.py sync --ios <iOS repo> [<ref>]   make contract/ and contract.lock again from that commit (default: the pin)
    contract.py lint                            contract/ is what the lock says; needs no iOS repo
    contract.py clean                           remove the exports in .ios-ref/

The iOS repo is only read, with git archive at a commit: its working tree is never looked at. contract/manifest.tsv says what
is copied and is the one file there that people edit; run sync after an edit.

One sync or clean runs at a time in a worktree; another one waits, and a lint waits for them. A sync that fails leaves contract/
as it was. A sync that is killed does too, or it had everything ready: then the next sync or clean finishes it first.
"""
import argparse
import fcntl
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
from collections import namedtuple
from contextlib import contextmanager
from pathlib import Path

import overlay

TOOLS = Path(__file__).resolve().parents[1]
MANIFEST, LOCK, EXPORTS = "contract/manifest.tsv", "contract.lock", ".ios-ref"
STAGING, READY = "new-", "ready"              # in .ios-ref/, beside the exports
COLUMNS = ["kind", "source", "state", "destination", "ios path", "writer", "readers", "owner", "group", "blocks", "direction"]
Row = namedtuple("Row", [name.replace(" ", "_") for name in COLUMNS])
# "source" is an iOS file that is not copied, only watched: its hash is in the lock, so a bump that changes it says so.
# "folder" copies nothing: it says that every file of an iOS folder has a row of its own, so a new one there stops the sync.
KINDS = {"vector", "asset", "generated", "source", "folder"}
FROM_IOS = {"ios", "fixture"}                  # copied as they are; "fixture" is a vector that iOS publishes
FROM_ANDROID = {"android", "android-only"}     # in contract-android/, written by Kotlin
DESIGN = "design"                             # of something the pin does not have: written by us from the plan's design
AFTER, BY_HAND = "after the pin", "tools/contract/after-the-pin/"      # iOS changed a rule after the pin; until the pin has it, the cases are ours, by hand
# Files of an earlier pin that tests still read, until the step that brings our code to the new ones: parity/held/<path in contract/>.
HELD, HELD_LIST, HELD_COLUMNS = "parity/held", "parity/held/held.tsv", ["file", "ios", "sha256", "ended by"]
DIRECTIONS = {"swift", "kotlin", "both", "none"}
GENERATORS = {
    "contract/generated/signposts.json": "parity/signposts.py",
    "contract/generated/fixed-choices.json": "parity/fixed-choices.py",
    "contract/generated/palette.json": "parity/palette.py",
    "contract/generated/motion.json": "parity/motion.py",
    "contract/generated/ui-tests.json": "parity/ui-tests.py",
    "contract/generated/strings.json": "strings/strings.py",
}
LOCK_HEAD = "# Written by scripts/contract-sync.sh. Never edited by hand.\n"


Fault = overlay.Fault


def digest(data):
    return hashlib.sha256(data).hexdigest()


def read_manifest(text):
    rows, seen, head = [], set(), False
    for number, line in enumerate(text.splitlines(), 1):
        where = "%s:%d" % (MANIFEST, number)
        if line.startswith("#"):
            continue
        cells = line.split("\t")
        if not head:
            if cells != COLUMNS:
                raise Fault("%s: the first row names the columns: %s" % (where, ", ".join(COLUMNS)))
            head = True
            continue
        if len(cells) != len(COLUMNS) or any(not cell or cell != cell.strip() for cell in cells):
            raise Fault("%s: a row has %d cells, none empty (- for none), with a tab between them" % (where, len(COLUMNS)))
        row = Row(*cells)
        problem = row_problem(row)
        if problem:
            raise Fault("%s: %s" % (where, problem))
        key = row.ios_path if row.kind == "source" else row.destination
        if (row.kind == "source", key) in seen:
            raise Fault("%s: %s has two rows" % (where, key))
        seen.add((row.kind == "source", key))
        rows.append(row)
    if not head:
        raise Fault("%s: no rows" % MANIFEST)
    return rows


def row_problem(row):
    for path in (row.destination, row.ios_path):
        if path.startswith("/") or ".." in path.split("/") or "//" in path:
            return "%s is not a plain path" % path
    if row.kind not in KINDS:
        return "the kind %s is not known" % row.kind
    if not re.fullmatch(r"ready|ported|pending SRV-\d+(, SRV-\d+)*|pending SP-\d+|pending E\d+|after the pin|waits [0-9a-f]{12}", row.state):
        return "the state %s is not known" % row.state
    if (row.kind == "vector") != (row.direction in DIRECTIONS) or (row.kind != "vector" and row.direction != "-"):
        return "a vector, and only a vector, has a direction: %s" % ", ".join(sorted(DIRECTIONS))
    if row.kind != "folder" and (row.destination.endswith("/") or row.ios_path.endswith("/")):
        return "one row is one file; only the kind folder ends with /"
    if row.kind == "source":
        return None if row.source == "ios" and row.destination == "-" and row.ios_path != "-" else "a source row has an iOS path and no destination"
    if row.kind == "generated":
        return None if row.source == "generator" and row.destination in GENERATORS else "no generator writes %s" % row.destination
    if row.source == DESIGN:
        # The row says who writes the file, so that nobody waits for a run of the pin. Until then there is no file.
        return None if row.kind == "vector" and (row.state.startswith("pending ") or row.state == AFTER) and row.ios_path == "-" and row.destination.startswith(overlay.VECTORS) \
            else "a file from the design is a vector in %s that is pending, or by hand after the pin, and has no iOS path" % overlay.VECTORS
    if row.state == AFTER:
        return "only a file from the design is %s" % AFTER
    if row.source in FROM_ANDROID:
        return None if row.destination.startswith("contract-android/") else "a file Kotlin writes is in contract-android/"
    if row.source not in FROM_IOS:
        return overlay.row_problem(row) if row.source == "overlay" else "the source %s is not known" % row.source
    if not row.destination.startswith("contract/") or row.destination == MANIFEST:
        return "a copied file is in contract/"
    if row.kind == "folder" and not (row.destination.endswith("/") and row.ios_path.endswith("/")):
        return "a folder ends with / on both sides"
    if row.state != "ready" or row.ios_path == "-":
        return "a copied file is ready and has an iOS path"
    return None


def read_lock(root):
    path = root / LOCK
    if not path.is_file():
        raise Fault("%s is missing: run scripts/contract-sync.sh" % LOCK)
    text = path.read_text()
    pin, files, sources = None, {}, {}
    for line in text.splitlines()[1:]:
        found = re.fullmatch(r"(?:ios ([0-9a-f]{40})|(file|source) ([0-9a-f]{64}) (\S.*))", line)
        if not found or (found[1] and pin):
            raise Fault("%s: a line is not in its form: run scripts/contract-sync.sh" % LOCK)
        if found[1]:
            pin = found[1]
        else:
            (files if found[2] == "file" else sources)[found[4]] = found[3]
    if text != write_lock(pin, files, sources):
        raise Fault("%s: not as the script writes it: run scripts/contract-sync.sh" % LOCK)
    return pin, files, sources


def write_lock(pin, files, sources):
    lines = ["ios %s" % pin]
    lines += ["file %s %s" % (files[name], name) for name in sorted(files)]
    lines += ["source %s %s" % (sources[name], name) for name in sorted(sources)]
    return LOCK_HEAD + "\n".join(lines) + "\n"


def present(root, folder):
    """Every file and link under a folder, by its path from the root. Finder's .DS_Store is no file of ours."""
    found = []
    for base, folders, names in os.walk(root / folder):
        links = [name for name in folders if (Path(base) / name).is_symlink()]
        found += [str((Path(base) / name).relative_to(root)) for name in names + links if name != ".DS_Store"]
    return sorted(found)


def by_hand(root, row):
    path = root / BY_HAND / row.destination.replace(overlay.VECTORS, "", 1)
    if not path.is_file():
        raise Fault("%s: %s is missing" % (row.destination, path.relative_to(root)))
    return path.read_bytes()


def held(root):
    """Faults of what is held back. It is as it was pinned, the pin has another one by now, and a row says which step ends it."""
    here = [name for name in present(root, HELD) if name != HELD_LIST] if (root / HELD).is_dir() else []
    path = root / HELD_LIST
    if not path.is_file():
        return ["%s: no %s" % (name, HELD_LIST) for name in here]
    first, *lines = path.read_text().splitlines() or [""]
    rows = [line.split("\t") for line in lines]
    if first.split("\t") != HELD_COLUMNS or any(len(row) != len(HELD_COLUMNS) or not all(row) for row in rows):
        return ["%s has the columns %s" % (HELD_LIST, ", ".join(HELD_COLUMNS))]
    faults = []
    for file, ios, sha, _ in rows:
        name, now = HELD + "/" + file, root / "contract" / file
        if name not in here or not re.fullmatch("[0-9a-f]{40}", ios) or digest((root / name).read_bytes()) != sha:
            faults.append("%s is not the file of the earlier pin" % name)
        elif not now.is_file() or digest(now.read_bytes()) == sha:
            faults.append("%s: contract/%s is no newer one, so nothing is held back" % (name, file))
    listed = [HELD + "/" + row[0] for row in rows]
    return faults + ["%s has no row, or two, in %s" % (name, HELD_LIST) for name in sorted(set(here) | set(listed)) if listed.count(name) != 1]


def lint(root):
    faults = []
    pin, files, sources = read_lock(root)
    manifest = root / MANIFEST
    if not manifest.is_file():
        raise Fault("%s is missing" % MANIFEST)
    rows = [row for row in read_manifest(manifest.read_text()) if row.kind != "folder"]
    wanted = {row.destination for row in rows if row.kind != "source" and (row.source != DESIGN or row.state == AFTER) and not row.state.startswith("waits ") and row.destination.startswith("contract/")} | {MANIFEST}
    watched = {row.ios_path for row in rows if row.kind == "source"}
    here = present(root, "contract")
    for name in here:
        path = root / name
        if path.is_symlink():
            faults.append("%s is a link" % name)
        elif name not in files:
            faults.append("%s is not in %s%s" % (name, LOCK, "" if name in wanted else " and in no row of the manifest"))
        elif digest(path.read_bytes()) != files[name]:
            faults.append("%s is not the pinned file; contract/ is never edited by hand (scripts/contract-sync.sh writes it)" % name)
    faults += ["%s is missing" % name for name in sorted((set(files) | wanted) - set(here))]
    faults += ["%s has a row in the manifest and no hash in %s" % (name, LOCK) for name in sorted((wanted - set(files)) | (watched - set(sources)))]
    faults += ["%s is in %s and in no row of the manifest" % (name, LOCK) for name in sorted((set(files) - wanted) | (set(sources) - watched))]
    android = {row.destination for row in rows if row.source in FROM_ANDROID}
    faults += ["%s is in no row of the manifest" % name for name in present(root, "contract-android") if name not in android]
    faults += ["%s is not as in %s: run scripts/contract-sync.sh" % (row.destination, BY_HAND) for row in rows
               if row.state == AFTER and by_hand(root, row) != ((root / row.destination).read_bytes() if (root / row.destination).is_file() else None)]
    faults += overlay.lint(root, pin, rows)
    faults += held(root)
    if faults:
        raise Fault("\n".join(faults))
    print("contract: %d files are as pinned at iOS %s" % (len(files), pin[:9]))


@contextmanager
def turn(root, alone):
    """Waits until no other run of this worktree is in the way. The system lets go when the run ends, however it ends."""
    folder = os.open(str(root), os.O_RDONLY)
    try:
        fcntl.flock(folder, fcntl.LOCK_EX if alone else fcntl.LOCK_SH)
        yield
    finally:
        os.close(folder)


def git(ios, *args):
    done = subprocess.run(["git", "-C", str(ios)] + list(args), capture_output=True)
    if done.returncode:
        raise Fault("git %s in the iOS repo: %s" % (args[0], done.stderr.decode().strip()))
    return done.stdout


def export(root, ios, sha, staging):
    """The whole tree at the commit in .ios-ref/<sha>, always fresh, each file checked against git's own hash."""
    folder = root / EXPORTS / sha
    fresh = staging / "tree"
    fresh.mkdir()
    archive = subprocess.Popen(["git", "-C", str(ios), "archive", sha], stdout=subprocess.PIPE)
    unpacked = subprocess.run(["tar", "-x", "-C", str(fresh)], stdin=archive.stdout)
    archive.stdout.close()
    if archive.wait() or unpacked.returncode:
        raise Fault("git archive of %s failed" % sha)
    tree = {}
    for entry in git(ios, "ls-tree", "-r", "-z", sha).decode().split("\0")[:-1]:
        about, name = entry.split("\t", 1)
        mode, _, blob = about.split()
        if mode not in ("100644", "100755"):
            raise Fault("ios:%s is a link or a submodule, which this script does not know" % name)
        data = (fresh / name).read_bytes()
        if hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest() != blob:
            raise Fault("ios:%s: the export is not the file in git" % name)
        tree[name] = data
    if folder.exists():
        os.rename(str(folder), str(staging / "old"))
    os.rename(str(fresh), str(folder))
    (root / EXPORTS / (sha + ".commit")).write_bytes(git(ios, "cat-file", "commit", sha))      # overlay.py checks the copy with it
    return folder, tree


def generate(folder, rows, staging):
    """Runs the generators side by side. Each reads the export and writes one file."""
    jobs, made, faults = [], {}, []
    for row in rows:
        if row.kind == "generated":
            out = staging / Path(row.destination).name
            command = [sys.executable, str(TOOLS / GENERATORS[row.destination]), "write", str(folder), str(out)]
            jobs.append((row, out, subprocess.Popen(command, stderr=subprocess.PIPE, text=True)))
    for row, out, job in jobs:
        _, said = job.communicate()
        if job.returncode:
            faults.append("%s: %s" % (row.destination, said.strip()))
        else:
            made[row.destination] = out.read_bytes()
    if faults:
        raise Fault("\n".join(faults))
    return made


def settle(root):
    """Ends what a killed run left: a set of changes that was ready is put in place, the rest is thrown away."""
    exports = root / EXPORTS
    ready = exports / READY
    if (ready / LOCK).is_file():
        # First everything that goes, then the list of it, and only then what comes. So a run that goes on after a killed one never
        # removes what that one had put there, where a file became a folder or a folder became a file.
        gone = ready / "remove.json"
        if gone.is_file():
            for name in json.loads(gone.read_text()):
                path = root / name
                if path.is_symlink() or path.exists():
                    os.unlink(str(path))
                for parent in path.parents:
                    if parent == root / "contract" or (parent.is_dir() and any(parent.iterdir())):
                        break
                    if parent.is_dir():
                        os.rmdir(str(parent))
            os.unlink(str(gone))
        for name in present(ready, "contract"):
            (root / name).parent.mkdir(parents=True, exist_ok=True)
            os.replace(str(ready / name), str(root / name))
        os.replace(str(ready / LOCK), str(root / LOCK))         # last: until then the lint fails
    if exports.is_dir():
        for path in exports.iterdir():
            if path.name == READY or path.name.startswith(STAGING):
                shutil.rmtree(str(path))


def sync(root, ios, ref):
    settle(root)
    old_pin, old_files, old_sources = read_lock(root) if (root / LOCK).is_file() else (None, {}, {})
    ref = ref or old_pin
    if not ref:
        raise Fault("no %s yet: name the iOS commit" % LOCK)
    manifest = (root / MANIFEST).read_bytes()
    rows = read_manifest(manifest.decode())
    sha = git(ios, "rev-parse", "--verify", "--end-of-options", ref + "^{commit}").decode().strip()
    (root / EXPORTS).mkdir(exist_ok=True)
    staging = Path(tempfile.mkdtemp(prefix=STAGING, dir=str(root / EXPORTS)))
    try:
        folder, tree = export(root, ios, sha, staging)
        files, sources = {MANIFEST: manifest}, {}
        faults = []
        files.update({row.destination: by_hand(root, row) for row in rows if row.state == AFTER})
        for row in rows:
            if row.kind in ("generated", "folder") or row.source in FROM_ANDROID or row.source in ("overlay", DESIGN):
                continue
            if row.ios_path not in tree:
                faults.append("ios:%s is not in the pin" % row.ios_path)
            elif row.kind == "source":
                sources[row.ios_path] = digest(tree[row.ios_path])
            else:
                files[row.destination] = tree[row.ios_path]
        for folder_row in [row for row in rows if row.kind == "folder"]:
            for name in tree:
                target = folder_row.destination + name[len(folder_row.ios_path):]
                if name.startswith(folder_row.ios_path) and not any(row.ios_path == name and row.destination == target for row in rows):
                    faults.append("ios:%s has no row in the manifest that copies it to %s" % (name, target))
        if faults:
            raise Fault("\n".join(sorted(faults)))
        files.update(generate(folder, rows, staging))
        files.update(overlay.take(root, sha, rows, old_files, old_pin))

        before = {}
        for name in present(root, "contract"):
            if name not in files and name not in old_files:
                raise Fault("%s is not a file of this script. Take it away, or give it a row in the manifest" % name)
            path = root / name
            before[name] = None if path.is_symlink() else path.read_bytes()
        lock = write_lock(sha, {name: digest(data) for name, data in files.items()}, sources)

        ready = staging / READY
        for name, data in {**files, LOCK: lock.encode()}.items():
            if name == LOCK or before.get(name) != data:
                (ready / name).parent.mkdir(parents=True, exist_ok=True)
                (ready / name).write_bytes(data)
        (ready / "remove.json").write_text(json.dumps(sorted(set(before) - set(files))))
        os.rename(str(ready), str(root / EXPORTS / READY))      # from here on the change happens, whatever becomes of this run
    finally:
        shutil.rmtree(str(staging), ignore_errors=True)
    settle(root)
    report(old_pin, sha, before, files, old_sources, sources)


def clean(root):
    settle(root)
    if (root / EXPORTS).is_dir():
        shutil.rmtree(str(root / EXPORTS))


def report(old_pin, pin, before, files, old_sources, sources):
    """What the bump changed: the list of parity work (docs/plan/01, 2.9)."""
    lines = []
    if old_pin != pin:
        lines.append("the pin goes from %s to %s" % ((old_pin or "nothing")[:9], pin[:9]))
    watched = [("ios:" + name, old_sources.get(name), sources.get(name)) for name in set(old_sources) | set(sources)]
    for name, old, new in sorted([(name, before.get(name), files.get(name)) for name in set(before) | set(files)]) + sorted(watched):
        if old == new:
            continue
        lines.append("%s  %s" % ("added  " if name not in before and old is None else "removed" if new is None else "changed", name))
        if name.startswith("contract/generated/") and old and new:
            lines += entry_changes(json.loads(old), json.loads(new))
    print("\n".join(lines) if lines else "contract: nothing changed; iOS %s, %d files" % (pin[:9], len(files)))


def entry_changes(old, new):
    lines = []
    for part in sorted(set(old) | set(new)):
        was, now = old.get(part), new.get(part)
        if isinstance(was, dict) and isinstance(now, dict):
            for name in sorted(set(was) | set(now)):
                if was.get(name) != now.get(name):
                    lines.append("    %s %s: %s" % ("+" if name not in was else "-" if name not in now else "~", part, name))
        elif was != now:
            lines.append("    ~ %s: %s, was %s" % (part, now, was))
    return lines


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", type=Path, default=TOOLS.parent)
    commands = parser.add_subparsers(dest="command", required=True)
    syncing = commands.add_parser("sync")
    syncing.add_argument("--ios", type=Path, required=True)
    syncing.add_argument("ref", nargs="?")
    commands.add_parser("lint")
    commands.add_parser("clean")
    asked = parser.parse_args()
    try:
        with turn(asked.root, alone=asked.command != "lint"):
            if asked.command == "sync":
                sync(asked.root, asked.ios, asked.ref)
            elif asked.command == "lint":
                lint(asked.root)
            else:
                clean(asked.root)
    except Fault as fault:
        print("contract: %s" % str(fault).replace("\n", "\ncontract: "), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
