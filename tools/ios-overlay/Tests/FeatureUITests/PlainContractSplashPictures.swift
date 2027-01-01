// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CoreGraphics
import DesignSystem
@testable import FeatureUI
import Foundation
import Testing

/// `browser/splash-pictures.json`: what the pinned Swift paints for the launch splash, as samples: every icon on an iPhone's density and on one of
/// Android's between them.
@Suite struct PlainContractExportSplashPictures {
    private static let screens: [(CGSize, CGFloat)] = [(CGSize(width: 393, height: 852), 3), (CGSize(width: 411, height: 914), 2.625)]
    /// Samples along the longer side.
    private static let along = 20

    /// `bytes`: premultiplied BGRA, the top row first.
    private static func samples(_ name: String, _ width: Int, _ height: Int, _ rowBytes: Int, _ bytes: UnsafePointer<UInt8>) -> ContractValue {
        let step = (max(width, height) + along - 1) / along
        var sums = [0, 0, 0, 0]
        var rows: [ContractValue] = []
        for y in 0 ..< height {
            var row = ""
            for x in 0 ..< width {
                let at = y * rowBytes + x * 4
                let pixel = [bytes[at + 2], bytes[at + 1], bytes[at], bytes[at + 3]]
                for (i, part) in pixel.enumerated() { sums[i] += Int(part) }
                if x % step == step / 2 { row += pixel.map { String(format: "%02x", $0) }.joined() }
            }
            if y % step == step / 2 { rows.append(.string(row)) }
        }
        return [
            "name": .string(name), "width": ContractValue(width), "height": ContractValue(height), "step": ContractValue(step),
            "means": .array(sums.map { .string(String(format: "%.4f", Double($0) / Double(width * height))) }), "rows": .array(rows),
        ]
    }

    private static func samples(_ name: String, _ bitmap: SplashBitmap) throws -> ContractValue {
        let bytes = try #require(bitmap.bytes)
        return samples(name, bitmap.width, bitmap.height, bitmap.bytesPerRow, bytes.assumingMemoryBound(to: UInt8.self))
    }

    private static func samples(_ name: String, _ image: CGImage) throws -> ContractValue {
        let data = try #require(image.dataProvider?.data)
        return samples(name, image.width, image.height, image.bytesPerRow, try #require(CFDataGetBytePtr(data)))
    }

    @Test func write() throws {
        var sets: [ContractValue] = []
        for icon in AppIconChoice.allCases {
            let theme = SplashTheme.theme(for: icon)
            for (size, scale) in Self.screens {
                let layout = SplashLayout(size: size, scale: scale)
                let art = try #require(SplashArt.draw(theme: theme, scale: scale))
                let fold = try #require(SplashFoldArt.draw(theme: theme, scale: scale))
                let grain = try #require(SplashGrain.tile(theme: theme, layout: layout))
                let imprint = try #require(SplashImprintArt.draw(theme: theme, layout: layout))
                sets.append([
                    "icon": .string(icon.rawValue), "size": [.string("\(Double(size.width))"), .string("\(Double(size.height))")], "scale": .string("\(Double(scale))"),
                    "pictures": [
                        try Self.samples("field", art.field), try Self.samples("mark", art.mark), try Self.samples("view", art.view),
                        try Self.samples("grain", grain), try Self.samples("base", fold.base), try Self.samples("shadow", fold.shadow),
                        try Self.samples("front", fold.front), try Self.samples("strips", fold.strips),
                        try Self.samples("shade", imprint.pictures.shade), try Self.samples("sheen", imprint.pictures.sheen),
                    ],
                ])
            }
        }
        try Contract.write("browser/splash-pictures.json", [
            "_note": "Samples of the launch splash's pictures, by the pinned Swift. Pixels are red, green, blue and alpha in hex, premultiplied. A row has the pixels at step / 2, step / 2 + step and so on, and so have the rows. means: of all pixels of the picture, each part. grain: the pixels that lighten have a color and no alpha, so that they add. Core Graphics draws and Android's canvas does not give the same bytes: compare with a tolerance.",
            "sets": .array(sets),
        ])
    }
}
