// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
import MessagesCore
@testable import Nearby
import Synchronization
import Testing

/// `messages/nearby-session.json`: scripts of People Nearby with a radio and a server made here, by the pinned NearbySession.
@MainActor
@Suite(.serialized) struct PlainContractExportNearbySession {
    /// What was asked of the radio and the server, in words, and how often anything happened at all.
    private final class Log: Sendable {
        let state = Mutex<(lines: [String], busy: Int)>(([], 0))
        func note(_ line: String?) { state.withLock { $0.busy += 1; if let line { $0.lines.append(line) } } }
        var busy: Int { state.withLock { $0.busy } }
        func take() -> [String] { state.withLock { s in defer { s.lines = [] }; return s.lines } }
    }

    /// Tokens by name: the people of the script have fixed ones, this phone's own are own1, own2 as they are made.
    private final class Names: Sendable {
        let own = Mutex<[Data]>([])
        static let people = ["ana", "ana's next", "ben", "cat", "eve", "nobody"]
        static func token(_ name: String) -> Data { Contract.testID("nearby \(name)") }
        func name(id: Data) -> String {
            if let known = Self.people.first(where: { NearbyCard.id(Self.token($0)) == id }) { return known }
            return own.withLock { all in
                if let i = all.firstIndex(of: id) { return "own\(i + 1)" }
                all.append(id)
                return "own\(all.count)"
            }
        }
        func name(broadcast: String?) -> String { broadcast.map { NearbyCard.token(fromBroadcast: $0).map { name(id: NearbyCard.id($0)) } ?? "?" } ?? "nothing" }
        func name(code: String) -> String {
            let ids = Self.people.map { NearbyCard.id(Self.token($0)) } + own.withLock { $0 }
            return ids.first { NearbyCard.meetCode($0) == code }.map { name(id: $0) } ?? "?"
        }
    }

    private final class Radio: NearbyTransport {
        let log: Log, names: Names, authorization: NearbyAuthorization
        let events = Mutex<(@MainActor @Sendable (NearbyTransportEvent) -> Void)?>(nil), on = Mutex<String?>(nil)
        init(_ log: Log, _ names: Names, _ authorization: NearbyAuthorization) { self.log = log; self.names = names; self.authorization = authorization }
        func start(_ e: @escaping @MainActor @Sendable (NearbyTransportEvent) -> Void) { events.withLock { $0 = e }; log.note("radio starts") }
        func advertise(_ broadcast: String?) { on.withLock { $0 = broadcast }; log.note("advertises \(names.name(broadcast: broadcast))") }
        func stop() { log.note("radio stops") }
    }

    private final class Directory: NearbyDirectory {
        struct State { var publish: [NearbyFailure] = [], resolve: [NearbyFailure] = [], around: [NearbyFailure] = [], onNetwork: [String] = [], unknown: Set<String> = [], lies: [String: String] = [:] }
        let log: Log, names: Names, state = Mutex(State())
        init(_ log: Log, _ names: Names) { self.log = log; self.names = names }

        /// ana's next is Ana's second token, with another name on its card.
        func entry(_ name: String) -> NearbyEntry {
            let token = Names.token(name), who = name.hasPrefix("ana") ? "ana" : name
            let card = NearbyCard.Contents(name: name == "ana's next" ? "Ana R." : name == "ana" ? "Ana" : name == "ben" ? "" : name.capitalized, handle: name == "eve" ? "Eve!" : who, k: name == "ana" ? Base64URL.encode(Contract.testID("nearby k")) : nil)
            let handle = state.withLock { $0.lies[name] } ?? (who == "cat" ? "CAT" : name == "eve" ? "Eve!" : who)
            return NearbyEntry(id: NearbyCard.id(token), accountID: "account of \(who)", handle: handle, card: try! NearbyCard.seal(card, token: token))
        }
        func publish(id: Data, card: Data) async throws(NearbyFailure) {
            let failure = state.withLock { $0.publish.isEmpty ? nil : $0.publish.removeFirst() }
            log.note("publish \(names.name(id: id))" + (failure.map { ": \($0)" } ?? ""))
            if let failure { throw failure }
        }
        func resolve(_ ids: [Data]) async throws(NearbyFailure) -> [NearbyEntry] {
            let failure = state.withLock { $0.resolve.isEmpty ? nil : $0.resolve.removeFirst() }, asked = ids.map(names.name(id:)).sorted()
            log.note("resolve \(asked.joined(separator: ", "))" + (failure.map { ": \($0)" } ?? ""))
            if let failure { throw failure }
            let unknown = state.withLock { $0.unknown }
            return asked.filter { $0 != "nobody" && !unknown.contains($0) }.map(entry)
        }
        func around(id: Data, lan: String) async throws(NearbyFailure) -> [NearbyEntry] {
            let failure = state.withLock { $0.around.isEmpty ? nil : $0.around.removeFirst() }
            log.note("around \(names.name(id: id)) on \(lan)" + (failure.map { ": \($0)" } ?? ""))
            if let failure { throw failure }
            return state.withLock { $0.onNetwork }.map(entry)
        }
        func allowMeetCode(_ code: String) async { log.note("allows the code of \(names.name(code: code))") }
        func end(id: Data) async { log.note("ends \(names.name(id: id))") }
    }

