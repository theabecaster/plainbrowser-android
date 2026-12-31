// CryptoKit's verdict on each line of a file: key, message and signature in hexadecimal. Built and started by the Gradle task
// `compareWithCryptoKit`. It says what `Crypto.verify` of the pinned iOS code says: a key that CryptoKit does not take is no good one.
import CryptoKit
import Foundation

func bytes(_ hex: Substring) -> Data {
    let digits = hex.utf8.map { UInt8($0 < 58 ? $0 - 48 : $0 - 87) }
    precondition(digits.count % 2 == 0 && digits.allSatisfy { $0 < 16 })
    return Data(stride(from: 0, to: digits.count, by: 2).map { digits[$0] << 4 | digits[$0 + 1] })
}

var out = ""
for line in try String(contentsOfFile: CommandLine.arguments[1], encoding: .utf8).split(separator: "\n") {
    let parts = line.split(separator: " ", omittingEmptySubsequences: false).map(bytes)
    precondition(parts.count == 3)
    let key = try? Curve25519.Signing.PublicKey(rawRepresentation: parts[0])
    out += key?.isValidSignature(parts[2], for: parts[1]) == true ? "1" : "0"
}
print(out, terminator: "")
