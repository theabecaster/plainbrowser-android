// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
#if canImport(UIKit)
import Foundation
import Testing
@testable import WebEngine

/// contract/vectors/messages/wallet-rules.json: which download is a pass, and what a server calls it.
@Suite struct PlainContractExportWallet {
    @Test func write() throws {
        let types: [String?] = [nil, "", "application/vnd.apple.pkpass", " Application/VND.apple.PKPASS ; charset=x", "application/vnd.apple.pkpasses", "application/octet-stream", "application/zip", "application/x-download", "application/unknown", "text/html", "image/png", ";x"]
        let names: [String?] = [nil, "", "a.pkpass", "a.PKPASSES", "a.zip", "pkpass", ".pkpass", "a.pkpass.zip"]
        let addresses: [String?] = [nil, "https://example.com/a.pkpass", "https://example.com/a.PkPasses?x=1#y", "https://example.com/a", "https://example.com/?f=a.pkpass", "file:///a.pkpass", "blob:https://example.com/a.pkpass", "http://example.com/a.pkpass/"]
        var passes: [ContractValue] = [], yes = 0
        for t in types { for n in names { for a in addresses {
            let is_ = WalletPassRules.isPass(mimeType: t, filename: n, url: a.flatMap { URL(string: $0) })
            yes += is_ ? 1 : 0
            passes.append(["type": ContractValue(t), "filename": ContractValue(n), "address": ContractValue(a), "pass": .bool(is_)])
        } } }
        try Contract.require(yes > 50 && yes < passes.count, "\(yes) of \(passes.count) are passes")
        let headers: [String?] = [
            nil, "", "attachment", "attachment; filename=a.pkpass", "attachment; filename=\"a b.pkpass\"", "attachment; filename=\"a;b.pkpass\"; x=1", #"attachment; filename="a\"b.pkpass""#, #"attachment; filename="a\\b.pkpass""#, "attachment; filename*=UTF-8''caf%C3%A9.pkpass", "attachment; filename=a.pkpass; filename*=UTF-8'en'b.pkpass",
            "attachment; filename*=UTF-8''b.pkpass; filename=a.pkpass", "attachment; filename*=b.pkpass; filename=a.pkpass", "attachment; filename*=UTF-8''%zz; filename=a.pkpass", "attachment; filename*=UTF-8''it's.pkpass", "attachment; FILENAME = a.pkpass ", "attachment; filename=", "attachment; filename=\"\"", "attachment; filename=\"a", "filename=a.pkpass", "attachment;filename=a;filename=b", "inline; filename=../a.pkpass",
        ]
        let words = "WalletPassRules of iOS. 'names' is the name a pass is saved under. 'headers' is the name in a Content-Disposition header, null when it has none."
        try Contract.write("messages/wallet-rules.json", [
            "_note": .string(words), "passes": .array(passes),
            "names": .array(["a", "a.pkpass", "a.PKPASS", "a.zip", ""].flatMap { n in types.prefix(6).map { t in ["name": .string(n), "type": ContractValue(t), "saved_as": .string(WalletPassRules.passFilename(n, mimeType: t))] } }),
            "headers": .array(headers.map { ["header": ContractValue($0), "filename": ContractValue(WalletPassRules.filename(fromContentDisposition: $0))] }),
        ])
    }
}
#endif
