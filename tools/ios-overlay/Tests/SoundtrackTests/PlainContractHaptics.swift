// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
@testable import Soundtrack
import Testing

/// `browser/haptic-score.json`: the intro's felt part, worked out of score.json by the pinned HapticScore.
@Suite struct PlainContractExportHaptics {
    /// The shortest text that gives the same Double again.
    private func text(_ d: Double) -> String { "\(d)" }
    private func value(_ notes: [HapticNote]) -> ContractValue {
        ContractValue(notes.map { n in
            ([text(n.beat), "\(n.voice)", text(n.intensity), text(n.sharpness), text(n.duration), text(n.decay)] + (n.struck ? ["struck"] : []) + (n.anchorsBar ? ["bar"] : [])).joined(separator: " ")
        })
    }

    @Test func write() throws {
        guard let folder = SoundtrackScore.directory else { throw Contract.Failure("no score.json") }
        let score = try HapticScore.load(from: folder), names = score.scenes.keys.sorted()
        func span(_ s: String, _ at: Double) -> HapticSpan { HapticSpan(scene: s, startBeat: at) }
        var cases: [ContractValue] = []
        func add(_ name: String, _ a: HapticArrangement, from: Double, history: [(beat: Double, length: Double)] = []) {
            let notes = score.touches(a, from: from, history: history), pattern = HapticPattern(notes, startBeat: from, secondsPerBeat: score.secondsPerBeat)
            func at(_ s: HapticSpan?) -> ContractValue { s.map { ["scene": .string($0.scene), "beat": .string(text($0.startBeat))] } ?? .null }
            cases.append([
                "name": .string(name), "from": .string(text(from)), "outgoing": at(a.outgoing), "current": at(a.current), "stingers": .array(a.stingers.map { ["clip": .string($0.clip), "beat": .string(text($0.atBeat))] }),
                "history": ContractValue(history.map { "\(text($0.beat)) \(text($0.length))" }), "touches": value(notes), "seconds": ContractValue(pattern.touches.map { text($0.time) }), "duty": .string(text(score.duty(of: notes))),
            ])
        }
        for name in names { add(name, .init(current: span(name, 0)), from: 0) }
        guard let loud = names.first(where: { !score.touches(.init(current: span($0, 0)), from: 0).isEmpty }), let other = names.last(where: { $0 != loud && !score.touches(.init(current: span($0, 0)), from: 0).isEmpty }) else { throw Contract.Failure("no scene is felt") }
        add("joined in the middle, across the end of the loop", .init(current: span(loud, 0)), from: Double(score.loopBeats) - 3.5)
        add("one scene, then the next at a bar", .init(outgoing: span(loud, 0), current: span(other, 8)), from: 2)
        for clip in score.stingers.keys.sorted() { add("figure \(clip)", .init(current: span(loud, 0), stingers: [.init(id: 1, clip: clip, atBeat: 4)]), from: 0) }
        if let quiet = names.first(where: { FixedChoices.introHapticsQuietScenes.contains($0) }), let clip = score.stingers.keys.sorted().first { add("a figure over a quiet scene", .init(outgoing: span(loud, 0), current: span(quiet, 4), stingers: [.init(id: 1, clip: clip, atBeat: 3)]), from: 0) }
        add("a touch just before", .init(current: span(loud, 0)), from: 0, history: [(beat: -0.05, length: 0.2)])
        add("nothing plays", .init(), from: 0)
        let level = HapticEnvelope(from: 1, to: 0, startHost: 10, length: 2)
        try Contract.write("browser/haptic-score.json", [
            "_note": """
                What the hand feels of the intro, by the pinned HapticScore from the same score.json. Numbers are texts that read back to the same Double. A touch is 'beat voice intensity sharpness duration decay', then struck and bar where they hold. \
                seconds are the touches' times from the start of the pattern. ending is the last touch for a clip that begins at beat 0. level is an equal-power way from 1 to 0 in 2 s from host time 10, read from the host times given: 'time value'; it is made with sine and cosine, so compare its values to 1e-12.
                """,
            "bpm": .string(text(score.bpm)), "loop_beats": ContractValue(score.loopBeats), "beats_per_bar": ContractValue(score.beatsPerBar), "bass": value(score.bass), "rhythm": value(score.rhythm), "strums": value(score.strums),
            "scenes": .object(names.map { n in let v = score.scenes[n]!; return (n, ["bass": .bool(v.bass), "rhythm": .bool(v.rhythm), "strums": .bool(v.strums), "quiet": .bool(FixedChoices.introHapticsQuietScenes.contains(n))]) }),
            "stingers": .object(score.stingers.keys.sorted().map { ($0, ContractValue(score.stingers[$0]!.map(text))) }), "ending": value([score.ending(clipBeat: 0)]), "cases": .array(cases),
            "level": .object([9.0, 10, 11, 12, 13].map { host in (text(host), ContractValue(level.points(fromHost: host).map { "\(text($0.time)) \(text($0.value))" })) }),
        ])
    }
}
