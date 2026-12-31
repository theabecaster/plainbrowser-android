import CryptoKit
import Foundation
import WebKit

/// The scripts Plain puts into pages, one file each in contract/web-scripts/, and a list that says how iOS runs them.
/// `row` is the script's row in the table of docs/plan/02, 3.7.
@MainActor final class ContractScripts {
    private var list: [ContractValue] = [], names = Set<String>()

    /// A script that is there from the start of each page. `values`: what the parameters of its function were, for a script made by one.
    func page(_ row: UInt64, _ name: String, _ script: WKUserScript, world: String, handler: String? = nil, values: ContractValue? = nil) throws {
        try add(row, name, script.source, [
            ("world", .string(world)), ("runs", .string(script.injectionTime == .atDocumentStart ? "document start" : "document end")),
            ("frames", .string(script.isForMainFrameOnly ? "main" : "all")),
        ] + (handler.map { [("handler", .string($0))] } ?? []) + (values.map { [("values", $0)] } ?? []))
    }

    /// The body of an async function, with `return` and named arguments (callAsyncJavaScript).
    func body(_ row: UInt64, _ name: String, _ source: String, world: String, arguments: [String] = [], frame: String = "main", values: ContractValue? = nil) throws {
        try add(row, name, source, [("world", .string(world)), ("runs", "body"), ("frames", .string(frame)), ("arguments", ContractValue(arguments))]
            + (values.map { [("values", $0)] } ?? []))
    }

    /// A script whose last value is the answer (evaluateJavaScript). `answer`: whether iOS uses it.
    func evaluate(_ row: UInt64, _ name: String, _ source: String, world: String, answer: Bool, frame: String = "main", values: ContractValue? = nil) throws {
        try add(row, name, source, [("world", .string(world)), ("runs", "evaluate"), ("frames", .string(frame)), ("answer", .bool(answer))]
            + (values.map { [("values", $0)] } ?? []))
    }

    /// A script whose text is in `file` already: one of these files, or the app's own, by its path from contract/web-scripts/. `text` is what
    /// iOS runs; its hash goes into the list.
    func again(_ row: UInt64, _ file: String, _ text: String, world: String, frame: String, answer: Bool) {
        list.append(["row": .int(row), "file": .string(file), "sha256": ContractValue(Data(SHA256.hash(data: Data(text.utf8)))), "world": .string(world), "runs": "evaluate",
                     "frames": .string(frame), "answer": .bool(answer)])
    }

    private func add(_ row: UInt64, _ name: String, _ source: String, _ about: [(String, ContractValue)]) throws {
        try Contract.require(!source.isEmpty && names.insert(name).inserted, "\(name): empty, or there twice")
        let file = try Self.folder().appendingPathComponent(name + ".js")
        try Data(source.utf8).write(to: file, options: .withoutOverwriting)
        list.append(.object([("row", .int(row)), ("file", .string(name + ".js"))] + about))
    }

    func finish(_ index: String, note: String, more: [(String, ContractValue)] = []) throws {
        try Contract.write("../web-scripts/" + index, .object([("_note", .string(note)), ("scripts", .array(list))] + more))
    }

    private static func folder() throws -> URL {
        let folder = try Contract.folder("PLAIN_CONTRACT_OUT").deletingLastPathComponent().appendingPathComponent("web-scripts", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }

    /// A short script that stands inside a function of the pinned code. The text is written here, and the source at `path` (under
    /// Sources/) has to hold it.
    static func inline(_ text: String, in path: String, file: String = #filePath) throws -> String {
        let package = URL(fileURLWithPath: file).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        let source = try String(contentsOf: package.appendingPathComponent("Sources/" + path), encoding: .utf8)
        let lines = text.components(separatedBy: "\n")
        try Contract.require(source.components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.joined(separator: "\n")
            .contains(lines.map { $0.trimmingCharacters(in: .whitespaces) }.joined(separator: "\n")), "\(path) does not hold \(text)")
        return text
    }

    /// What `work` gives to a web view to run. The call is taken before WebKit has it, and answers nothing.
    static func given(_ work: () async throws -> Void) async throws -> [String] {
        nonisolated(unsafe) var found: [String] = []
        typealias Answer = @convention(block) (Any?, NSError?) -> Void
        let call: @convention(block) (AnyObject, NSString, NSDictionary?, AnyObject?, AnyObject, Answer?) -> Void = { _, source, _, _, _, done in
            found.append(source as String)
            done?(nil, nil)
        }
        let evaluate: @convention(block) (AnyObject, NSString, AnyObject?, AnyObject, Answer?) -> Void = { _, source, _, _, done in
            found.append(source as String)
            done?(nil, nil)
        }
        let swaps: [(String, Any)] = [("callAsyncJavaScript:arguments:inFrame:inContentWorld:completionHandler:", call),
                                      ("evaluateJavaScript:inFrame:inContentWorld:completionHandler:", evaluate)]
        var back: [(Method, IMP)] = []
        for (name, block) in swaps {
            guard let method = class_getInstanceMethod(WKWebView.self, NSSelectorFromString(name)) else { throw Contract.Failure("WKWebView has no \(name)") }
            back.append((method, method_setImplementation(method, imp_implementationWithBlock(block))))
        }
        defer { for (method, old) in back { method_setImplementation(method, old) } }
        try await work()
        return found
    }
}
