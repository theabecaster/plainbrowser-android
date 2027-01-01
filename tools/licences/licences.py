#!/usr/bin/env python3
"""The licence texts and notices that go into the app as files (assets/licenses): one list of all that others made, and the texts it names. The release's libraries come
from app/gradle.lockfile, the blocker's crates from crates.tsv, and everything else from own.tsv.

    python3 tools/licences/licences.py check [root]     no network and no caches: part of the lint
    python3 tools/licences/licences.py write            after a change of a library, a crate or own.tsv; reads Gradle's and cargo's caches, which a build has filled
"""
import io
import json
import re
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MAIN, FULL = "app/src/main/assets/licenses", "app/src/full/assets/licenses"
GOOGLE = "google-licenses.txt"
# Two names: of two files with one name the app would have one.
INDEX = {MAIN: "licenses.txt", FULL: "google-libraries-licenses.txt"}
CRATES = "engine/content-blocking/rust/crates.tsv"
HEAD = "What others made and this app contains: its name, its licence, and the file here with the text or the notice.\n\n"
# The text that stands for all with this licence. One that names its authors, as MIT does, comes with each of them.
SHARED = {"Apache-2.0": "Apache-2.0-license.txt", "MPL-2.0": "MPL-2.0-license.txt", "closed": "google-licenses.txt"}
TEXT = re.compile(r"(licen[cs]e|notice|copying)", re.I)
MIT = """MIT License

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
"""


def rows(path):
    return [line.split("\t") for line in path.read_text(encoding="utf-8").splitlines() if line and not line.startswith("#")]


def libraries(root):
    """The libraries of every release, and those that only one with Google's parts has."""
    every, google = set(), set()
    for line in (root / "app/gradle.lockfile").read_text().splitlines():
        name, _, paths = line.partition("=")
        ends = [path for path in paths.split(",") if path.endswith("eleaseRuntimeClasspath")]
        if name == "empty" or line.startswith("#") or not ends:
            continue
        (google if all("Full" in path for path in ends) else every).add(name)
    return every, google


def crates(root):
    return {f"{name} {version}": licence for name, version, _, where, licence in rows(root / CRATES) if where == "app"}


def own(root):
    """what -> (licence, [(file in the repo, file in the app)], where)"""
    found = {}
    for what, licence, files, where in rows(root / "tools/licences/own.tsv"):
        pairs = [] if files == "-" else [[part.strip() for part in file.split(">")] for file in files.split(",")]
        found[what] = licence, [(pair[0], pair[1] if len(pair) > 1 else Path(pair[0]).name) for pair in pairs], [] if where == "-" else [part.strip() for part in where.split(",")]
    return found


def listed(path):
    """name -> (licence, files), as the list in the app has it."""
    lines = path.read_text(encoding="utf-8").removeprefix(HEAD).splitlines()
    return {name: (licence, [file for file in files.split(", ") if file]) for name, licence, files in (line.split("\t") for line in lines if line)}


def shipped(root):
    """Fonts, sounds and other files that go into the app as they are."""
    for kind in ("res/font", "res/raw", "assets"):
        for folder in root.glob(f"**/src/*/{kind}"):
            parts = folder.relative_to(root).parts
            source = parts[parts.index("src") + 1]
            if parts[0] not in ("testing", "spikes", "benchmark", "build", ".claude", "carry") and not re.search(r"(?i)test|debug|measure|traffic|benchmark|fault", source):
                yield from (file.relative_to(root).as_posix() for file in folder.rglob("*") if file.is_file() and not file.name.startswith("."))


