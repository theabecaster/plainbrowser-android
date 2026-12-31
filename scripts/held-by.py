#!/usr/bin/env python3
"""Says who holds what a closed tab had: the shortest way from a root to each part, read from a memory dump of a test app.

    scripts/held-by.py <held.hprof> [<end of a class name> ...]

Without a name it looks for what the dump's `Closed` objects (testing/web-contract) point to. A weak, soft or phantom reference holds nothing.
`keeps` is what would be free without that object, in the Java heap alone. Then every text of a test page that is still held (PAGE), with its way:
those that go with a part of a closed tab, and those that somebody else keeps. The number is that of the page. typed.html has all four marks, the contract case
"closed" the first two.
"""
import collections
import re
import struct
import sys

SIZES = {4: 1, 5: 2, 6: 4, 7: 8, 8: 1, 9: 2, 10: 4, 11: 8}
ROOTS = {0xFF: ("unknown", 0), 0x01: ("a native global reference", -1), 0x02: ("a native local reference", 8), 0x03: ("a frame of a thread", 8), 0x04: ("a native frame", 4),
         0x05: ("a class", 0), 0x06: ("a thread's block", 4), 0x07: ("a monitor in use", 0), 0x08: ("a thread", 8), 0x89: ("an interned text", 0), 0x8A: ("waits for its finalizer", 0),
         0x8B: ("the debugger", 0), 0x8C: ("reference cleanup", 0), 0x8D: ("the VM", 0), 0x8E: ("a native monitor", 8), 0x90: ("unreachable", 0)}

# What typed.html and the contract case "closed" (testing/web-contract) leave: the address, its title, what a key typed, what a script filled in.
PAGE = re.compile(r"(address|title|typed|filled)ofpage(\d)")


