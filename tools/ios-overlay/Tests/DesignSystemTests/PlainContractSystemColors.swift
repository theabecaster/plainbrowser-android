// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
#if canImport(UIKit)
@testable import DesignSystem
import Foundation
import Testing
import UIKit

/// contract/vectors/browser/system-colors.json: what the system's own colors are on an iPhone. A Mac, Catalyst too, answers with its own.
@MainActor @Suite struct PlainContractExportSystemColors {
    @Test func write() throws {
        try Contract.require(UIDevice.current.userInterfaceIdiom == .phone, "this is no iPhone")
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 100, height: 100)), view = UIView(frame: window.bounds)
        window.addSubview(view)
        window.isHidden = false
        defer { window.isHidden = true }
        func answer(_ color: UIColor, _ style: UIUserInterfaceStyle, _ contrast: UIAccessibilityContrast) throws -> ContractValue {
            window.traitOverrides.userInterfaceStyle = style
            window.traitOverrides.accessibilityContrast = contrast
            window.traitOverrides.userInterfaceLevel = .base
            view.updateTraitsIfNeeded()
            let traits = view.traitCollection
            try Contract.require(traits.userInterfaceStyle == style && traits.accessibilityContrast == contrast, "the look was not taken")
            var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
            try Contract.require(color.resolvedColor(with: traits).getRed(&r, green: &g, blue: &b, alpha: &a), "a color without red, green and blue")
            return .string([a, r, g, b].map { String(format: "%02X", Int(($0 * 255).rounded())) }.joined())
        }
        let asked: [(String, UIColor)] = [("label", .label), ("secondaryLabel", .secondaryLabel), ("tertiaryLabel", .tertiaryLabel), ("placeholderInk", Palette.placeholderInk), ("systemRed", .systemRed)]
        var colors: [ContractValue] = []
        for (name, color) in asked {
            var all: [(String, ContractValue)] = [("name", .string(name))]
            all.append(("light", try answer(color, .light, .normal)))
            all.append(("dark", try answer(color, .dark, .normal)))
            all.append(("light high", try answer(color, .light, .high)))
            all.append(("dark high", try answer(color, .dark, .high)))
            colors.append(.object(all))
        }
        try Contract.write("browser/system-colors.json", [
            "_note": "The system's colors that Plain uses, on an iPhone: alpha, red, green, blue, two hex digits each, in the four looks. high is Increase Contrast. placeholderInk is Plain's own, which takes secondaryLabel by day. What is not the system's is in contract/generated/palette.json.",
            "colors": .array(colors),
        ])
    }
}
#endif
