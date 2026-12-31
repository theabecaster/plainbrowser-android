// Android's, not Plain for iOS's: copied by scripts/ios-overlay.sh into a private copy of the pinned iOS tree, once for each
// test target (docs/plan/01, 2.9). Nothing here is ever put in the iOS repo.
import CryptoKit
import Foundation

/// A file that Kotlin wrote, or one object in it. Every fault names the case and the member.
struct ContractInput {
    let name: String, members: [String: Any]
    /// The whole file, for the receipt.
    var data = Data()

    func require(_ holds: Bool, _ what: @autoclosure () -> String) throws { try Contract.require(holds, "\(name): \(what())") }

    /// Gives an error of the pinned code the name of its case.
    func named<T>(_ body: () throws -> T) throws -> T {
        do { return try body() } catch { throw Contract.Failure("\(name): the pinned Swift does not take it: \(error)") }
    }

    func text(_ member: String) throws -> String {
        guard let text = members[member] as? String else { throw Contract.Failure("\(name): \(member) is missing or is no text") }
        return text
    }

    /// Lowercase hex, two digits a byte.
    func bytes(_ member: String) throws -> Data {
        let digits = Array(try text(member).utf8)
        func value(_ c: UInt8) -> UInt8? { (48...57).contains(c) ? c - 48 : (97...102).contains(c) ? c - 87 : nil }
        var out = Data()
        for i in stride(from: 0, to: digits.count, by: 2) {
            guard i + 1 < digits.count, let high = value(digits[i]), let low = value(digits[i + 1]) else { throw Contract.Failure("\(name): \(member) is not lowercase hex") }
            out.append(high << 4 | low)
        }
        return out
    }

    func same(_ member: String, _ expected: some DataProtocol) throws { try require(bytes(member) == Data(expected), "\(member) is another one") }
    func sameNumber(_ member: String, _ expected: Int) throws { try require(members[member] as? Int == expected, "\(member) is not \(expected)") }

    func requireSuite(_ mode: String) throws {
        let suite = ContractInput(name: "\(name), suite", members: members["suite"] as? [String: Any] ?? [:])
        try suite.require(suite.text("mode") == mode, "mode is not \(mode)")
        try suite.same("aad", Data())
        for (member, number) in [("kem_id", 0x0020), ("kdf_id", 0x0001), ("aead_id", 0x0003)] { try suite.sameNumber(member, number) }
    }

    /// The objects of a list by their names: every required one, once, and no other.
    func cases(_ member: String, required: [String], allowed: [String] = []) throws -> [String: ContractInput] {
        guard let list = members[member] as? [[String: Any]] else { throw Contract.Failure("\(name): \(member) is missing or is no list of objects") }
        var found: [String: ContractInput] = [:]
        for object in list {
            guard let title = object["name"] as? String else { throw Contract.Failure("\(name): a case of \(member) has no name") }
            try require(found.updateValue(ContractInput(name: "\(name), \(title)", members: object), forKey: title) == nil, "\(title) is there twice")
        }
        let missing = Set(required).subtracting(found.keys), unknown = Set(found.keys).subtracting(required + allowed)
        try require(missing.isEmpty, "\(member) has no \(missing.sorted())")
        try require(unknown.isEmpty, "\(member) has unknown cases \(unknown.sorted())")
        return found
    }

    /// Says to the run which bytes were read and how much was tried. Without a receipt the run fails.
    func receipt(opened: Int, refused: Int) throws {
        try Contract.write(name, ["sha256": ContractValue(Data(SHA256.hash(data: data))), "opened": ContractValue(opened), "refused": ContractValue(refused)])
    }
}

extension Contract {
    /// `name` is the path under contract-android/. A file that is not there is a failure.
    static func received(_ name: String) throws -> ContractInput {
        let data = try Data(contentsOf: folder("PLAIN_CONTRACT_IN").appendingPathComponent(name))
        guard let object = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw Failure("\(name) holds no object") }
        return ContractInput(name: name, members: object, data: data)
    }
}
