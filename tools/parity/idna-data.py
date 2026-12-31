#!/usr/bin/env python3
"""Unicode's table for international hosts (UTS #46) as Kotlin: what each code point of a host becomes.

    idna-data.py <folder>    writes IdnaData.kt from IdnaMappingTable.txt and four Derived*.txt: JoiningType, CombiningClass, BidiClass, GeneralCategory.
                             Then GraphemeData.kt from GraphemeBreakProperty.txt, DerivedCoreProperties.txt and emoji-data.txt.

The files are at https://www.unicode.org/Public/<version>/ (idna/, ucd/, ucd/extracted/, ucd/auxiliary/ and ucd/emoji/). Take the version the pinned iPhone app's system has.
"""
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent.parent
OURS = ROOT / "core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/IdnaData.kt"
DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
VALID, DISALLOWED, IGNORED, SHIFTED, EVERY_SECOND, TEXT = range(6)
VIRAMA = 9
# The classes of the bidi rule (RFC 5893), in the order of Idna.kt. Everything that is not listed is a letter that runs left to right.
BIDI = {"R": 0, "AL": 0, "AN": 1, "EN": 2, "NSM": 3, "ES": 4, "CS": 4, "ET": 4, "ON": 4, "BN": 4}
MOST = 60_000
BREAK_KINDS = 13


def rows(path):
    for line in path.read_text().splitlines():
        cells = [c.strip() for c in line.split("#")[0].split(";")]
        if cells[0]:
            first, _, last = cells[0].partition("..")
            yield int(first, 16), int(last or first, 16), cells[1:]


def number(n):
    """A whole number of zero or more, five bits a character, the lowest first; the sixth bit says that more follow."""
    out = ""
    while n > 31:
        out += DIGITS[n & 31 | 32]
        n >>= 5
    return out + DIGITS[n]


def signed(n):
    return number(n * 2 if n >= 0 else -n * 2 - 1)


def mapping(folder):
    """Every code point's kind and what it becomes, as runs from the first code point to the last."""
    becomes = {}
    for first, last, cells in rows(folder / "IdnaMappingTable.txt"):
        for point in range(first, last + 1):
            if cells[0] == "mapped":
                becomes[point] = [int(c, 16) for c in cells[1].split()]
            else:
                # The four letters that IDNA 2003 changed ("deviation") stay as they are, as in every browser today.
                becomes[point] = {"valid": VALID, "deviation": VALID, "disallowed": DISALLOWED, "ignored": IGNORED}[cells[0]]

    def shift(point):
        to = becomes.get(point)
        return to[0] - point if isinstance(to, list) and len(to) == 1 else None

    runs, point = [], 0
    while point <= 0x10FFFF:
        kind, end = becomes[point], point
        if not isinstance(kind, list):
            while becomes.get(end + 1) == kind:
                end += 1
            runs.append((end - point, kind, ""))
        elif (by := shift(point)) is not None and shift(point + 1) == by:
            while shift(end + 1) == by:
                end += 1
            runs.append((end - point, SHIFTED, signed(by)))
        elif by is not None and becomes.get(point + 1) == VALID and shift(point + 2) == by:
            while becomes.get(end + 1) == VALID and shift(end + 2) == by:
                end += 2
            runs.append((end - point, EVERY_SECOND, signed(by)))
        else:
            while becomes.get(end + 1) == kind:
                end += 1
            runs.append((end - point, TEXT, number(len(kind)) + "".join(number(p) for p in kind)))
        point = end + 1
    return "".join(number(length * 6 + kind) + more for length, kind, more in runs), len(runs)


def ranges(wanted, kinds=5):
    joined = []
    for first, last, kind in sorted(wanted):
        if joined and joined[-1][1] == first - 1 and joined[-1][2] == kind:
            joined[-1][1] = last
        else:
            joined.append([first, last, kind])
    out, before = "", 0
    for first, last, kind in joined:
        out += number(first - before) + number((last - first) * kinds + kind)
        before = last
    return out


