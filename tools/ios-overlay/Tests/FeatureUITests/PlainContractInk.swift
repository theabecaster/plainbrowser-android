// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import CoreGraphics
@testable import FeatureUI
import Foundation
import simd
import Testing

/// `browser/ink.json`: the ink between regular and private as numbers, by the pinned Swift. Its shader is not in it.
@Suite struct PlainContractExportInk {
    private static func n(_ v: Double) -> ContractValue { .string("\(v)") }
    private static func n(_ v: CGFloat) -> ContractValue { .string("\(Double(v))") }
    private static func n(_ v: Float) -> ContractValue { .string("\(v)") }
    private static func n(_ v: SIMD4<Float>) -> ContractValue { [n(v.x), n(v.y), n(v.z), n(v.w)] }

    private static let sizes = [CGSize(width: 393, height: 852), CGSize(width: 320, height: 568), CGSize(width: 852, height: 393), CGSize(width: 1032, height: 1376)]

    private static func window(_ size: CGSize) -> ContractValue {
        let path = InkFill.Path(height: size.height)
        let shares: [ContractValue] = (0 ... 20).map { i in
            let share = CGFloat(i) / 20, level = path.level(share)
            return ["share": n(share), "level": n(level), "body": n(path.body(share)), "swell": n(InkFill.swell(at: level, of: size.height)), "lit": n(InkFill.lit(at: level, of: size.height))]
        }
        return [
            "size": [n(size.width), n(size.height)], "clearing": n(path.clearing), "pours": n(path.pours), "drains": n(path.drains), "fills": n(path.fills),
            "is_empty": n(path.isEmpty), "length": n(InkFill.length(in: size.width)), "lean": n(InkFill.lean(in: size.width)), "shares": .array(shares),
        ]
    }

    private static func move(_ name: String, _ move: InkFill.Move, size: CGSize, mirrored: Bool = false) -> ContractValue {
        let colors = InkFill.Colors(ink: SIMD3(0, 0, 0), light: SIMD3(1, 1, 1))
        let frames: [ContractValue] = (0 ... 48).map { i in
            let t = move.start + move.duration * Double(i) / 48
            let u = InkFill.uniforms(move, at: t, look: InkFill.Look(), size: size, scale: 3, mirrored: mirrored, colors: colors)
            return [
                "after": n(t - move.start), "share": n(move.share(at: t)), "speed": n(move.speed(at: t)), "rock": n(move.rock(at: t)),
                "wave": n(u.wave), "second": n(u.second), "light": n(u.light), "heights": .array([0, 0.25, 0.5, 1].map { n(InkFill.height(at: size.width * $0, u)) }),
            ]
        }
        return [
            "name": .string(name), "size": [n(size.width), n(size.height)], "from": n(move.from), "to_private": .bool(move.toPrivate), "velocity": n(move.velocity), "start": n(move.start),
            "pace": n(move.pace), "rocked": move.rocked.map { n($0) } ?? .null, "mirrored": .bool(mirrored), "duration": n(move.duration),
            "passes": .array([0.05, 0.3, 0.5, 0.9].map { share in [n(share), move.time(passing: share).map { n($0) } ?? .null] }), "frames": .array(frames),
        ]
    }

    @Test func write() throws {
        let pours = FixedChoices.inkPourSpeeds.starts
        let phone = Self.sizes[0], path = InkFill.Path(height: phone.height)
        let pour = InkFill.Move(from: Double(path.pours), toPrivate: true, velocity: pours, start: 0)
        let drain = InkFill.Move(from: Double(path.drains), toPrivate: false, velocity: -FixedChoices.inkDrainSpeeds.starts, start: 0)
        let wide = InkFill.Path(height: Self.sizes[3].height)
        try Contract.write("browser/ink.json", [
            "_note": "The ink between regular and private, by the pinned Swift (InkFill.swift). windows: a share of the way is 0 in regular and 1 in private; level is the surface's height in the window in points, y down. moves: 48 parts of the move's own length; velocity is shares a second. wave, second and light are what the shader gets, heights the surface at 0, a quarter, a half and the whole of the width. The shader is not here. Use a small tolerance.",
            "band": ["above": Self.n(InkFill.Band.above), "height": Self.n(InkFill.Band.height), "seam": Self.n(InkFill.Band.seam)], "is_full": Self.n(InkFill.Path.isFull),
            "windows": .array(Self.sizes.map { Self.window($0) }),
            "moves": [
                Self.move("a pour", pour, size: phone), Self.move("a drain", drain, size: phone),
                Self.move("a pour, right to left", pour, size: phone, mirrored: true),
                Self.move("a pour in a wide window", InkFill.Move(from: Double(wide.pours), toPrivate: true, velocity: pours, start: 0), size: Self.sizes[3]),
                Self.move("turned back on the way up", InkFill.Move(from: 0.45, toPrivate: false, velocity: 1.6, start: 0.2, rocked: 0), size: phone),
                Self.move("turned again on the way down", InkFill.Move(from: 0.6, toPrivate: true, velocity: -1.2, start: 0.25, rocked: 0), size: phone),
                Self.move("slowed for a film", InkFill.Move(from: Double(path.pours), toPrivate: true, velocity: pours / 4, start: 0, pace: 0.25), size: phone),
            ],
        ])
    }
}