def faults(root):
    found = []
    for folder in (MAIN, FULL):
        if not (root / folder / INDEX[folder]).is_file():
            return [f"{folder}/{INDEX[folder]} is not there"]
    main, full = listed(root / MAIN / INDEX[MAIN]), listed(root / FULL / INDEX[FULL])
    every, google = libraries(root)
    made, linked = own(root), crates(root)
    for wanted, there, folder in ((every | set(linked) | set(made), main, MAIN), (google, full, FULL)):
        found += [f"{name} is in the app and has no entry in {folder}/{INDEX[folder]}" for name in sorted(wanted - set(there))]
        found += [f"{name} has an entry in {folder}/{INDEX[folder]} and is not in the app" for name in sorted(set(there) - wanted)]
    beside = {"source-serif.txt", "material-symbols.txt"}
    for there, folder in ((main, MAIN), (full, FULL)):
        used = {INDEX[folder]}
        for name, (licence, files) in there.items():
            used |= set(files)
            if not files and licence != "public domain":
                found.append(f"{name} has no text")
            found += [f"{name}: {file} is not there" for file in files if file not in beside and not any((root / one / file).is_file() for one in {MAIN, folder})]
        found += [f"{folder}/{file.name} belongs to nothing in the list" for file in sorted((root / folder).iterdir()) if file.name not in used]
    for what, (licence, files, where) in made.items():
        if what in main and main[what][0] != licence:
            found.append(f"{what}: the list says {main[what][0]}, own.tsv {licence}")
        for source, file in files:
            if not (root / source).is_file():
                found.append(f"{what}: no {source}")
            elif file not in beside and (not (root / MAIN / file).is_file() or (root / MAIN / file).read_bytes() != (root / source).read_bytes()):
                found.append(f"{what}: {file} in the app is not {source}")
        found += [f"{what}: no {place}" for place in where if not (root / place).exists()]
    places = tuple(place for _, _, where in made.values() for place in where) + (MAIN + "/", FULL + "/")
    found += [f"{file} goes into the app, and own.tsv does not say whose it is" for file in sorted(shipped(root)) if not file.startswith(places)]
    return found


class Caches:
    def __init__(self, home):
        self.gradle = home / ".gradle/caches/modules-2/files-2.1"
        self.cargo = home / ".cargo/registry/src"

    def files(self, library, *kinds):
        group, name, version = library.split(":")
        return [file for file in (self.gradle / group / name / version).glob("*/*") if file.suffix in kinds and not file.stem.endswith(("-sources", "-javadoc"))]

    def licences(self, library):
        """Name and address, as its POM or that of its parent has them."""
        poms = self.files(library, ".pom")
        if not poms:
            sys.exit(f"{library}: its POM is not in Gradle's cache. Build the release once")
        text = re.sub(r"<!--.*?-->", "", poms[0].read_text(encoding="utf-8"), flags=re.S)
        found = re.search(r"<licenses>(.*?)</licenses>", text, re.S)
        if found:
            return re.findall(r"<(?:name|url)>\s*(.*?)\s*</", found[1], re.S)
        parent = re.search(r"<parent>(.*?)</parent>", text, re.S)
        if not parent:
            return []
        return self.licences(":".join(re.search(rf"<{word}>\s*(.*?)\s*</", parent[1])[1] for word in ("groupId", "artifactId", "version")))

    def texts(self, library):
        """Each licence or notice in its jar or AAR, those in the jars of an AAR too. What is for Android Studio alone does not go into an app."""
        def read(data):
            with zipfile.ZipFile(data) as box:
                for name in box.namelist():
                    if name.endswith(".jar") and not name.endswith("lint.jar"):
                        yield from read(io.BytesIO(box.read(name)))
                    elif TEXT.search(name.rsplit("/", 1)[-1]) and not name.endswith((".class", ".kt", "/")):
                        yield name.rsplit("/", 1)[-1], box.read(name).decode("utf-8", "replace")
        return [one for file in self.files(library, ".jar", ".aar") for one in read(file)]

    def crate(self, crate):
        name, version = crate.split(" ")
        found = next(iter(self.cargo.glob(f"*/{name}-{version}")), None)
        return found or sys.exit(f"{crate} is not in cargo's cache: cargo fetch")


def kind(names, known):
    """The short name of a licence, by the table of licenseCheck."""
    plain = [re.sub(r"^https?://", "", name.lower()).rstrip("/") for name in names]
    return next((short for short, name in known if name.lower() in plain), None)


def google_texts(boxes):
    """Google's libraries bring the texts of what is in them, each library the whole list again: each text once, with the names it is for."""
    names = {}
    for files in boxes:
        box = dict(files)
        text = box["third_party_licenses.txt"].encode("utf-8")
        for name, at in json.loads(box["third_party_licenses.json"]).items():
            part = text[at["start"]:at["start"] + at["length"]].decode("utf-8", "replace").strip("\n")
            names.setdefault(" ".join(part.split()), (part, set()))[1].add(name)
    return "\n\n".join(f"== {', '.join(sorted(of))}\n\n{part}" for part, of in sorted(names.values(), key=lambda one: min(one[1]))) + "\n"