def breaks(folder):
    """The kind of each code point for Swift's characters (UAX #29), in the order of Graphemes.kt. Whole Korean syllables are counted there."""
    groups = {p: c[0] for a, b, c in rows(folder / "GraphemeBreakProperty.txt") for p in range(a, b + 1)}
    indic = {p: c[1] for a, b, c in rows(folder / "DerivedCoreProperties.txt") if c[0] == "InCB" for p in range(a, b + 1)}
    pictures = {p for a, b, c in rows(folder / "emoji-data.txt") if c[0] == "Extended_Pictographic" for p in range(a, b + 1)}
    kinds = {"Control": 0, "CR": 0, "LF": 0, "ZWJ": 4, "SpacingMark": 5, "Prepend": 6, "L": 7, "V": 8, "T": 9, "Regional_Indicator": 10}
    found = []
    for point in sorted(groups.keys() | indic.keys() | pictures):
        group, bound = groups.get(point), indic.get(point)
        if group in ("LV", "LVT"):
            continue
        if group == "Extend":
            kind = {"Extend": 1, None: 2, "Linker": 3}[bound]
        elif group:
            assert point not in pictures and (bound is None or group == "ZWJ")
            kind = kinds[group]
        else:
            kind = 11 if point in pictures else {"Consonant": 12}[bound]
        found.append((point, point, kind))
    return ranges(found, BREAK_KINDS)


def main():
    folder = pathlib.Path(sys.argv[1])
    version = re.search(r"# Version: (\S+)", (folder / "IdnaMappingTable.txt").read_text())[1]
    table, count = mapping(folder)
    joining = ranges((a, b, "LRDT".index(c[0])) for a, b, c in rows(folder / "DerivedJoiningType.txt") if c[0] in "LRDT")
    viramas = ranges((a, b, 0) for a, b, c in rows(folder / "DerivedCombiningClass.txt") if c[0] == str(VIRAMA))
    bidi = ranges((a, b, BIDI[c[0]]) for a, b, c in rows(folder / "DerivedBidiClass.txt") if c[0] in BIDI)
    marks = ranges((a, b, 0) for a, b, c in rows(folder / "DerivedGeneralCategory.txt") if c[0] in ("Mn", "Mc", "Me"))
    parts = [table[i:i + MOST] for i in range(0, len(table), MOST)]
    assert len(parts) == 1, "the table no longer fits in one text"

    def text(name, value):
        lines = [value[i:i + 130] for i in range(0, len(value), 130)]
        return f"    const val {name} =\n" + " +\n".join(f'        "{line}"' for line in lines)

    OURS.write_text(f"""// Copyright 1991-2025 Unicode, Inc. All rights reserved. Distributed under the Terms of Use in https://www.unicode.org/copyright.html
// (Unicode License v3, SPDX Unicode-3.0). The whole notice: core/browser-core/licenses/unicode.txt.
//
// Generated by tools/parity/idna-data.py from Unicode {version}: IdnaMappingTable.txt, and Derived JoiningType,
// CombiningClass, BidiClass and GeneralCategory. Do not edit: run the script again to update.

package com.plainbrowser.core.browsercore

/** What [Idna] knows of each code point, packed: numbers of five bits a character, the lowest first, the sixth bit for "more follow". */
internal object IdnaData {{
    const val DIGITS = "{DIGITS}"
    /** How many kinds the ranges below count with. */
    const val RANGE_KINDS = 5

    /** {count:,} runs over every code point: (length - 1) * 6 + kind, then what the kind needs (see [Idna]). */
{text("MAPPING", table)}

    /** The letters that join (Arabic and its like): the gap since the last one, then (length - 1) * 5 + L, R, D or T. */
{text("JOINING", joining)}

    /** The signs that bind two consonants of an Indic script; after one a joiner may stand. In the form of [JOINING]. */
{text("VIRAMAS", viramas)}

    /** The class of each code point in the bidi rule; what is not here runs left to right. In the form of [JOINING]. */
{text("BIDI", bidi)}

    /** The marks that combine with the letter before them: no part of a host begins with one. In the form of [JOINING]. */
{text("MARKS", marks)}
}}
""")

    OURS.with_name("GraphemeData.kt").write_text(f"""// Copyright 1991-2025 Unicode, Inc. All rights reserved. Distributed under the Terms of Use in https://www.unicode.org/copyright.html
// (Unicode License v3, SPDX Unicode-3.0). The whole notice: core/browser-core/licenses/unicode.txt.
//
// Generated by tools/parity/idna-data.py from Unicode {version}: GraphemeBreakProperty.txt, the Indic conjunct breaks of
// DerivedCoreProperties.txt, and the pictures of emoji-data.txt. Do not edit: run the script again to update.

package com.plainbrowser.core.browsercore

/** What [Graphemes] knows of each code point, packed as [CodePointRanges] reads it. */
internal object GraphemeData {{
    const val KINDS = {BREAK_KINDS}

    /** Every code point that is more than a character of its own: the gap since the last one, then (length - 1) * [KINDS] + its kind. */
{text("BREAKS", breaks(folder))}
}}
""")


if __name__ == "__main__":
    main()
