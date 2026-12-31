// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import CoreGraphics
import DesignSystem
@testable import FeatureUI
import Foundation
import Soundtrack
import Testing

/// `browser/splash.json`: the launch splash as numbers (the mark, its place on a screen, the press, the burst, the fold, the dive, what is
/// felt and the icons' colors), by the pinned Swift. Its pictures and shaders are not in it.
@Suite struct PlainContractExportSplash {
    private static func n(_ v: Double) -> ContractValue { .string("\(v)") }
    private static func n(_ v: CGFloat) -> ContractValue { .string("\(Double(v))") }
    private static func n(_ v: Float) -> ContractValue { .string("\(v)") }
    private static func n(_ v: Double?) -> ContractValue { v.map { n($0) } ?? .null }
    private static func n(_ p: CGPoint) -> ContractValue { [n(p.x), n(p.y)] }
    private static func n(_ r: CGRect) -> ContractValue { [n(r.minX), n(r.minY), n(r.width), n(r.height)] }
    private static func n(_ v: SIMD4<Float>) -> ContractValue { [n(v.x), n(v.y), n(v.z), n(v.w)] }
    private static func n(_ c: SplashColor) -> ContractValue { [n(c.r), n(c.g), n(c.b), n(c.a)] }
    private static func n(_ c: [SplashColor]) -> ContractValue { .array(c.map { n($0) }) }

    private static func shape(_ path: CGPath) -> ContractValue {
        var points: [CGPoint] = []
        path.applyWithBlock { step in
            let kind = step.pointee.type
            if kind == .moveToPoint || kind == .addLineToPoint { points.append(step.pointee.points[0]) }
        }
        return .array(points.map { n($0) })
    }

    private static func mark() -> ContractValue {
        let stem = StemGeometry()
        let probes = stride(from: 320, through: 760, by: 20).flatMap { y in stride(from: 320, through: 760, by: 20).map { CGPoint(x: Double($0), y: Double(y)) } }
        let angles = (0 ..< 72).map { CGFloat($0) * 2 * .pi / 72 }
        return [
            "center": n(StemGeometry.center), "outer": n(StemGeometry.outer), "inner": n(StemGeometry.inner), "crease_angle": n(StemGeometry.creaseAngle),
            "crease_distance": n(StemGeometry.creaseDistance), "stem_width": n(StemGeometry.stemWidth), "stem_drop": n(StemGeometry.stemDrop),
            "foot_radius": n(StemGeometry.footRadius), "web": n(StemGeometry.web), "box": n(StemGeometry.box), "normal": n(stem.normal),
            "crease_point": n(stem.creasePoint), "horizon_y": n(stem.horizonY), "sun_center": n(stem.sunCenter), "sun_radius": n(StemGeometry.sunRadius),
            "flap_reach": n(SplashGeometry.flapReach), "pivot": n(SplashGeometry.pivot), "pivot_radius": n(SplashGeometry.pivotRadius),
            "extent": .array(SplashGeometry.extent.map { n($0) }), "paper": shape(stem.paper), "cap": shape(stem.cap), "flap": shape(stem.flap),
            "open": .array(probes.filter { SplashGeometry.opens(at: $0) }.map { n($0) }), "probed": ["from": 320, "to": 760, "step": 20],
            "roll_share": .array(angles.map { n(SplashGeometry.rollShare(at: $0, reach: 40)) }), "roll_share_reach": 40,
        ]
    }

    private static let screens: [(CGSize, CGFloat)] = [
        (CGSize(width: 393, height: 852), 3), (CGSize(width: 320, height: 568), 2), (CGSize(width: 852, height: 393), 3), (CGSize(width: 744, height: 1133), 2),
        (CGSize(width: 411, height: 914), 2.625), (CGSize(width: 200, height: 200), 1),
    ]

