// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// contract/vectors/browser/listen-text.json: what Listen reads of a page, how it moves in it, in which voice, and what each event does in each state.
@Suite struct PlainContractExportListen {
    static let long = Array(repeating: "word", count: 30).joined(separator: " ")
    static let texts: [(String?, String, Int)] = [
        ("Night Trains", "They are back. Europe loves them.\n\nTickets sell out.", 400), ("night trains", "Night Trains\n\nThey are back.", 400), ("Caf\u{E9}", "CAFE\n\nOpen.", 400), ("Night Trains", "Night Trains are back.", 400), ("  ", "One.", 400),
        ("Only a title", "", 400), ("Two\nlines", "Two lines\n\nText.", 400), (nil, "\n\nA line\nthat wraps.\n\n   \n\nNext  one.", 400), (nil, " \n\n ", 400), (nil, "One.\n\n\nTwo.\n\n\n\nThree.", 400), (nil, "One.\r\n\r\nTwo.", 400), (nil, "A\u{A0}b\u{2003}c\td.", 400),
        (nil, "Mr. Smith arrived at 3 p.m. today. He left.", 400), (nil, "\u{BF}D\u{F3}nde est\u{E1}? Aqu\u{ED}. \u{A1}Qu\u{E9} bien!", 400), (nil, "\u{4ECA}\u{65E5}\u{306F}\u{6674}\u{308C}\u{3067}\u{3059}\u{3002}\u{660E}\u{65E5}\u{306F}\u{96E8}\u{3067}\u{3059}\u{3002}", 400),
        (nil, "It costs 3.50 dollars... or more! \"Really?\" she said. Yes (it does.) End", 400), (nil, "no end mark", 400), (nil, long, 40), (nil, long, 400), (nil, String(repeating: "x", count: 25), 10), (nil, String(repeating: "x", count: 25) + " tail", 10),
        (nil, "aaaa bbbb cccc", 9), (nil, "aaaa bbbb cccc", 10), (nil, "aaaa bbbb", 9), (nil, "aaaa bbbb", 8), (nil, "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}", 2),
        (nil, String(repeating: "abcd ", count: 100) + "end.", 400), (nil, "Alpha one. Beta two.\n\nGamma three.\n\nDelta four. Echo five. Foxtrot six.", 400),
    ]