    private final class Clock { var t: TimeInterval = 1000 }

    private static let scripts: [(String, NearbyAuthorization, [String])] = [
        ("open, look, close", .allowed, ["open", "radio ready", "wait 5", "close", "wait 60"]), ("never asked", .notDetermined, ["open", "wait 5", "allow", "radio ready", "wait 2"]), ("closed under the explanation", .notDetermined, ["open", "close", "allow"]), ("refused before", .denied, ["open", "wait 5", "close"]),
        ("the radio's states", .allowed, ["open", "radio off", "radio ready", "hear ana", "wait 1", "radio unauthorized", "radio ready", "hear ana", "wait 1", "radio unsupported"]), ("nobody for a while", .allowed, ["open", "radio ready", "wait 25", "hear ana", "wait 2"]), ("quiet again after the last one went", .allowed, ["open", "radio ready", "hear ana", "wait 60"]),
        ("people heard", .allowed, ["open", "radio ready", "hear ana", "hear ben", "wait 2", "hear cat", "hear ana", "wait 2"]), ("no name of a phone, one's own, and an empty one", .allowed, ["open", "radio ready", "hear junk", "hear own", "wait 2"]), ("a handle that is none", .allowed, ["open", "radio ready", "hear eve", "wait 2"]),
        ("a token the server does not know is asked about again later", .allowed, ["open", "radio ready", "hear nobody", "hold 70 nobody"]), ("the naming is asked again after its life", .allowed, ["open", "radio ready", "hear ana", "hold 310 ana"]), ("a new token of the same person", .allowed, ["open", "radio ready", "hear ana", "wait 2", "hear ana's next", "wait 2", "wait 30"]),
        ("the server swaps two handles", .allowed, ["open", "radio ready", "lie ana ben", "hear ana", "hear ben", "wait 2"]), ("the server swaps handles by network", .allowed, ["open", "radio ready", "net A", "lie ana ben", "network ana", "wait 3"]), ("a new token in time", .allowed, ["open", "radio ready", "wait 245"]),
        ("the id was taken", .allowed, ["publish fails taken", "open", "radio ready", "wait 1"]), ("the id was taken twice", .allowed, ["publish fails taken", "publish fails taken", "open", "radio ready", "wait 12"]), ("offline at the start, then not", .allowed, ["publish fails offline", "publish fails offline", "open", "radio ready", "wait 25"]),
        ("busy", .allowed, ["publish fails busy 15", "open", "radio ready", "wait 20"]), ("busy, and Try Again", .allowed, ["publish fails busy 60", "open", "radio ready", "wait 2", "retry", "wait 2"]), ("a refusal that does not pass", .allowed, ["publish fails server", "open", "radio ready", "wait 30", "retry", "wait 1"]), ("signed out", .allowed, ["publish fails signed out", "open", "wait 12"]),
        ("offline when a new token is due: the old one stays until its end", .allowed, ["open", "radio ready", "hear ana", "wait 2", "publish always fails offline", "hold 545 ana", "publish works", "wait 12"]), ("the server forgot this phone", .allowed, ["open", "radio ready", "resolve fails gone", "hear ana", "wait 3"]),
        ("asked too often", .allowed, ["open", "radio ready", "resolve fails busy 5", "hear ana", "hold 8 ana"]), ("the server does not answer about a token", .allowed, ["open", "radio ready", "resolve fails offline", "hear ana", "hold 8 ana"]), ("on a network", .allowed, ["open", "radio ready", "net A", "network ana", "wait 5", "network nobody", "wait 12"]),
        ("on a network, slower after a minute", .allowed, ["open", "radio ready", "net A", "wait 75"]), ("by network, then heard, then not", .allowed, ["open", "radio ready", "net A", "network ana", "wait 3", "hear ana", "wait 2", "wait 32"]), ("another network", .allowed, ["open", "radio ready", "net A", "network ana", "wait 3", "network nobody", "net B", "wait 3", "net none", "wait 3"]),
        ("heard, and another network", .allowed, ["open", "radio ready", "net A", "network ana", "hear ana", "wait 3", "net none", "wait 1"]), ("the radio goes, the network stays", .allowed, ["open", "radio ready", "net A", "network ana, ben", "hear ana", "wait 3", "radio off", "wait 3"]), ("the radio is refused, the network finds", .allowed, ["open", "radio unauthorized", "net A", "wait 22", "network ana", "wait 3"]),
        ("a server without around", .allowed, ["open", "radio ready", "net A", "around fails unsupported", "wait 10"]), ("around too often", .allowed, ["open", "radio ready", "net A", "around fails busy 5", "wait 10"]), ("around, and the server forgot this phone", .allowed, ["open", "radio ready", "net A", "around fails gone", "wait 5"]), ("around does not answer", .allowed, ["open", "radio ready", "net A", "around fails server", "wait 10"]),
        ("closed and opened again", .allowed, ["open", "radio ready", "hear ana", "wait 2", "close", "open", "radio ready", "wait 2"]), ("seventeen at once are two questions", .allowed, ["open", "radio ready", "hear 17", "wait 3"]),
    ]

