// Android's, not Plain for iOS's: copied by scripts/ios-overlay.sh into a private copy of the pinned iOS tree, once for each
// test target (docs/plan/01, 2.9). Nothing here is ever put in the iOS repo.
import CryptoKit
import Foundation

/// One value of an exported file. Members keep the order they are written in, so a second run gives the same bytes.
indirect enum ContractValue: ExpressibleByStringLiteral, ExpressibleByIntegerLiteral, ExpressibleByBooleanLiteral,
    ExpressibleByArrayLiteral, ExpressibleByDictionaryLiteral
{
    case string(String), int(UInt64), bool(Bool), null
    case array([ContractValue])
    case object([(String, ContractValue)])

    init(stringLiteral value: String) { self = .string(value) }
    init(integerLiteral value: UInt64) { self = .int(value) }
    init(booleanLiteral value: Bool) { self = .bool(value) }
    init(arrayLiteral elements: ContractValue...) { self = .array(elements) }
    init(dictionaryLiteral elements: (String, ContractValue)...) { self = .object(elements) }

    init(_ value: String?) { self = value.map { .string($0) } ?? .null }
    init(_ value: Int) { self = .int(UInt64(value)) }
    init(_ value: UInt64) { self = .int(value) }
    init(_ value: Bool) { self = .bool(value) }
    init(_ value: [String]) { self = .array(value.map { .string($0) }) }
    /// Bytes are lowercase hex.
    init(_ value: some DataProtocol) { self = .string(value.map { String(format: "%02x", $0) }.joined()) }
    /// A Double by its bits, which is exact, and as text for people.
    init(_ value: Double) { self = ["bits": .string(String(format: "%016llx", value.bitPattern)), "about": .string("\(value)")] }

    func adding(_ more: [(String, ContractValue)]) -> ContractValue {
        guard case .object(let members) = self else { fatalError("only an object takes members") }
        return .object(members + more)
    }

    /// JSON with two spaces, everything outside ASCII escaped: what is in a file can be seen in a diff.
    func write(to out: inout String, indent: String = "") {
        let inner = indent + "  "
        switch self {
        case .string(let s): Self.quote(s, to: &out)
        case .int(let v): out += String(v)
        case .bool(let v): out += v ? "true" : "false"
        case .null: out += "null"
        case .array(let items):
            if items.isEmpty { out += "[]"; return }
            for (i, item) in items.enumerated() {
                out += (i == 0 ? "[\n" : ",\n") + inner
                item.write(to: &out, indent: inner)
            }
            out += "\n" + indent + "]"
        case .object(let members):
            precondition(Set(members.map(\.0)).count == members.count, "a name is there twice")
            if members.isEmpty { out += "{}"; return }
            for (i, member) in members.enumerated() {
                out += (i == 0 ? "{\n" : ",\n") + inner
                Self.quote(member.0, to: &out)
                out += ": "
                member.1.write(to: &out, indent: inner)
            }
            out += "\n" + indent + "}"
        }
    }

    private static func quote(_ s: String, to out: inout String) {
        out += "\""
        for unit in s.utf16 {
            switch unit {
            case 0x22: out += "\\\""
            case 0x5C: out += "\\\\"
            case 0x20...0x7E: out.unicodeScalars.append(Unicode.Scalar(unit)!)
            default: out += String(format: "\\u%04x", unit)
            }
        }
        out += "\""
    }
}

/// Where a run writes, and what the run before wrote. A run with no folder is a failure, never a skip.
enum Contract {
    struct Failure: Error, CustomStringConvertible {
        let description: String
        init(_ description: String) { self.description = description }
    }

    static func folder(_ name: String) throws -> URL {
        guard let path = ProcessInfo.processInfo.environment[name], path.hasPrefix("/") else {
            throw Failure("\(name) names no folder: run it with scripts/ios-overlay.sh")
        }
        return URL(fileURLWithPath: path, isDirectory: true)
    }

    /// `name` is the path under contract/vectors/.
    static func write(_ name: String, _ value: ContractValue) throws {
        let file = try folder("PLAIN_CONTRACT_OUT").appendingPathComponent(name)
        try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
        var text = ""
        value.write(to: &text)
        try Data((text + "\n").utf8).write(to: file, options: .withoutOverwriting)
    }

    /// A file as it is in contract/vectors/ now; nil when there is none. CryptoKit signs and seals with randomness: a value
    /// it made once is kept as long as the pinned code still accepts it, so a second run writes the same bytes.
    static func kept(_ name: String) throws -> [String: Any]? {
        let file = try folder("PLAIN_CONTRACT_KEPT").appendingPathComponent(name)
        guard FileManager.default.fileExists(atPath: file.path) else { return nil }
        guard let object = try JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any] else {
            throw Failure("\(name) holds no object")
        }
        return object
    }

    /// 32 bytes that anyone can see are a test's: SHA-256 of a sentence that says so.
    static func testKey(_ name: String) -> Data { Data(SHA256.hash(data: Data("Plain test key, never a real one: \(name)".utf8))) }
    static func testID(_ name: String) -> Data { testKey(name).prefix(16) }

    static func require(_ holds: Bool, _ what: @autoclosure () -> String) throws {
        if !holds { throw Failure(what()) }
    }
}
