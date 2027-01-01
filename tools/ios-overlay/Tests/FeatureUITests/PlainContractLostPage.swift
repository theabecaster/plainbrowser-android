// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import CoreGraphics
@testable import FeatureUI
import Foundation
import Testing

/// `browser/lost-page.json`: the small flight on a failed page, step by step, and where its world lies, by the pinned Swift.
@Suite struct PlainContractExportLostPage {
    private static func n(_ v: Double) -> ContractValue { .string("\(v)") }
    private static func n(_ v: CGFloat) -> ContractValue { .string("\(Double(v))") }
    private static func n(_ r: CGRect) -> ContractValue { [n(r.minX), n(r.minY), n(r.width), n(r.height)] }

    private static func state(_ f: LostPageFlight) -> ContractValue {
        [
            "phase": .string("\(f.phase)"), "y": n(f.y), "shown_y": n(f.shownY), "velocity": n(f.velocity), "tilt": n(f.tilt), "lift": n(f.lift), "score": ContractValue(f.score),
            "travelled": n(f.travelled), "off_the_ground": .bool(f.isOffTheGround), "clear": .bool(f.isClear),
            "strips": .array(f.strips.map { ["id": ContractValue($0.id), "x": n($0.x), "gap_y": n($0.gapY), "gap": n($0.gap), "passed": .bool($0.isPassed)] }),
        ]
    }

    /// A run with a tap on each of `taps`' frames; with none, the steady player taps. Every `each`th frame is written down.
    private static func flight(
        _ name: String, width: Double, height: Double = 598, planeX: Double = 110, firstStrip: Double = 285, seed: UInt64, rate: Int, frames: Int, each: Int,
        taps: [Int]? = nil, late: Int? = nil, turn: (frame: Int, width: Double, height: Double, planeX: Double)? = nil
    ) -> ContractValue {
        var f = LostPageFlight(width: width, height: height, planeX: planeX, firstStrip: firstStrip, seed: seed)
        var kicks: [ContractValue] = [], ends: ContractValue = .null, rows: [ContractValue] = [["frame": 0, "state": state(f)]]
        for frame in 1 ... frames {
            if taps?.contains(frame) ?? f.wantsKick {
                f.puff()
                kicks.append(ContractValue(frame))
            }
            if let turn, turn.frame == frame { f.setField(width: turn.width, height: turn.height, planeX: turn.planeX) }
            let events = f.advance(by: (frame == late ? 9 : 1) / Double(rate))
            if events.ended { ends = ContractValue(frame) }
            if frame % each == 0 || events.ended || events.passed > 0 || frame == turn?.frame {
                rows.append(["frame": ContractValue(frame), "passed": ContractValue(events.passed), "ended": .bool(events.ended), "state": state(f)])
            }
        }
        return [
            "name": .string(name), "width": n(width), "height": n(height), "plane_x": n(planeX), "first_strip": n(firstStrip), "seed": ContractValue(seed), "rate": ContractValue(rate),
            "frames": ContractValue(frames), "kicks": .array(kicks), "late_frame": late.map { ContractValue($0) } ?? .null,
            "turn": turn.map { ["frame": ContractValue($0.frame), "width": n($0.width), "height": n($0.height), "plane_x": n($0.planeX)] } ?? .null,
            "ended": ends, "rows": .array(rows),
        ]
    }

    private static func places() -> [ContractValue] {
        let pages: [(CGSize, CGFloat, CGFloat)] = [
            (CGSize(width: 393, height: 852), 59, 96), (CGSize(width: 320, height: 568), 20, 60), (CGSize(width: 852, height: 393), 0, 60), (CGSize(width: 299, height: 700), 40, 60),
            (CGSize(width: 1032, height: 1376), 24, 20), (CGSize(width: 411, height: 914), 48, 90), (CGSize(width: 500, height: 320), 24, 40), (CGSize(width: 700, height: 900), 48, 24),
        ]
        return pages.flatMap { size, top, bottom in
            [CGFloat(0.3), 0.6, 0.85].map { part in
                let words = CGRect(x: 24, y: (size.height * part - 60).rounded(), width: min(size.width - 48, 420), height: 120)
                let l = LostPageLayout(size: size, words: words, top: top, bottom: bottom)
                let world: ContractValue = l.map { l in
                    let at = l.point(200, 300)
                    return [
                        "ground": n(l.ground), "ceiling": n(l.ceiling), "unit": n(l.unit), "plane_x": n(l.planeX), "resting": n(l.restingFrame), "wide": .bool(l.isWide),
                        "first_strip": n(l.firstStrip(wordsEnd: words.maxX)), "width": n(l.width), "height": n(l.height), "point_200_300": [n(at.x), n(at.y)],
                    ]
                } ?? .null
                return ["size": [n(size.width), n(size.height)], "words": n(words), "top": n(top), "bottom": n(bottom), "world": world]
            }
        }
    }

    @Test func write() throws {
        try Contract.write("browser/lost-page.json", [
            "_note": "The flight of the lost page, by the pinned Swift (LostPageFlight.swift, LostPageLayout.swift). A run is made from its seed; kicks are the frames before which there was a tap, and with a turn the field changes before that frame too, after the tap. A frame is 1 / rate s, late_frame nine times that. rows: every so many frames, and each frame on which something happens. places: where the world lies on a page, null where there is no room. Use a small tolerance.",
            "nose": .array(stride(from: -500.0, through: 300, by: 50).map { [Self.n($0), Self.n(LostPageFlight.nose(at: $0)), Self.n(LostPageFlight.nose(at: $0, share: 0.6))] }),
            "outline": .array(LostPageFlight.outline.map { [Self.n($0.x), Self.n($0.y)] }),
            "flights": [
                Self.flight("a steady player at 120", width: 350, seed: 5, rate: 120, frames: 2400, each: 60),
                Self.flight("a steady player at 60", width: 350, seed: 5, rate: 60, frames: 1200, each: 30),
                Self.flight("a low page", width: 1090, height: 375, planeX: 210, seed: 77, rate: 120, frames: 1200, each: 60),
                Self.flight("a wide page, the first strip far", width: 1160, planeX: 210, firstStrip: 520, seed: 1_234_567_890_123, rate: 120, frames: 1200, each: 60),
                Self.flight("no tap", width: 350, seed: 1, rate: 120, frames: 240, each: 10, taps: []),
                Self.flight("taps without end, under the top", width: 350, seed: 9, rate: 120, frames: 300, each: 10, taps: Array(stride(from: 5, through: 300, by: 12))),
                Self.flight("a tap in the first kick", width: 350, seed: 2, rate: 120, frames: 200, each: 10, taps: [3]),
                Self.flight("a late frame", width: 350, seed: 5, rate: 60, frames: 180, each: 10, late: 70),
                Self.flight("turned to its side and on", width: 350, seed: 21, rate: 120, frames: 1200, each: 60, turn: (400, 1090, 375, 210)),
                Self.flight("turned while it falls", width: 350, seed: 1, rate: 120, frames: 300, each: 10, taps: [], turn: (70, 582, 595, 126)),
            ],
            "places": .array(Self.places()),
        ])
    }
}
