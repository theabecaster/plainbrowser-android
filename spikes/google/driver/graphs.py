#!/usr/bin/env python3
"""What each of Google's libraries brings, from build/graphs (docs/plan/01, F3.1).

    spikes/google/driver/graphs.py [flavor ...]      closed libraries, manifest, start providers, hosts and size of each, held against `bare`
"""
import io
import re
import sys
import xml.etree.ElementTree as ElementTree
import zipfile
from pathlib import Path

GRAPHS = Path(__file__).resolve().parents[1] / "build/graphs"
ROOT = Path(__file__).resolve().parents[3]
A = "{http://schemas.android.com/apk/res/android}"
HOST = re.compile(rb"https?://[A-Za-z0-9.\-]+|[A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)*\.(?:googleapis|google|gstatic|app-measurement|firebaseio|crashlytics)\.com")
CLOSED = [line.split("\t")[1] for line in (ROOT / "gradle/licenses.tsv").read_text().splitlines() if line.startswith("closed-group\t")]


def is_closed(component):
    group = component.split(":")[0]
    return any(group == one or group.startswith(one + ".") for one in CLOSED)


def rows(flavor, name):
    return [line.split("\t") for line in (GRAPHS / flavor / name).read_text().splitlines()]


def manifest(flavor):
    """Every entry with what decides about it."""
    root = ElementTree.parse(GRAPHS / flavor / "AndroidManifest.xml").getroot()
    found = set()
    for element in root.iter():
        name = element.get(A + "name")
        if element.tag in ("manifest", "application", "uses-sdk", "queries", "action", "category", "data"):
            continue
        if element.tag == "intent-filter":
            continue
        said = [element.tag, name or ""]
        said += [f"{key}={element.get(A + key)}" for key in ("exported", "permission", "directBootAware", "value", "initOrder", "protectionLevel") if element.get(A + key)]
        found.add(" ".join(said).replace("com.plainbrowser.spike.google", "$app"))
    for queries in root.iter("queries"):
        found |= {"query " + ElementTree.tostring(child, encoding="unicode").replace("\n", "").replace("  ", "")[:200] for child in queries}
    return found


def classes(file):
    """The class files of a jar or an AAR."""
    if not zipfile.is_zipfile(file):
        return
    with zipfile.ZipFile(file) as archive:
        for name in archive.namelist():
            if name.endswith(".class"):
                yield archive.read(name)
            elif name.endswith(".jar"):
                with zipfile.ZipFile(io.BytesIO(archive.read(name))) as inner:
                    yield from (inner.read(one) for one in inner.namelist() if one.endswith(".class"))


def hosts(flavor, components):
    found = {}
    for component, file in rows(flavor, "files.tsv"):
        if component in components:
            for text in classes(file):
                for host in HOST.findall(text):
                    found.setdefault(host.decode().split("//")[-1], set()).add(component.split(":")[1])
    return found


def sizes(flavor):
    """Compressed bytes in the APK for one kind of phone: code, native code of arm64, the rest."""
    out = {"dex": 0, "native": 0, "rest": 0}
    natives = []
    with zipfile.ZipFile(GRAPHS / flavor / "app.apk") as apk:
        for entry in apk.infolist():
            if entry.filename.startswith("lib/"):
                if entry.filename.startswith("lib/arm64-v8a/"):
                    out["native"] += entry.compress_size
                    natives.append(f"{entry.filename.split('/')[-1]} {entry.file_size // 1024} kB")
            else:
                out["dex" if entry.filename.endswith(".dex") else "rest"] += entry.compress_size
    return out, natives


def main():
    flavors = sys.argv[1:] or sorted(path.name for path in GRAPHS.iterdir())
    bare, base = manifest("bare"), sizes("bare")[0]
    mine = {row[0] for row in rows("bare", "graph.tsv")}
    for flavor in flavors:
        graph = {row[0]: row[1] for row in rows(flavor, "graph.tsv") if row[0] not in mine}
        closed = [one for one in graph if is_closed(one)]
        size, natives = sizes(flavor)
        print(f"\n== {flavor}: {len(graph)} libraries, {len(closed)} closed; " + ", ".join(f"{key} +{(size[key] - base[key]) // 1024} kB" for key in size))
        for one in closed:
            print(f"   closed  {one}   <- {graph[one][:160]}")
        print("   open    " + ", ".join(one for one in graph if one not in closed))
        for one in natives:
            print(f"   native  {one}")
        for one in sorted(manifest(flavor) - bare):
            print(f"   {one}")
        for host, where in sorted(hosts(flavor, graph).items()):
            print(f"   host    {host}   in {', '.join(sorted(where))}")


if __name__ == "__main__":
    main()
