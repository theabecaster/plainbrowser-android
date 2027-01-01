#!/usr/bin/env python3
"""Opens a bundle (.aab) and says whether it is the app that goes to Google Play (docs/development.md, "Google Play").

    play_bundle.py check <bundle> --code <n> --version <v> --edition Browser|Full
    play_bundle.py same <unsigned> <signed>       signing added its own files and changed no other
"""
import json
import sys
import zipfile

PACKAGE = "com.plainbrowser.android"
ANDROID = "http://schemas.android.com/apk/res/android"
SIGNATURE = ("META-INF/MANIFEST.MF", "META-INF/UPLOAD.SF", "META-INF/UPLOAD.RSA")
MANIFEST = "base/manifest/AndroidManifest.xml"


class Stop(Exception):
    """The run must fail, with these words."""


# --- the manifest: aapt2's Resources.proto, XmlNode ----------------------------------------------
def fields(data):
    """(number, value) of a message of protocol buffers: int for a number, bytes for the rest."""
    at = 0

    def number():
        nonlocal at
        value = shift = 0
        while True:
            byte = data[at]
            at += 1
            value |= (byte & 127) << shift
            shift += 7
            if byte < 128:
                return value
    while at < len(data):
        key = number()
        kind = key & 7
        if kind == 0:
            value = number()
        else:
            size = {1: 8, 2: None, 5: 4}[kind]
            size = number() if size is None else size
            value = data[at:at + size]
            at += size
        yield key >> 3, value


def one(data, number, default=b""):
    return next((value for n, value in fields(data) if n == number), default)


def typed(item):
    """The value that aapt2 compiled: a whole number or a yes or no. None for everything else."""
    for number, value in fields(one(item, 7)):  # Item.prim
        if number in (6, 7, 8):  # decimal, hexadecimal, boolean
            return value
    return None


def elements(node):
    """(name, {attribute: value}) of each element, outermost first. An attribute of Android's is written android:<name>."""
    element = one(node, 1)
    if not element:
        return
    attributes = {}
    for number, value in fields(element):
        if number == 4:
            name = one(value, 2).decode()
            if one(value, 1).decode() == ANDROID:
                name = "android:" + name
            compiled = typed(one(value, 6))
            attributes[name] = one(value, 3).decode() if compiled is None else compiled
    yield one(element, 3).decode(), attributes
    for number, value in fields(element):
        if number == 5:
            yield from elements(value)


# --- the checks ----------------------------------------------------------------------------------
def faults(bundle, code, version, edition):
    with zipfile.ZipFile(bundle) as z:
        names = set(z.namelist())
        if len(z.namelist()) != len(names):
            return ["a name stands in it twice"]
        broken = z.testzip()
        if broken:
            return [f"{broken} is damaged"]
        if MANIFEST not in names:
            return ["it has no manifest: is this a bundle?"]
        found = list(elements(z.read(MANIFEST)))
        composition = json.loads(z.read("base/assets/composition.json")) if "base/assets/composition.json" in names else {}
    wrong = []
    if not found or found[0][0] != "manifest":
        return ["nobody can read its manifest"]
    top = found[0][1]
    app = next((a for name, a in found if name == "application"), {})
    for what, have, want in (("the id", top.get("package"), PACKAGE), ("the number", str(top.get("android:versionCode")), str(code)),
                             ("the version", top.get("android:versionName"), version), ("the edition", composition.get("edition"), edition.lower())):
        if have != want:
            wrong.append(f"{what} is {have}, not {want}")
    for word in ("android:debuggable", "android:testOnly"):
        if app.get(word) not in (None, 0, "false"):
            wrong.append(f"{word[8:]} is on")
    if edition == "Full" and composition.get("plain.mlkit") is not True:
        wrong.append("the Full edition is without ML Kit")
    if composition.get("plain.referrerSpike"):
        wrong.append("it is the build of a spike")
    processors = {name.split("/")[2] for name in names if name.startswith("base/lib/") and not name.endswith("/")}
    if processors != {"arm64-v8a"}:
        wrong.append(f"its libraries are for {sorted(processors) or 'nothing'}, not for arm64-v8a alone")
    for name in ("base/lib/arm64-v8a/libplainblocker.so", "base/assets/network.engine", "BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map"):
        if name not in names:
            wrong.append(f"it has no {name}")
    if any(name.startswith("META-INF/") and name.endswith((".RSA", ".SF", ".EC", ".DSA")) for name in names):
        wrong.append("it is signed already")
    return wrong


def differences(unsigned, signed):
    with zipfile.ZipFile(unsigned) as a, zipfile.ZipFile(signed) as b:
        before, after = ({i.filename: (i.CRC, i.file_size) for i in z.infolist() if not i.is_dir()} for z in (a, b))
        twice = len(b.namelist()) != len(set(b.namelist()))
    for name in SIGNATURE:
        before.pop(name, None)
    wrong = [f"{name} is missing" for name in SIGNATURE if name not in after]
    wrong += ["a name stands in it twice"] if twice else []
    wrong += [f"{name} is another than before" for name in sorted(set(before) | set(after)) if name not in SIGNATURE and before.get(name) != after.get(name)]
    return wrong


def main(argv):
    try:
        if argv[:1] == ["check"] and len(argv) == 8 and argv[2::2] == ["--code", "--version", "--edition"]:
            wrong, good = faults(argv[1], argv[3], argv[5], argv[7]), f"build {argv[3]}, version {argv[5]}, is {PACKAGE}, {argv[7]}"
        elif argv[:1] == ["same"] and len(argv) == 3:
            wrong, good = differences(*argv[1:]), "the signed bundle holds what the unsigned one holds"
        else:
            print(__doc__, file=sys.stderr)
            return 2
    except (OSError, zipfile.BadZipFile) as e:
        wrong, good = [f"nobody can open it ({type(e).__name__})"], ""
    if wrong:
        print("::error::This bundle does not go out: " + "; ".join(wrong[:8]))
        return 1
    print("bundle: " + good)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
