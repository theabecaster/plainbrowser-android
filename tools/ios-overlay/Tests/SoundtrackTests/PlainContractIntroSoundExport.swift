// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import Soundtrack
import Testing

/// `browser/soundtrack-rules.json`: `IntroSound.decide` for every state there is.
@Suite struct PlainContractExportIntroSound {
    @Test func everyState() throws {
        typealias Readings = IntroSound.Readings
        let others: [(String, Readings.OtherAudio)] = [("none", .none), ("reported", .reported), ("confirmed", .confirmed)]
        let choices: [(String, SoundtrackMusic?)] = [("none", nil), ("on", .on), ("off", .off)]
        let volumes: [(String, Bool?)] = [("not read", nil), ("heard", false), ("silent", true)]
        let flags: [(String, WritableKeyPath<Readings, Bool>)] = [
            ("is_up", \.isUp), ("foreground", \.foreground), ("active", \.active), ("page_sound", \.pageSound), ("interrupted", \.interrupted),
            ("call", \.call), ("failed", \.failed), ("unplugged", \.unplugged), ("resting", \.resting),
        ]
        // A row is a string of one letter per cell, so that all 13,824 states stay a file one can open.
        var answers: [String: Int] = [:], order: [ContractValue] = [], rows: [ContractValue] = []
        for (_, other) in others {
            for (_, choice) in choices {
                for (_, volume) in volumes {
                    var line = ""
                    for bits in 0 ..< 1 << flags.count {
                        var now = Readings()
                        for (i, flag) in flags.enumerated() { now[keyPath: flag.1] = bits >> i & 1 == 1 }
                        (now.otherAudio, now.choice, now.volumeSilent) = (other, choice, volume)
                        let a = IntroSound.decide(now)
                        let key = "\(a)"
                        if answers[key] == nil {
                            answers[key] = answers.count
                            order.append([
                                "sound": .string("\(a.sound)"), "haptics": .bool(a.haptics), "button": .string("\(a.button)"), "opening_taps": .bool(a.openingTaps),
                                "reason": ContractValue(a.reason?.rawValue), "waits": .bool(a.waits),
                            ])
                        }
                        line.unicodeScalars.append(Unicode.Scalar(UInt8(ascii: "A") + UInt8(answers[key]!)))
                    }
                    rows.append(.string(line))
                }
            }
        }
        try Contract.require(answers.count <= 58, "too many answers for one letter each")
        try Contract.write("browser/soundtrack-rules.json", [
            "_note": "The one answer of the intro's sound (IntroSound.decide) for every state. Written by the pinned Swift. states has one line for each other_audio, choice and volume, the last changing fastest. A line has one letter for each value of the flags read as a number, the first flag its lowest bit. The letter A is the first answer, B the second, and so on in ASCII.",
            "other_audio": ContractValue(others.map(\.0)), "choice": ContractValue(choices.map(\.0)), "volume": ContractValue(volumes.map(\.0)),
            "flags": ContractValue(flags.map(\.0)), "answers": .array(order), "states": .array(rows),
        ])
    }
}
