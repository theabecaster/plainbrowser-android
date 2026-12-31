// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import FeatureUI
import Foundation
import Testing

/// `browser/notice-paper.json`: how the sticker of a message dries, lets go and falls, by the pinned Swift.
@Suite struct PlainContractExportNoticePaper {
    private struct Case: Sendable { let sheet: SIMD2<Float>, mirrored: Bool, seed: UInt64; var room: Float = 775 }
    private nonisolated static let phone = SIMD2<Float>(386, 65)

    private static let cases: [Case] = {
        let phones = [false, true].flatMap { way in (1 ... 20 as ClosedRange<UInt64>).map { Case(sheet: phone, mirrored: way, seed: $0) } }
        let others: [SIMD2<Float>] = [SIMD2(300, 65), SIMD2(420, 85), SIMD2(386, 200), SIMD2(386, 330)]
        let sizes = others.flatMap { size in
            [false, true].flatMap { way in (1 ... 4 as ClosedRange<UInt64>).map { Case(sheet: size, mirrored: way, seed: $0) } }
        }
        // From a low split window to a tall screen.
        let rooms = [60, 250, 500, 1300].flatMap { (room: Float) in [false, true].map { Case(sheet: phone, mirrored: $0, seed: 5, room: room) } }
        return phones + sizes + rooms
    }()

    private static let whole = [
        Case(sheet: phone, mirrored: false, seed: 1), Case(sheet: phone, mirrored: true, seed: 7),
        Case(sheet: SIMD2(420, 85), mirrored: false, seed: 3), Case(sheet: SIMD2(386, 330), mirrored: true, seed: 2),
    ]

    /// Every bit of every point of every frame, in one number (FNV-1a, a whole number at a time).
    private nonisolated static func digest(_ points: [SIMD4<Float>]) -> String {
        var h: UInt64 = 0xCBF2_9CE4_8422_2325
        for p in points { for v in [p.x, p.y, p.z] { h = (h ^ UInt64(v.bitPattern)) &* 0x100_0000_01B3 } }
        return String(format: "%016llx", h)
    }

    private nonisolated static func row(_ paper: NoticeStickerPaper, _ f: Int) -> ContractValue {
        let m = paper.middle[f]
        return .string("\(f) \(paper.glue[f]) \(paper.height[f]) \(m.x) \(m.y) \(m.z)")
    }

    private nonisolated static func about(_ c: Case, _ paper: NoticeStickerPaper) -> [(String, ContractValue)] {
        [
            ("sheet", .string("\(c.sheet.x) \(c.sheet.y)")), ("room", .string("\(c.room)")), ("mirrored", .bool(c.mirrored)), ("seed", .int(c.seed)),
            ("free", .string("\(paper.free)")), ("end", .string("\(paper.end)")), ("digest", .string(digest(paper.points))),
        ]
    }

    private nonisolated static func some(_ c: Case) -> ContractValue {
        let paper = NoticeStickerPaper(sheet: c.sheet, room: c.room, mirrored: c.mirrored, seed: c.seed), last = paper.middle.count - 1
        let frames = Array(stride(from: 23, to: last, by: 24)) + [last]
        return .object(about(c, paper) + [("frames", .array(frames.map { row(paper, $0) }))])
    }

    private nonisolated static func all(_ c: Case) -> ContractValue {
        let paper = NoticeStickerPaper(sheet: c.sheet, room: c.room, mirrored: c.mirrored, seed: c.seed), n = NoticeStickerPaper.count
        func text(_ p: SIMD4<Float>) -> String { "\(p.x) \(p.y) \(p.z)" }
        let moments = [0.25, 0.75, NoticeStickerPaper.dries, 1.6, paper.free, paper.free + 0.2, paper.free + 0.4, paper.end]
        let poses: [ContractValue] = moments.map { t in
            let f = min(Int((t * 120).rounded()), paper.middle.count - 1)
            return ["frame": .init(f), "points": .array((0 ..< n).map { .string(text(paper.points[f * n + $0])) })]
        }
        // Between two frames, before the first, after the last, and part of the way back to flat.
        let asked: [ContractValue] = [-1, 0, 0.004, 0.5037, 1.4999, paper.free + 0.1234, paper.end + 1].flatMap { t in
            [0, 0.3, 1].map { (laid: Float) in
                let points = paper.points(at: t, laid: laid)
                return [
                    "at": .string("\(t)"), "laid": .string("\(laid)"), "height": .string("\(paper.height(at: t))"), "glue": .init(paper.glue(at: t)),
                    "points": .array(stride(from: 0, to: n, by: 23).map { .string("\($0) " + text(points[$0])) }),
                ]
            }
        }
        return .object(about(c, paper) + [
            ("frames", .array(paper.middle.indices.map { row(paper, $0) })), ("poses", .array(poses)), ("asked", .array(asked)),
        ])
    }

    /// Four at a time: others work on the Mac too.
    private nonisolated static func each(_ cases: [Case], _ work: @escaping @Sendable (Case) -> ContractValue) async -> [ContractValue] {
        var made: [Int: ContractValue] = [:]
        for from in stride(from: 0, to: cases.count, by: 4) {
            await withTaskGroup(of: Made.self) { group in
                for k in from ..< min(from + 4, cases.count) {
                    let one = cases[k]
                    group.addTask { Made(at: k, value: work(one)) }
                }
                for await one in group { made[one.at] = one.value }
            }
        }
        return cases.indices.map { made[$0]! }
    }

    private struct Made: @unchecked Sendable { let at: Int, value: ContractValue }

    @Test func write() async throws {
        let cases = await Self.each(Self.cases) { Self.some($0) }, whole = await Self.each(Self.whole) { Self.all($0) }
        try Contract.require(cases.count == 80 && whole.count == 4, "a case is missing")
        try Contract.write("browser/notice-paper.json", [
            "_note": "How a message's sticker leaves by itself (NoticeStickerPaper). Every number is text that reads back as the same Float; free and end are seconds from the start of the drying, as Doubles. A frame is: its index, the points that still stick, the highest point, and the middle's x, y and z. digest is FNV-1a 64 over the bits of x, y and z of every point of every frame. cases: every 24th frame and the last. whole: every frame, all 231 points at eight frames, and what is answered between the frames (asked: the point's index, x, y, z).",
            "dries": .string("\(NoticeStickerPaper.dries)"), "room_ahead": .string("\(NoticeStickerPaper.roomAhead)"),
            "cases": .array(cases), "whole": .array(whole),
        ])
    }
}