def write(root, caches):
    known = [(row[0], row[1]) for row in rows(root / "gradle/licenses.tsv")]
    out = {MAIN: {}, FULL: {}}
    lists = {MAIN: {}, FULL: {}}
    for what, (licence, files, _) in own(root).items():
        for source, file in files:
            if Path(source).parent.name != "licenses" or Path(source).parts[0] != "ui":
                out[MAIN][file] = (root / source).read_text(encoding="utf-8")
        lists[MAIN][what] = licence, [file for _, file in files] or [SHARED[one] for one in [licence] if one in SHARED]
    every, google = libraries(root)
    apache = " ".join((root / "contract/web-scripts/Apache-2.0.txt").read_text().split())[:200]
    boxes = []
    for folder, names in ((MAIN, every), (FULL, google)):
        for library in names:
            closed = any(row[0] == "closed-group" and (library.split(":")[0] + ".").startswith(row[1] + ".") for row in known)
            licence = "closed" if closed else kind(caches.licences(library), known) or sys.exit(f"{library}: its licence is not in gradle/licenses.tsv")
            files = [SHARED[licence]] if licence in SHARED else []
            texts = caches.texts(library)
            if closed:
                if texts:
                    boxes.append(texts)
            else:
                # The licence itself is there once. What is more than that, a NOTICE or an author's name, is kept.
                rest = {text for name, text in texts if not (licence == "Apache-2.0" and apache in " ".join(text.split()))}
                if rest:
                    file = library.split(":")[1] + "-license.txt"
                    out[folder][file] = "\n\n".join(sorted(rest))
                    files.append(file)
            if not files:
                sys.exit(f"{library}: {licence}, and it brings no text")
            lists[folder][library] = "Google's terms" if closed else licence, files
    if boxes:
        out[FULL][GOOGLE] = google_texts(boxes)
    for crate, licence in crates(root).items():
        folder = caches.crate(crate)
        choices = re.split(r"\s+OR\s+|/", licence)
        files = []
        if "Apache-2.0" in choices or licence == "MPL-2.0":
            chosen = "Apache-2.0" if "Apache-2.0" in choices else licence
            files.append(SHARED[chosen])
            texts = [file.read_text(encoding="utf-8") for file in sorted(folder.iterdir()) if file.name.upper().startswith("NOTICE")]
            if chosen == "MPL-2.0":
                # It asks to say where its source is.
                texts.append("{0} {1}, unmodified. Its source: https://crates.io/crates/{0}/{1}\n".format(*crate.split(" ")))
        elif "MIT" in choices:
            chosen = "MIT"
            texts = [file.read_text(encoding="utf-8") for file in sorted(folder.iterdir()) if re.match(r"(?i)licen[cs]e(-mit)?(\.\w+)?$", file.name)]
            if not texts:
                people = re.search(r"^authors = \[(.*?)\]", (folder / "Cargo.toml").read_text(), re.M | re.S)
                texts = ["Copyright (c) " + ", ".join(re.sub(r"\s*<.*?>", "", name) for name in re.findall(r'"(.*?)"', people[1])) + "\n\n" + MIT]
        else:
            sys.exit(f"{crate}: {licence} is new here")
        if texts:
            file = crate.split(" ")[0] + "-license.txt"
            out[MAIN][file] = "\n\n".join(texts)
            files.append(file)
        lists[MAIN][crate] = chosen, files
    for folder, files in out.items():
        place = root / folder
        place.mkdir(parents=True, exist_ok=True)
        files[INDEX[folder]] = HEAD + "".join(f"{name}\t{licence}\t{', '.join(texts)}\n" for name, (licence, texts) in sorted(lists[folder].items(), key=lambda one: one[0].lower()))
        for old in place.iterdir():
            if old.name not in files:
                old.unlink()
        for name, text in files.items():
            (place / name).write_text(text, encoding="utf-8")


def main(words):
    if words[:1] == ["write"]:
        write(ROOT, Caches(Path.home()))
    elif words[:1] != ["check"]:
        sys.exit(__doc__)
    found = faults(Path(words[1]) if len(words) > 1 else ROOT)
    for one in found:
        print(f"licences: {one}", file=sys.stderr)
    if found:
        sys.exit(1)
    print("licences: all that others made and the app contains has its text in the app")


if __name__ == "__main__":
    main(sys.argv[1:])