    private static func failure(_ words: [String]) throws -> NearbyFailure {
        switch words.first {
        case "taken": .taken
        case "offline": .offline
        case "busy": .rateLimited(seconds: Int(words[1])!)
        case "server": .server
        case "gone": .notOnView
        case "signed": .notSignedIn
        case "unsupported": .unsupported
        default: throw Contract.Failure("no such failure: \(words)")
        }
    }

    private func run(_ authorization: NearbyAuthorization, _ words: [String]) async throws -> [ContractValue] {
        let log = Log(), names = Names(), radio = Radio(log, names, authorization), server = Directory(log, names), clock = Clock()
        let session = NearbySession(transport: radio, directory: server, me: { log.note(nil); return .init(name: "Abe", handle: "abe", k: nil) }, now: { clock.t }, runsTimer: false)
        var steps: [ContractValue] = [], last = "", always = false
        /// Until nothing more comes of it. A quiet second costs nothing.
        func settle(_ before: Int) async throws {
            for _ in 0..<30 { await Task.yield() }
            guard log.busy != before else { return }
            var still = 0, seen = log.busy
            while still < 6 {
                try await Task.sleep(for: .milliseconds(10))
                let now = log.busy
                still = now == seen ? still + 1 : 0
                seen = now
            }
        }
        func note(_ word: String?) {
            let people: [ContractValue] = session.people.map { p in
                let via = [p.via.contains(.radio) ? "radio" : nil, p.via.contains(.network) ? "network" : nil].compactMap { $0 }
                return ["account": .string(p.accountID), "handle": .string(p.handle), "name": .string(p.name), "k": ContractValue(p.k), "via": ContractValue(via), "code_of": .string(names.name(code: p.meetCode)), "first_s": ContractValue(Int(p.firstHeard - 1000)), "last_s": ContractValue(Int(p.lastHeard - 1000))]
            }
            // The order in which the server hears of things that do not wait for each other says nothing.
            let calls = log.take(), shown = "\(session.phase) \(session.isQuiet) \(session.people.map { "\($0.accountID) \($0.name) \($0.via.rawValue) \($0.meetCode)" })"
            guard word != nil || !calls.isEmpty || shown != last else { return }
            last = shown
            steps.append(["at": ContractValue(Int(clock.t - 1000)), "do": ContractValue(word), "calls": ContractValue(calls.sorted()), "phase": .string("\(session.phase)"), "quiet": .bool(session.isQuiet), "people": .array(people)])
        }
        func hear(_ name: String) { radio.events.withLock { $0 }?(.heard(broadcast: NearbyCard.broadcast(Names.token(name)))) }
        for word in words {
            let parts = word.split(separator: " ").map(String.init), rest = parts.dropFirst().joined(separator: " "), before = log.busy
            switch parts[0] {
            case "wait", "hold":
                note(word)
                for second in 1...Int(parts[1])! {
                    let before = log.busy
                    clock.t += 1
                    if parts[0] == "hold", second % 3 == 0 { hear(parts[2]) }
                    if always { server.state.withLock { $0.publish = [.offline] } }
                    session.tick()
                    try await settle(before)
                    note(nil)
                }
                continue
            case "open": session.open()
            case "allow": session.allow()
            case "close": session.close()
            case "retry": session.retry()
            case "radio":
                let states: [String: NearbyRadio] = ["ready": .ready, "off": .off, "unauthorized": .unauthorized, "unsupported": .unsupported]
                radio.events.withLock { $0 }?(.radio(try #require(states[parts[1]])))
            case "net": radio.events.withLock { $0 }?(.localNetwork(parts[1] == "none" ? nil : parts[1]))
            case "hear":
                if rest == "junk" {
                    for junk in ["Ana's iPhone", "", String(repeating: "A", count: 21)] { radio.events.withLock { $0 }?(.heard(broadcast: junk)) }
                } else if rest == "own" {
                    if let own = radio.on.withLock({ $0 }) { radio.events.withLock { $0 }?(.heard(broadcast: own)) }
                } else if rest == "17" {
                    // The clock moves with each, so the order of the questions is the order of hearing, newest first.
                    for i in 1...17 { clock.t += 0.001; radio.events.withLock { $0 }?(.heard(broadcast: NearbyCard.broadcast(Contract.testID("nearby many \(i)")))) }
                    clock.t = clock.t.rounded(.down)
                } else { hear(rest) }
            case "network": server.state.withLock { $0.onNetwork = rest == "nobody" ? [] : rest.components(separatedBy: ", ") }
            case "lie": server.state.withLock { $0.lies = [parts[1]: parts[2], parts[2]: parts[1]] }
            case "publish" where rest == "always fails offline": always = true
            case "publish" where rest == "works": always = false; server.state.withLock { $0.publish = [] }
            case "publish": let f = try Self.failure(Array(parts.dropFirst(2))); server.state.withLock { $0.publish.append(f) }
            case "resolve": let f = try Self.failure(Array(parts.dropFirst(2))); server.state.withLock { $0.resolve.append(f) }
            case "around": let f = try Self.failure(Array(parts.dropFirst(2))); server.state.withLock { $0.around.append(f) }
            default: throw Contract.Failure("no such step: \(word)")
            }
            try await settle(before)
            note(word)
        }
        session.close()
        return steps
    }

    @Test func write() async throws {
        var out: [ContractValue] = []
        for (name, authorization, words) in Self.scripts {
            let steps = try await run(authorization, words)
            try Contract.require(steps.count >= words.count, "\(name): \(steps.count) steps")
            out.append(["name": .string(name), "permission": .string("\(authorization)"), "words": ContractValue(words), "steps": .array(steps)])
        }
        try Contract.write("messages/nearby-session.json", [
            "_note": """
                People Nearby while it is open, by the pinned NearbySession: each script's words, and after each word or second in which anything changed the calls to the radio and to the server and what the screen shows. calls are sorted by name; those of one step may run side by side. own1 and own2 are this phone's tokens as it makes them, the others belong to the people of people_table; ana's next is Ana's second one. \
                'wait n' is n ticks of one second; 'hold n x' the same with x heard every third second; 'network x' is whom the server finds on the same network from then on; 'lie a b' makes the server give each the other's handle; '... fails why' is the next answer, 'always' every one. code_of: whose token the code of an Add belongs to.
                """,
            "limits_s": [
                "rotation": ContractValue(Int(FixedChoices.nearbyTokenRotation)), "advertise_at_most": ContractValue(Int(FixedChoices.nearbyAdvertiseMax)), "naming_life": ContractValue(Int(FixedChoices.nearbyNamingLife)), "forget": ContractValue(Int(FixedChoices.nearbyForget)), "resolve_interval": ContractValue(Int(FixedChoices.nearbyResolveInterval)),
                "unknown_retry": ContractValue(Int(FixedChoices.nearbyUnknownRetry)), "retry_interval": ContractValue(Int(FixedChoices.nearbyRetryInterval)), "quiet_after": ContractValue(Int(FixedChoices.nearbyQuietAfter)), "around_interval": ContractValue(Int(FixedChoices.nearbyAroundInterval)), "around_slow_interval": ContractValue(Int(FixedChoices.nearbyAroundSlowInterval)),
                "around_fast_for": ContractValue(Int(FixedChoices.nearbyAroundFastFor)), "around_forget": ContractValue(Int(FixedChoices.nearbyAroundForget)),
            ],
            "resolve_batch": ContractValue(FixedChoices.nearbyResolveBatch),
            "people_table": .array(Names.people.map { name in
                let e = Directory(Log(), Names()).entry(name), card = NearbyCard.open(e.card, token: Names.token(name))
                return ["token_name": .string(name), "token": .string(NearbyCard.broadcast(Names.token(name))), "account": .string(e.accountID), "server_handle": name == "nobody" ? .null : .string(e.handle), "card_name": ContractValue(card?.name), "card_handle": ContractValue(card?.handle), "card_k": ContractValue(card?.k)]
            }),
            "scripts": .array(out),
        ])
    }
}
