// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
#if os(macOS)
@testable import DesignSystem
import CryptoKit
import Foundation
import Testing

/// `browser/paper-tile.json`: the paper's tile, by its hash and by its first rows.
@Suite struct PlainContractExportPaper {
    @Test func tiles() throws {
        let rows = 4
        try Contract.write("browser/paper-tile.json", [
            "_note": "The paper tile (PaperTexture.swift). Written by the pinned Swift on a Mac. RGBX, row by row; the fourth byte is always 255. The recipe uses sin, cos and pow, whose last bit may differ on another platform: when a hash differs, compare the rows before looking for a fault.",
            "side": ContractValue(PaperTexture.side),
            "sheets": .array(PaperTexture.Sheet.allCases.map { sheet in
                let pixels = PaperTexture.pixels(sheet), row = PaperTexture.side * 4
                return [
                    "sheet": .string("\(sheet)"), "sha256": ContractValue(Data(SHA256.hash(data: Data(pixels)))),
                    "first_rows": .array((0 ..< rows).map { ContractValue(Data(pixels[$0 * row ..< ($0 + 1) * row])) }),
                ]
            }),
        ])
    }
}
#endif