    private static func place(_ size: CGSize, _ scale: CGFloat) -> ContractValue {
        let l = SplashLayout(size: size, scale: scale)
        return [
            "size": [n(size.width), n(size.height)], "scale": n(scale), "unit": n(l.unit), "mark": n(l.markRect), "tile": n(l.tileRect), "view": n(l.viewRect),
            "center": n(l.center), "pivot": n(l.pivot), "hole_radius": n(l.holeRadius), "zoom_end": n(l.zoomEnd),
        ]
    }

    private static func times(_ from: Double, _ to: Double, _ steps: Int) -> [Double] { (0 ... steps).map { from + (to - from) * Double($0) / Double(steps) } }

    private static func rise() -> ContractValue {
        let at = times(-0.02, SplashRise.duration + 0.04, 160)
        let rows: [ContractValue] = at.map { t in
            let shadow = SplashRise.shadow(at: t)
            let thrown: ContractValue = [n(shadow.offset.width), n(shadow.offset.height), n(shadow.radius), n(shadow.opacity)]
            return [
                "at": n(t), "strain": n(SplashPress.strain(at: t)), "flinch": n(SplashPress.flinch(at: t)), "height": n(SplashRise.height(at: t)),
                "ring": n(SplashRise.ring(at: t)), "dawn": n(SplashRise.dawn(at: t)), "relief": n(SplashRise.relief(at: t)), "pull": n(SplashRise.pull(at: t)),
                "shadow": thrown,
            ]
        }
        let grains: [ContractValue] = SplashPress.grains.map { [n($0.time), n($0.intensity), n($0.sharpness), n(SplashPress.felt($0))] }
        return [
            "grains": .array(grains), "burst": n(SplashRise.burst), "top": n(SplashRise.top), "duration": n(SplashRise.duration),
            "scale": n(SplashRise.scale), "strained": n(SplashRise.strained), "frames": .array(rows),
        ]
    }

    private static func fold() -> ContractValue {
        let layout = SplashLayout(size: screens[0].0, scale: screens[0].1)
        let rows: [ContractValue] = times(-0.02, SplashFold.duration + 0.02, 40).map { t in
            let u = SplashFold.uniforms(at: t, layout: layout)
            return ["at": n(t), "progress": n(SplashFold.progress(at: t)), "peel": n(u.peel), "curl": n(u.curl), "shade": n(u.shade), "rect": n(u.rect)]
        }
        let curve = SplashFold.curve
        return [
            "duration": n(SplashFold.duration), "settle": n(SplashFold.settle), "curve": [n(curve.x1), n(curve.y1), n(curve.x2), n(curve.y2)],
            "land_time": n(SplashFold.landTime), "eye": n(SplashFold.eye), "angles": .array(SplashFold.angles.map { n($0) }), "frames": .array(rows),
        ]
    }

    private static func dive() -> ContractValue {
        let layout = SplashLayout(size: screens[0].0, scale: screens[0].1)
        let timeline = SplashTimeline(layout: layout, theme: .dawn, textured: true)
        let rows: [ContractValue] = times(-0.02, SplashTimeline.duration + 0.02, 70).map { t in
            let u = timeline.uniforms(at: t)
            return ["at": n(t), "cam": n(u.cam), "curl": n(u.curl), "shade": n(u.shade), "depth": n(u.depth), "lip": n(u.lip), "grain": n(u.grain)]
        }
        let zooms: [ContractValue] = [1.0, 4, 12, 30].map { end in ["end": n(end), "keys": .array(SplashTimeline.zoomKeyframes(end: end).map { n($0) })] }
        let radii = SplashMesh.radii(window: Float(layout.holeRadius), far: 600)
        return [
            "duration": n(SplashTimeline.duration), "start": n(SplashTimeline.diveStart), "zooms": .array(zooms), "frames": .array(rows),
            "mesh": ["far": 600, "radii": .array(radii.map { n($0) }), "shares": .array(SplashMesh.shares().map { n($0) })],
        ]
    }

