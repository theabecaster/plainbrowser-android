// Writes which code points Swift knows as whole numbers, for the tests of :core:browser-core and for whole-numbers.py:
//   swiftc -O tools/parity/whole-numbers.swift -o <program> && <program> > core/browser-core/src/test/resources/whole-numbers.txt
// One line a run of code points that follow each other: the first in hex, how many, its value, how much more each next one is, isNumber.

var all: [(point: UInt32, value: Int, isNumber: Bool)] = []
for point in UInt32(0)...0x10FFFF {
    guard let scalar = Unicode.Scalar(point), let value = Character(scalar).wholeNumberValue else { continue }
    all.append((point, value, Character(scalar).isNumber))
}
print("# What Swift's wholeNumberValue and isNumber say, over all of Unicode. Written by tools/parity/whole-numbers.swift.")
var at = 0
while at < all.count {
    let first = all[at]
    var step = at + 1 < all.count && all[at + 1].point == first.point + 1 ? all[at + 1].value - first.value : 0
    var end = at + 1
    while end < all.count, all[end].point == all[end - 1].point + 1, all[end].value - all[end - 1].value == step, all[end].isNumber == first.isNumber { end += 1 }
    // Two that only happen to stand side by side are no run.
    if end - at == 2, step != 0, step != 1 { end = at + 1 }
    if end - at == 1 { step = 0 }
    print("U", String(first.point, radix: 16), end - at, first.value, step, first.isNumber, separator: "\t")
    at = end
}