    @Test func write() throws {
        let scripts: [ContractValue] = Self.texts.map { title, text, limit in
            let s = ListenScript(title: title, text: text, maxSentenceLength: limit)
            return ["title": ContractValue(title), "text": .string(text), "limit": ContractValue(limit), "characters": ContractValue(s.characterCount), "paragraph_starts": .array(s.paragraphStarts.map { ContractValue($0) }),
                    "sentences": .array(s.sentences.map { ["text": .string($0.text), "paragraph": ContractValue($0.paragraph), "offset": ContractValue($0.offset)] }),
                    "at": .array((0...s.sentences.count).map { i in
                        let t = s.estimatedTimes(at: i)
                        return ["index": ContractValue(i), "next": s.nextParagraph(after: i).map { ContractValue($0) } ?? .null, "previous": ContractValue(s.previousParagraph(before: i)), "progress": ContractValue(s.progress(at: i)),
                                "elapsed": ContractValue(t.elapsed), "duration": ContractValue(t.duration)]
                    })]
        }
        let seconds: [ContractValue] = [(0, 1.0), (29, 2), (145, 0.75), (145, 0.1), (145, 0.05), (145, 0)].map { ["characters": ContractValue($0.0), "speed": ContractValue($0.1), "seconds": ContractValue(ListenScript.seconds(forCharacters: $0.0, speed: $0.1))] }

        func v(_ id: String, _ language: String, _ quality: Int, _ novelty: Bool = false) -> ListenVoicePick.Voice { .init(identifier: id, language: language, quality: quality, isNovelty: novelty) }
        let voices = [v("us", "en-US", 1), v("us.premium", "en-US", 3), v("gb", "en-GB", 2), v("bells", "en-US", 3, true), v("fr", "fr-FR", 1), v("ptbr", "pt-BR", 1), v("ptpt", "pt-PT", 2), v("tw", "zh-TW", 1), v("cn", "zh-CN", 1), v("mx", "es_MX", 2), v("la", "es-419", 2), v("plain", "it", 1), v("jingle", "ko-KR", 1, true)]
        var picks: [ContractValue] = []
        for language in [nil, "", "en", "en-US", "en-GB", "en-AU", "EN_gb", "pt", "pt-BR", "fr", "fr-CA", "zh", "zh-Hant", "zh-Hans", "zh-HK", "es", "es-419", "es-MX", "it-IT", "ko", "sw"] as [String?] {
            for preferred in [[], ["en-GB"], ["es-MX", "en-GB"], ["pt-PT", "es-419"], ["en", "en-GB"]] as [[String]] {
                for system in [nil, "us", "bells", "fr"] as [String?] {
                    picks.append(["language": ContractValue(language), "preferred": ContractValue(preferred), "system_default": ContractValue(system), "voice": ContractValue(ListenVoicePick.voice(for: language, among: voices, preferred: preferred, systemDefault: system))])
                }
            }
        }
        var languages: [ContractValue] = []
        for recognized in [nil, "", "fr", "zh-Hans", "-"] as [String?] {
            for page in [nil, "", "en", " de-AT ", "x-default", "und", "eng", "engl", "e", "zh-TW", "en1", "es_MX"] as [String?] {
                languages.append(["recognized": ContractValue(recognized), "page": ContractValue(page), "language": ContractValue(ListenVoicePick.language(recognized: recognized, page: page))])
            }
        }
        let regions: [ContractValue] = ["zh-Hant-TW", "es-419", "en", "en_us", "en-u-ca-gregory-GB", "de-1996-AT", "sl-rozaj", ""].map { ["code": .string($0), "region": ContractValue(ListenVoicePick.region(of: $0)), "key": .string(PageLanguage.key($0))] }

        // Every state that can be reached, and what each event does in it.
        let script = ListenScript(title: nil, text: Self.texts.last!.1), empty = ListenScript(title: nil, text: "")
        let events: [(String, ListenRules.Event)] = [
            ("request", .request), ("prepared at 0", .prepared(script, at: 0)), ("prepared at 4", .prepared(script, at: 4)), ("prepared at 6", .prepared(script, at: 6)), ("prepared empty", .prepared(empty, at: 0)), ("prepareFailed", .prepareFailed),
            ("began 1", .began(1)), ("began 5", .began(5)), ("began 6", .began(6)), ("reachedEnd", .reachedEnd), ("play", .play), ("pause", .pause), ("toggle", .toggle), ("skipForward", .skipForward), ("skipBack", .skipBack),
            ("setSpeed 1", .setSpeed(1)), ("setSpeed 2", .setSpeed(2)), ("setSpeed 3", .setSpeed(3)), ("interruptionBegan", .interruptionBegan), ("interruptionEnded resume", .interruptionEnded(shouldResume: true)),
            ("interruptionEnded stay", .interruptionEnded(shouldResume: false)), ("routeLost", .routeLost), ("pageAudioBegan", .pageAudioBegan), ("failed", .failed), ("stop", .stop),
        ]
        func say(_ r: ListenRules) -> String {
            let phase = switch r.phase { case .idle: "idle"; case .preparing: "preparing"; case .playing: "playing"; case .paused(.user): "paused by user"; case .paused(.interruption): "paused by interruption" }
            let pending = switch r.pendingPause { case nil: "no"; case .user: "user"; case .interruption: "interruption" }
            return "\(phase), text \(r.script == nil ? "no" : "yes"), at \(r.index), speed \(r.speed), session \(r.holdsSession ? "yes" : "no"), pause waiting \(pending)"
        }
        func say(_ c: ListenRules.Command) -> String { if case let .speak(from, speed) = c { "speak from \(from) speed \(speed)" } else { "\(c)" } }
        var states = [ListenRules()], known = [say(states[0])], rows: [ContractValue] = [], i = 0
        while i < states.count {
            let from = states[i]
            var does: [(String, ContractValue)] = []
            for (name, event) in events {
                var r = from
                let commands = r.handle(event), to = say(r)
                if !known.contains(to) { known.append(to); states.append(r) }
                does.append((name, ["commands": .array(commands.map { .string(say($0)) }), "to": ContractValue(known.firstIndex(of: to)!)]))
            }
            rows.append(["state": .string(known[i]), "active": .bool(from.isActive), "shows_playing": .bool(from.isPlaying), "events": .object(does)])
            i += 1
            try Contract.require(i < 2000, "the states have no end")
        }
        try Contract.require(states.count > 20, "only \(states.count) states")
        try Contract.write("browser/listen-text.json", [
            "_note": """
                ListenScript, ListenVoicePick and ListenRules of iOS. Lengths and offsets count characters as people see them (grapheme clusters). Sentences are ICU's, as of Foundation's .bySentences with .localized. \
                Of voices of the same rank iOS takes the first in the list. 'states' holds every state that can be reached from the first with these events; \
                'to' is the place of the next state in that list. The text of 'prepared' is the last of 'scripts'.
                """,
            "speeds": .array(FixedChoices.listenSpeeds.map { ContractValue($0) }), "rates": .array(FixedChoices.listenSpeeds.map { ContractValue(Double(FixedChoices.listenRates[$0]!)) }), "characters_per_second": ContractValue(FixedChoices.listenCharactersPerSecond),
            "first_speed": .array([1, 2, 3, 0.75].map { ["remembered": ContractValue($0), "speed": ContractValue(ListenRules(speed: $0).speed)] }),
            "scripts": .array(scripts), "seconds": .array(seconds),
            "voices": .array(voices.map { ["id": .string($0.identifier), "language": .string($0.language), "quality": ContractValue($0.quality), "novelty": .bool($0.isNovelty)] }), "picks": .array(picks), "languages": .array(languages), "regions": .array(regions), "states": .array(rows),
        ])
    }
}