class Dump:
    def __init__(self, data):
        self.data = data
        end = data.index(b"\0")
        self.width = struct.unpack_from(">I", data, end + 1)[0]
        self.form = {4: "I", 8: "Q"}[self.width]
        self.sizes = SIZES | {2: self.width}
        self.texts, self.names, self.classes, self.objects, self.roots = {}, {}, {}, {}, {}
        at = end + 13
        while at < len(data):
            tag, _, length = struct.unpack_from(">BII", data, at)
            at += 9
            if tag == 0x01:
                self.texts[self.id(at)] = (at + self.width, length - self.width)
            elif tag == 0x02:
                self.names[self.id(at + 4)] = self.id(at + 8 + self.width)
            elif tag in (0x0C, 0x1C):
                self.segment(at, at + length)
            at += length

    def id(self, at):
        return struct.unpack_from(">" + self.form, self.data, at)[0]

    def ids(self, at, count):
        return struct.unpack_from(f">{count}{self.form}", self.data, at)

    def text(self, key):
        at, length = self.texts.get(key, (0, 0))
        return self.data[at:at + length].decode(errors="replace")

    def segment(self, at, end):
        data, width = self.data, self.width
        while at < end:
            tag = data[at]
            at += 1
            if tag in ROOTS:
                kind, more = ROOTS[tag]
                if tag != 0x90:
                    self.roots.setdefault(self.id(at), kind)
                at += width + (width if more < 0 else more)
            elif tag == 0xFE:
                at += 4 + width
            elif tag == 0x20:
                at = self.class_(at)
            elif tag == 0x21:
                key, kind, length = self.id(at), self.id(at + width + 4), struct.unpack_from(">I", data, at + 2 * width + 4)[0]
                self.objects[key] = ("i", at + 2 * width + 8, length, kind)
                at += 2 * width + 8 + length
            elif tag == 0x22:
                count = struct.unpack_from(">I", data, at + width + 4)[0]
                self.objects[self.id(at)] = ("a", at + 2 * width + 8, count, self.id(at + width + 8))
                at += 2 * width + 8 + count * width
            elif tag in (0x23, 0xC3):
                count, kind = struct.unpack_from(">IB", data, at + width + 4)
                size = count * self.sizes[kind]
                self.objects[self.id(at)] = ("p", at + width + 9, size, kind)
                at += width + 9 + (size if tag == 0x23 else 0)
            else:
                raise SystemExit(f"held-by: an unknown record {tag:#x} at {at}")

    def class_(self, at):
        data, width = self.data, self.width
        key, parent = self.id(at), self.id(at + width + 4)
        at += 7 * width + 8
        count = struct.unpack_from(">H", data, at)[0]
        at += 2
        for _ in range(count):
            at += 3 + self.sizes[data[at + 2]]
        count = struct.unpack_from(">H", data, at)[0]
        at += 2
        statics = []
        for _ in range(count):
            kind = data[at + width]
            if kind == 2:
                statics.append((self.id(at), self.id(at + width + 1)))
            at += width + 1 + self.sizes[kind]
        count = struct.unpack_from(">H", data, at)[0]
        at += 2
        fields = []
        for _ in range(count):
            fields.append((self.id(at), data[at + width]))
            at += width + 1
        self.classes[key] = (parent, statics, fields)
        self.objects[key] = ("c", 0, 0, key)
        return at

    def name(self, key):
        return self.text(self.names.get(key, 0)).replace("/", ".") or "?"

    def places(self, kind, known={}):
        """Where the references of an object of this class stand, its parents' last."""
        if kind not in known:
            found, at, step = [], 0, kind
            while step in self.classes:
                parent, _, fields = self.classes[step]
                isReference = self.name(step) == "java.lang.ref.Reference"
                for name, type_ in fields:
                    if type_ == 2 and not (isReference and self.text(name) == "referent"):
                        found.append((at, name))
                    at += self.sizes[type_]
                step = parent
            known[kind] = found
        return known[kind]

    def points(self, key):
        """What an object points to, with the name of the way."""
        kind, at, count, class_ = self.objects[key]
        if kind == "i":
            return [(self.id(at + place), name) for place, name in self.places(class_)]
        if kind == "a":
            return [(to, None) for to in self.ids(at, count)]
        return [(to, name) for name, to in self.classes[key][1]] if kind == "c" else []

    def reached(self, without=0):
        """Everything that a root holds, with where it was first met: breadth first, so the way back is a shortest one."""
        came = {key: None for key in self.roots if key in self.objects and key != without}
        waiting = collections.deque(came)
        while waiting:
            key = waiting.popleft()
            for to, _ in self.points(key):
                if to and to != without and to not in came and to in self.objects:
                    came[to] = key
                    waiting.append(to)
        return came

    def size(self, keys):
        return sum(self.objects[key][2] * (self.width if self.objects[key][0] == "a" else 1) + 8 for key in keys)

    def called(self, key):
        kind, _, count, class_ = self.objects[key]
        return {"i": lambda: self.name(class_), "a": lambda: f"{self.name(class_)}[{count}]", "c": lambda: f"class {self.name(class_)}", "p": lambda: "numbers"}[kind]()

    def way(self, key, came):
        lines = []
        while key is not None:
            before = came[key]
            if before is None:
                lines.append(f"{self.called(key)}, held by {self.roots[key]}")
            else:
                name = next((name for to, name in self.points(before) if to == key), None)
                lines.append(f"{self.called(key)}, {'in an array' if name is None else 'as ' + self.text(name)}")
            key = before
        return lines[::-1]

    def of(self, end):
        return [key for key, (kind, _, _, class_) in self.objects.items() if kind == "i" and self.name(class_).endswith(end)]

    def string(self, key):
        for to, name in self.points(key):
            if self.text(name) == "value" and to in self.objects:
                _, at, size, kind = self.objects[to]
                return self.data[at:at + size].decode("utf-16-be" if kind == 5 else "latin-1", "replace")
        return ""

    def left(self, came):
        """The held texts of the test pages: kind and page of each, and which object it is. Also a text in an array of signs, as an editor keeps it."""
        found = []
        for key in came:
            kind, at, size, class_ = self.objects[key]
            if kind == "i" and self.name(class_) == "java.lang.String" and self.roots.get(key) != "an interned text":
                text = self.string(key)
            elif kind == "p" and class_ == 5 and self.called(came[key] or key) != "java.lang.String":
                text = self.data[at:at + size].decode("utf-16-be", "replace")
            else:
                continue
            found += [(*match, key) for match in sorted(set(PAGE.findall(text)))]
        return found

    def fields(self, key, came):
        """The way as one line: the classes, and the names of the fields. Arrays and maps say nothing."""
        steps = []
        for line in self.way(key, came):
            name, _, place = line.partition(", ")
            if not re.match(r"java\.util|androidx\.collection|.*\[\d+\]$|numbers$|java\.lang\.String$", name):
                steps.append(name.rsplit(".", 1)[-1] + (f" ({place[3:]})" if place.startswith("as ") else ""))
        return " > ".join(steps)

    def closed(self):
        """What the weak references of the `Closed` objects still point to."""
        found = []
        for owner in self.of("webcontract.Closed"):
            seen, waiting = {owner}, collections.deque([owner])
            while waiting:
                key = waiting.popleft()
                if self.objects[key][0] == "i" and self.name(self.objects[key][3]) == "java.lang.ref.WeakReference":
                    found.append(self.referent(key))
                    continue
                for to, _ in self.points(key):
                    if to in self.objects and to not in seen and self.objects[to][0] != "c":
                        seen.add(to)
                        waiting.append(to)
        return [key for key in found if key in self.objects]

    def referent(self, key):
        _, at, _, step = self.objects[key]
        while step in self.classes:
            parent, _, fields = self.classes[step]
            for name, type_ in fields:
                if self.text(name) == "referent":
                    return self.id(at)
                at += self.sizes[type_]
            step = parent
        return 0


def main():
    if len(sys.argv) < 2:
        raise SystemExit(__doc__)
    with open(sys.argv[1], "rb") as file:
        dump = Dump(file.read())
    parts = [key for end in sys.argv[2:] for key in dump.of(end)] or dump.closed()
    came = dump.reached()
    print(f"{len(dump.objects)} objects, {len(came)} held, {dump.size(came) / 1e6:.1f} MB; {len(parts)} parts of closed tabs are in the dump")
    left = dump.left(came)
    goes = {}
    for key in parts:
        if key not in came:
            print(f"\n{dump.called(key)}: nobody holds it")
            continue
        without = dump.reached(key)
        for found in left:
            if found[2] not in without:
                goes.setdefault(found, dump.called(key))
        print(f"\n{dump.called(key)}: keeps {(dump.size(came) - dump.size(without)) / 1000:.0f} kB")
        for line in dump.way(key, came):
            print(f"    {line}")
    print("\nLooked for the marks addressofpageN, titleofpageN, typedofpageN and filledofpageN. What a test did not mark is not found.")
    print(f"{len(left)} marked texts are held, {len(goes)} of them by parts of closed tabs alone")
    ways = collections.Counter((page, kind, goes.get(found, "somebody else"), dump.fields(found[2], came)) for found in left for kind, page, _ in [found])
    for (page, kind, holder, way), count in sorted(ways.items()):
        print(f"    page {page}, {kind}, {count} times, goes with {holder}: {way}")


if __name__ == "__main__":
    main()