    private static func felt() -> ContractValue {
        let cues = [1.0, 6].flatMap { k in [SplashHaptics.press(slow: k), SplashHaptics.burst(slow: k), SplashHaptics.fold(slow: k), SplashHaptics.dive(slow: k)].map { (k, $0) } }
        return .array(cues.map { k, cue in
            let taps: [ContractValue] = cue.taps.map { [n($0.time), n($0.intensity), n($0.sharpness), n($0.body)] }
            return ["name": .string(cue.name), "slow": n(k), "whole": .bool(cue.whole), "taps": .array(taps)]
        })
    }

    private static func plans() -> ContractValue {
        var out: [ContractValue] = []
        for bits in 0 ..< 8 {
            let first = bits & 1 != 0, reduce = bits & 2 != 0, spares = bits & 4 != 0
            let p = SplashPlan(firstRun: first, reduceMotion: reduce, spares: spares)
            var starts: [ContractValue] = []
            for elapsed in [0, 0.1, 0.25, 0.5, 2] {
                let s = SplashPlan.starts(elapsed: elapsed, folds: p.folds, rises: p.presses)
                starts.append(["elapsed": n(elapsed), "rise": n(s.rise), "fold": n(s.fold), "dive": n(s.dive)])
            }
            out.append([
                "first_run": .bool(first), "reduce_motion": .bool(reduce), "spares": .bool(spares), "folds": .bool(p.folds), "presses": .bool(p.presses),
                "first_frame_wait": n(p.firstFrameWait), "haptics": .bool(p.haptics), "starts": .array(starts),
            ])
        }
        return .array(out)
    }

    private static func gate() -> ContractValue {
        .array((0 ..< 8).map { bits in
            let played = bits & 1 != 0, command = bits & 2 != 0, window = bits & 4 != 0
            let plays = SplashGate.shouldPlay(arguments: [], alreadyPlayed: played, launchedForCommand: command, isNewWindow: window)
            return ["already_played": .bool(played), "for_command": .bool(command), "new_window": .bool(window), "plays": .bool(plays)]
        })
    }

    private static func themes() -> ContractValue {
        .array(AppIconChoice.allCases.map { icon in
            let t = SplashTheme.theme(for: icon)
            return [
                "icon": .string(icon.rawValue), "field": n(t.field), "bloom_near": n(t.bloomNear), "bloom_far": n(t.bloomFar), "paper": n(t.paper),
                "paper_warm": n(t.paperWarm), "flap_shade": n(t.flapShade), "highlight": n(t.highlight), "curl": n(t.curl), "sky": n(t.sky),
                "planet": n(t.planet), "rim": n(t.rim), "sun": n(t.sun), "glow": n(t.glow), "ink_ring": .bool(t.hasInkRing),
                "light_status_bar": .bool(t.statusBarIsLight), "night_grain": .bool(SplashGrain.isDark(t)),
            ]
        })
    }

    @Test func write() throws {
        try Contract.require(AppIconChoice.allCases.count >= 4, "an icon is missing")
        try Contract.write("browser/splash.json", [
            "_note": "The launch splash as numbers. Every number is text that reads back as the same number; use a small tolerance, as sin, cos, exp and pow differ in the last bits. mark: in the icon's 1024 canvas, y down; paper is three outlines and the window one after another. places: points on a screen. rise: seconds from the press; a grain is time, intensity, sharpness and how strongly it is felt. fold and dive: seconds from their own start, on the first screen of places, with the uniforms of SplashTimeline.swift. felt: a tap is time, intensity, sharpness and body. The pictures and the shaders are not here.",
            "mark": Self.mark(), "places": .array(Self.screens.map { Self.place($0.0, $0.1) }), "rise": Self.rise(), "fold": Self.fold(), "dive": Self.dive(),
            "felt": Self.felt(), "plans": Self.plans(), "gate": Self.gate(), "themes": Self.themes(),
        ])
    }
}
