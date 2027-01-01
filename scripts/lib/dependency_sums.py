#!/usr/bin/env python3
"""Does gradle/verification-metadata.xml know every file that Gradle has loaded? (docs/development.md, "Adding or updating a dependency")

    dependency_sums.py <Gradle home>

For a Gradle home that was empty before the build: one that is used a while holds files of older versions too. Gradle itself stops at the first
file that it does not know, and a home that knows a module already does not load its descriptions again, so a hole shows on a new machine alone.
Prints <group>:<name>:<version>, the file and its SHA-256 for each file without a sum, or with another one. It changes nothing.
"""
import hashlib
import sys
import xml.etree.ElementTree as xml
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
NAME = "{https://schema.gradle.org/dependency-verification}"


def known(text):
    """{(group, name, version, file): its sums}"""
    return {(c.get("group"), c.get("name"), c.get("version"), a.get("name")): {s.get("value") for s in a.iter(f"{NAME}sha256")} | {s.get("value") for s in a.iter(f"{NAME}also-trust")}
            for c in xml.fromstring(text).iter(f"{NAME}component") for a in c.iter(f"{NAME}artifact")}


def holes(home, sums):
    """(what Gradle loaded, the lines about files that it would refuse)"""
    files = [f for f in Path(home).glob("caches/modules-2/files-2.1/*/*/*/*/*") if f.is_file()]
    out = []
    for file in sorted(files):
        group, name, version, _, which = file.parts[-5:]
        have = hashlib.sha256(file.read_bytes()).hexdigest()
        want = sums.get((group, name, version, which))
        if want is None or have not in want:
            out.append(f"{'missing' if want is None else 'ANOTHER SUM'}\t{group}:{name}:{version}\t{which}\t{have}")
    return len(files), out


def main(argv):
    if len(argv) != 1:
        print(__doc__, file=sys.stderr)
        return 2
    count, out = holes(argv[0], known((ROOT / "gradle/verification-metadata.xml").read_bytes()))
    if not count:
        print("dependency sums: this Gradle home has loaded nothing", file=sys.stderr)
        return 2
    print("\n".join(out) if out else f"dependency sums: all {count} files that Gradle loaded are known")
    return 1 if out else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
