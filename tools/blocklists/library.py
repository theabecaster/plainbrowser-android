#!/usr/bin/env python3
"""Checks the blocker's library for Android: the processor that its folder names, segments for 16 KB pages, no symbol table, no path of this computer, and no
functions for the JVM but the seven that BlockerNative.kt names. Prints its size.

    python3 tools/blocklists/library.py <abi>/libplainblocker.so
"""
import re
import struct
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
KOTLIN = ROOT / "engine/content-blocking/src/main/kotlin/com/plainbrowser/engine/contentblocking/BlockerNative.kt"

# The numbers of ELF for the processors.
MACHINES = {"arm64-v8a": 183, "x86_64": 62}


def faults(data, functions, abi):
    if data[:6] != b"\x7fELF\x02\x01":
        return ["it is no 64-bit library"]
    found = []
    if struct.unpack_from("<H", data, 18)[0] != MACHINES[abi]:
        found.append(f"it is not for {abi}")
    at, sections_at = struct.unpack_from("<QQ", data, 32)
    size, count, section_size, section_count, names = struct.unpack_from("<HHHHH", data, 54)
    aligned = [struct.unpack_from("<Q", data, at + n * size + 48)[0] for n in range(count) if struct.unpack_from("<I", data, at + n * size)[0] == 1]
    if not aligned or min(aligned) < 0x4000:
        found.append(f"its segments are aligned to {aligned}, not to 16 KB pages")
    sections = [struct.unpack_from("<IIQQQQIIQQ", data, sections_at + n * section_size) for n in range(section_count)]
    words = sections[names]
    named = {data[words[4] + s[0]:data.index(b"\0", words[4] + s[0])].decode(): s for s in sections}
    if ".symtab" in named:
        found.append("it still has its symbol table")
    text = named[".dynstr"]
    there = {word.decode() for word in data[text[4]:text[4] + text[5]].split(b"\0") if word.startswith(b"Java_")}
    wanted = {"Java_com_plainbrowser_engine_contentblocking_BlockerNative_" + name for name in functions}
    if there != wanted:
        found.append(f"its functions and BlockerNative.kt differ: {sorted(there ^ wanted)}")
    if re.search(rb"/(Users|home)/", data):
        found.append("it holds a path of this computer")
    return found


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    abi = Path(sys.argv[1]).resolve().parent.name
    if abi not in MACHINES:
        sys.exit(f"{sys.argv[1]}: its folder names no processor of ours: {', '.join(MACHINES)}")
    library = Path(sys.argv[1]).read_bytes()
    wrong = faults(library, set(re.findall(r"external override fun (\w+)\(", KOTLIN.read_text())), abi)
    for one in wrong:
        print(f"{sys.argv[1]}: {one}", file=sys.stderr)
    if wrong:
        sys.exit(1)
    print(f"{Path(sys.argv[1]).name}: {len(library)} bytes, {abi}, 16 KB pages")
