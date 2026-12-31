// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Synchronization

/// What a store hands to persistence, in order, and when it waits for it.
final class Recorder: TabPersistence {
    enum Item { case change(TabChange), flush }
    private let items = Mutex<[Item]>([])
    var recorded: [Item] { items.withLock { $0 } }
    func enqueue(_ change: TabChange) { items.withLock { $0.append(.change(change)) } }
    func flush() async { items.withLock { $0.append(.flush) } }
}

/// One script on a TabStore: each call is written down with its arguments, its answer, all that went to persistence and the whole store after it.
/// Everything has a name (t1, w1, p1), because the store makes some ids itself: those get the names new1, w-new1, s1 and c1 when they first show.
@MainActor final class TabScript {
    let clock = TestClock(), start: Date
    private(set) var store: TabStore
    private(set) var steps: [ContractValue] = []
    /// The store before the last launch that kept it, for the calls that take over from one.
    private var early: TabStore?
    /// The session that went to persistence last, or the one of the launch: the only thing a new start has.
    private var saved = TabSession.empty
    private var sent = Recorder(), names: [UUID: String] = [:], counts: [String: Int] = [:]
    /// Every tab that a step has shown, for the questions about those that are gone.
    private var gone = Set<TabID>()
    private(set) var inUse = Set<UUID>(), waiting = Set<UUID>(), holding = Set<UUID>()

    init() {
        start = clock.now
        store = TabStore(now: { .distantPast })
        names[Profile.defaultID] = "personal"
    }

    // MARK: Names

    func id(_ name: String) -> UUID {
        if let known = names.first(where: { $0.value == name })?.key { return known }
        let id = Contract.testID("tab rules: \(name)").withUnsafeBytes { UUID(uuid: $0.loadUnaligned(as: uuid_t.self)) }
        names[id] = name
        return id
    }

    private func name(_ id: UUID, _ kind: String) -> String {
        if let known = names[id] { return known }
        counts[kind, default: 0] += 1
        precondition(!names.values.contains(kind + String(counts[kind]!)), "a name that a script gives is one the store's own ids get")
        names[id] = kind + String(counts[kind]!)
        return names[id]!
    }

    func tab(_ id: UUID?) -> String { id.map { name($0, "new") } ?? "-" }
    func window(_ id: UUID) -> String { name(id, "w-new") }
    func split(_ id: UUID) -> String { name(id, "s") }
    func batch(_ id: UUID) -> String { name(id, "c") }
    func profile(_ id: UUID) -> String { name(id, "p-new") }
    func list(_ ids: [UUID]) -> String { "[" + ids.map(tab).joined(separator: " ") + "]" }
    private func seconds(_ date: Date) -> String { String(Int(date.timeIntervalSince(start).rounded())) }
    static func url(_ text: String?) -> URL? { text.flatMap { URL(string: "https://\($0).example/") } }

    // MARK: The store as text

    private func text(_ splits: [TabSplit], in lists: [TabID]) -> String {
        let place = Dictionary(lists.enumerated().map { ($1, $0) }, uniquingKeysWith: { a, _ in a })
        func at(_ s: TabSplit) -> Int { s.tabs.first.flatMap { place[$0] } ?? .max }
        return "[" + splits.sorted { at($0) < at($1) }.map(text).joined(separator: " ") + "]"
    }

    private func text(_ s: TabSplit) -> String { "\(split(s.id))(\(s.tabs.map(tab).joined(separator: "+")) focus \(s.focused))" }

    // In the order of the text: an id gets its name where it is first read.
    private func line(_ id: WindowID, _ owner: ProfileID, _ panes: [TabID?], _ focus: Int, _ tabs: [TabID], _ hidden: [TabID]?, _ splits: [TabSplit]) -> String {
        "window \(window(id)): profile \(profile(owner)), panes [\(panes.map(tab).joined(separator: " "))] focus \(focus), tabs \(list(tabs))"
            + (hidden.map { ", private \(list($0))" } ?? "") + ", splits \(text(splits, in: tabs + (hidden ?? [])))"
    }

    private func line(_ t: TabEntry) -> String {
        "tab \(tab(t.id)): url \(t.url?.absoluteString ?? "-"), title \(t.title ?? "-"), opener \(tab(t.openerID)), profile \(profile(t.profileID)), "
            + "made \(seconds(t.createdAt)), seen \(seconds(t.lastActiveAt))" + (t.thumbnail.map { ", picture \($0.fileName) \($0.revision)" } ?? "")
            + (t.isPinned ? ", pinned" : "") + (t.isPrivate ? ", private" : "")
    }

    private func lines(_ closed: [ClosedTabBatch]) -> [String] {
        closed.flatMap { b in
            ["closed \(batch(b.id)) at \(seconds(b.closedAt)): " + b.tabs.map { c in
                "\(tab(c.entry.id)) in \(window(c.windowID)) place \(c.index) after \(tab(c.previousTabID)) pane \(c.pane.map(String.init) ?? "-")"
                    + (c.wasFocused ? " focused" : "")
                    + (c.splitID.map { " split \(split($0)) side \(c.splitSide.map(String.init) ?? "-")" + (c.splitFocused ? " its focus" : "") } ?? "")
            }.joined(separator: "; ")] + b.tabs.map { "closed " + line($0.entry) }
        }
    }

    private func line(_ profiles: [Profile]) -> String { "profiles: " + profiles.map { "\(profile($0.id)) \"\($0.name)\"" }.joined(separator: ", ") }

    func lines(_ s: TabSession) -> [String] {
        s.windows.map { line($0.id, $0.profileID, $0.panes, $0.focusedPane, $0.tabIDs, nil, $0.splits) } + s.tabs.map(line) + lines(s.recentlyClosed) + [line(s.profiles)]
    }

    func state() throws -> [String] {
        let open = store.windows.flatMap { $0.tabIDs + $0.privateTabIDs }
        try Contract.require(Set(open) == Set(store.tabs.keys) && open.count == store.tabs.count, "a tab is in no list, or in two")
        var all = store.windows.map { line($0.id, $0.profileID, $0.panes, $0.focusedPane, $0.tabIDs, $0.privateTabIDs, $0.splits) }
        all += open.map { id in
            guard let t = store.tabs[id] else { return "tab \(tab(id)): not there" }
            return line(t) + (store.fallbackTabIDs.contains(id) ? ", fallback" : "") + (store.emptyHalfTabIDs.contains(id) ? ", empty half" : "")
        }
        all += lines(store.recentlyClosed) + [line(store.profiles)]
        func sorted(_ ids: Set<ProfileID>) -> String { "[" + ids.map(profile).sorted().joined(separator: " ") + "]" }
        let notices = store.unannouncedArchived.map { "\(profile($0.key)) \($0.value)" }.sorted().joined(separator: ", ")
        all.append("besides: tabs held \(store.tabs.count), archive revision \(store.archiveRevision), to announce [\(notices)], named \(sorted(store.namedProfileIDs)), deleted \(sorted(store.deletedProfileIDs))")
        return all
    }

    // MARK: Steps

    /// `work` answers with text; nil is written as null: the call answers nothing, or nothing came of it.
    func step(_ what: String, _ arguments: [(String, ContractValue)] = [], _ work: @MainActor () async -> String? = { nil }) async throws {
        let before = sent.recorded.count
        let answer = await work()
        try record(what, arguments, ("answer", ContractValue(answer)), since: before)
    }

    /// A launch and a relaunch start a new record; nothing is sent while a store is made.
    private func record(_ what: String, _ arguments: [(String, ContractValue)], _ answer: (String, ContractValue), since before: Int) throws {
        gone.formUnion(store.windows.flatMap { $0.tabIDs + $0.privateTabIDs })
        let after = try state(), new = Array(sent.recorded.dropFirst(before))
        let more: [ContractValue] = new.map { item in
            switch item {
            case .flush: "flush"
            case .change(.session(let s)): ["session": ContractValue(lines(s))]
            case .change(.archive(let tabs, let at)): ["archive": ContractValue(tabs.map(line)), "at": .string(seconds(at))]
            case .change(.unarchive(let ids)): .string("unarchive \(list(ids))")
            case .change(.deleteArchived(let ids)): .string("delete archived \(ids.map(list) ?? "all")")
            case .change(.pruneArchive(let date)): .string("prune archive before \(seconds(date))")
            case .change(.deleteProfile(let id)): .string("delete profile \(profile(id))")
            }
        }
        for case .change(.session(let s)) in new { saved = s }
        steps.append(.object([("do", .string(what))] + arguments + [answer, ("sent", .array(more)), ("after", ContractValue(after))]))
    }

    /// Every question a store answers, about each window, tab, profile and closed batch, and about one that is not there.
    func ask() async throws {
        let before = sent.recorded.count, nobody = id("nobody")
        let windows = store.windows.map(\.id) + [nobody], here = store.windows.flatMap { $0.tabIDs + $0.privateTabIDs }, profiles = store.profiles.map(\.id) + [nobody]
        func yes(_ holds: Bool) -> String { holds ? "yes" : "no" }
        func text(_ e: WindowEntry?) -> String {
            switch e {
            case nil: "-"
            case .tab(let id)?: tab(id)
            case .split(let s)?: self.text(s)
            }
        }
        var answers: [String] = []
        for w in windows {
            answers.append("window \(window(w)): there \(yes(store.window(w) != nil)), profile \(profile(store.profileID(of: w))), selected \(tab(store.selectedTabID(in: w)))")
            for hidden in [false, true] {
                let asked: [ProfileID?] = [nil] + (hidden ? [nobody] : profiles).map(Optional.init)
                for p in asked {
                    answers.append("in \(window(w)), \(hidden ? "private" : "regular"), \(p.map(profile) ?? "no profile"): tabs \(list(store.tabs(in: w, private: hidden, profile: p).map(\.id))), "
                        + "entries [\(store.entries(in: w, private: hidden, profile: p).map(text).joined(separator: " "))], "
                        + "lone fallback \(tab(store.loneFallback(in: w, private: hidden, profile: p))), tabs of the user \(store.userTabCount(in: w, private: hidden, profile: p))")
                }
            }
        }
        for t in here + [nobody] {
            answers.append("tab \(tab(t)): window \(store.windowID(of: t).map(window) ?? "-"), entry \(text(store.entry(of: t))), fallback \(yes(store.isFallback(t))), "
                + "close others keeps \(list(store.tabsKept(byCloseOthersOn: t))) and closes \(list(store.otherTabs(closedByCloseOthersOn: t))), "
                + "beside the one shown in " + windows.map { "\(window($0)) \(yes(store.canPairWithShown(t, in: $0)))" }.joined(separator: ", "))
        }
        // Tabs that a script opened and that are no more: nothing of them stays behind.
        answers.append("gone " + gone.subtracting(here).sorted { tab($0) < tab($1) }.map { "\(tab($0)) window \(store.windowID(of: $0).map(window) ?? "-") fallback \(yes(store.isFallback($0)))" }.joined(separator: ", "))
        for p in profiles {
            answers.append("profile \(profile(p)): name \(store.profile(p)?.name ?? "-"), last closed \(store.lastClosedBatch(in: p).map { batch($0.id) } ?? "-"), "
                + "has tabs in [" + (store.recentlyClosed.map(\.id) + [nobody]).filter { store.closedBatch($0, holds: p) }.map(batch).joined(separator: " ") + "]")
        }
        for name in ["Personal", " p\u{e9}rsonal ", "WORK", "Nobody", " \n"] {
            answers.append("name \"\(name)\": taken \(yes(store.isProfileNameTaken(name))), besides personal \(yes(store.isProfileNameTaken(name, besides: Profile.defaultID)))")
        }
        let visible = store.visibleTabIDs
        try Contract.require(visible.isSubset(of: here), "a tab on screen is in no list")
        answers.append("visible \(list(here.filter(visible.contains))), one more profile \(yes(store.canAddProfile))")
        try record("ask", [], ("answers", ContractValue(answers)), since: before)
    }

    private func hooks() {
        store.isTabInUse = { [unowned self] in inUse.contains($0) }
        store.isLoadWaiting = { [unowned self] in waiting.contains($0) }
        store.holdsContent = { [unowned self] in holding.contains($0) }
    }

    struct Saved {
        var name: String, url: String? = nil, title: String? = nil, profile = "personal", pinned = false, hidden = false, seen: UInt64 = 0, opener: String? = nil, picture: Int? = nil
    }
    struct SavedWindow {
        var name: String, tabs: [String], panes: [String?], focused = 0, profile = "personal", splits: [(String, [String], Int)] = []
    }
    struct SavedClosed {
        var tab: Saved, window: String, place: Int, after: String? = nil, pane: Int? = nil, focused = false, split: String? = nil, side: Int? = nil, splitFocused = false
    }

    private func entry(_ t: Saved) -> TabEntry {
        TabEntry(id: id(t.name), url: Self.url(t.url), title: t.title, openerID: t.opener.map(id), isPinned: t.pinned, isPrivate: t.hidden, profileID: id(t.profile),
                 createdAt: start - Double(t.seen), lastActiveAt: start - Double(t.seen), thumbnail: t.picture.map { TabThumbnail(fileName: "\(t.name).jpg", revision: $0) })
    }

    private func given(_ t: Saved) -> ContractValue {
        ["tab": .string(t.name), "url": ContractValue(t.url), "title": ContractValue(t.title), "profile": .string(t.profile), "pinned": .bool(t.pinned), "private": .bool(t.hidden),
         "seen_before": .int(t.seen), "opener": ContractValue(t.opener), "picture": number(t.picture)]
    }

    /// The store of a launch, from a saved session. `seen` and the time of a closed batch are in seconds before the start. `keeping` keeps the store until now as
    /// the early one.
    func launch(windows: [SavedWindow] = [], tabs: [Saved] = [], closed: [(String, UInt64, [SavedClosed])] = [], profiles: [(String, String)] = [], keeping: Bool = false) async throws {
        let session = TabSession(
            windows: windows.map { w in
                WindowSession(id: id(w.name), tabIDs: w.tabs.map(id), panes: w.panes.map { $0.map(id) }, focusedPane: w.focused, profileID: id(w.profile),
                              splits: w.splits.map { s in
                                  var split = TabSplit(id: id(s.0), tabs: s.1.map(id))
                                  split.focused = s.2
                                  return split
                              })
            },
            tabs: tabs.map(entry),
            recentlyClosed: closed.map { b in
                ClosedTabBatch(id: id(b.0), closedAt: start - Double(b.1), tabs: b.2.map { c in
                    ClosedTab(entry: entry(c.tab), windowID: id(c.window), index: c.place, previousTabID: c.after.map(id), pane: c.pane, wasFocused: c.focused,
                              splitID: c.split.map(id), splitSide: c.side, splitFocused: c.splitFocused)
                })
            },
            profiles: profiles.map { Profile(id: id($0.0), name: $0.1) }
        )
        let arguments: [(String, ContractValue)] = [
            ("windows", .array(windows.map { w in
                ["window": .string(w.name), "tabs": ContractValue(w.tabs), "panes": .array(w.panes.map { ContractValue($0) }), "focused": ContractValue(w.focused),
                 "profile": .string(w.profile), "splits": .array(w.splits.map { ["split": .string($0.0), "tabs": ContractValue($0.1), "focused": ContractValue($0.2)] })]
            })),
            ("tabs", .array(tabs.map(given))),
            ("closed", .array(closed.map { b in
                ["closed": .string(b.0), "closed_before": .int(b.1), "tabs": .array(b.2.map { c in
                    ["entry": given(c.tab), "window": .string(c.window), "place": ContractValue(c.place), "after": ContractValue(c.after), "pane": number(c.pane), "focused": .bool(c.focused),
                     "split": ContractValue(c.split), "side": number(c.side), "split_focused": .bool(c.splitFocused)]
                })]
            })),
            ("profiles", .array(profiles.map { ["profile": .string($0.0), "id": .string(id($0.0).uuidString.lowercased()), "name": .string($0.1)] })),
            ("keeps_early", .bool(keeping)),
        ]
        if keeping { early = store }
        begin(session)
        try record("launch", arguments, ("answer", .null), since: 0)
    }

    private func begin(_ session: TabSession) {
        (saved, sent, gone) = (session, Recorder(), [])
        store = TabStore(session: session, persistence: sent, now: { [clock] in clock.now })
        hooks()
    }

    /// The app ends and starts again with the last session that went to persistence, whatever the store holds by now.
    func relaunch() async throws {
        begin(saved)
        try record("relaunch", [], ("answer", .null), since: 0)
    }

    func adopt(from source: String, into w: String, homes: [(String, String)] = []) async throws {
        try Contract.require(early != nil, "no early store")
        try await step("adopt_private", [("early_window", .string(source)), ("window", .string(w)), ("homes", .array(homes.map { ["tab": .string($0.0), "window": .string($0.1)] }))]) {
            store.adoptPrivateTabs(of: id(source), from: early!, into: id(w), homes: Dictionary(uniqueKeysWithValues: homes.map { (id($0.0), id($0.1)) }))
            return nil
        }
    }

    func keepEmptyHalves() async throws {
        try Contract.require(early != nil, "no early store")
        try await step("keep_empty_halves") { store.keepEmptyHalves(of: early!); return nil }
    }

    func save() async throws { try await step("save") { store.save(); return nil } }
    func flush() async throws { try await step("flush") { await store.flush(); return nil } }

    func thumbnail(_ t: String, _ revision: Int?) async throws {
        try await step("set_thumbnail", [("tab", .string(t)), ("picture", number(revision))]) {
            store.setThumbnail(revision.map { TabThumbnail(fileName: "\(t).jpg", revision: $0) }, for: id(t)); return nil
        }
    }

    /// The split on screen. A split the store made has no name a script could know.
    func shown(_ w: String) -> String { store.window(id(w))?.shownSplit.map { split($0.id) } ?? "none" }

    func wait(_ seconds: UInt64) async throws { try await step("wait", [("seconds", .int(seconds))]) { clock.advance(Double(seconds)); return nil } }

    func engine(inUse a: [String] = [], waiting b: [String] = [], holding c: [String] = []) async throws {
        try await step("engine", [("in_use", ContractValue(a)), ("waiting", ContractValue(b)), ("holding", ContractValue(c))]) {
            (inUse, waiting, holding) = (Set(a.map(id)), Set(b.map(id)), Set(c.map(id)))
            return nil
        }
    }

    func open(_ t: String, url: String? = nil, title: String? = nil, in w: String? = nil, opener: String? = nil, background: Bool = false, private p: Bool = false, pane: Int? = nil, profile: String? = nil) async throws {
        try await step("open", [("tab", .string(t)), ("url", ContractValue(url)), ("title", ContractValue(title)), ("window", ContractValue(w)), ("opener", ContractValue(opener)), ("background", .bool(background)),
                                ("private", .bool(p)), ("pane", number(pane)), ("profile", ContractValue(profile))]) {
            tab(store.open(Self.url(url), title: title, in: w.map(id), opener: opener.map(id), inBackground: background, isPrivate: p, pane: pane, profile: profile.map(id), id: id(t)))
        }
    }

    func number(_ v: Int?) -> ContractValue { v.map { ContractValue($0) } ?? .null }

    func fallback(_ w: String, private p: Bool = false, profile: String? = nil) async throws {
        try await step("open_fallback", [("window", .string(w)), ("private", .bool(p)), ("profile", ContractValue(profile))]) { tab(store.openFallback(in: id(w), private: p, profile: profile.map(id))) }
    }

    func mark(_ what: String, _ t: String) async throws {
        try await step(what, [("tab", .string(t))]) {
            switch what {
            case "mark_fallback": store.markFallback(id(t))
            case "end_fallback": store.endFallback(id(t))
            case "forget_opener": store.forgetOpener(of: id(t))
            default: fatalError(what)
            }
            return nil
        }
    }

    func select(_ t: String, pane: Int? = nil, picking: Bool = false) async throws {
        try await step("select", [("tab", .string(t)), ("pane", number(pane)), ("picking_profile", .bool(picking))]) { store.select(id(t), pane: pane, pickingProfile: picking); return nil }
    }

    func close(_ ts: String...) async throws { try await close(ts) }
    func close(_ ts: [String]) async throws { try await step("close", [("tabs", ContractValue(ts))]) { if ts.count == 1 { store.close(id(ts[0])) } else { store.close(ts.map(id)) }; return nil } }

    func discard(_ t: String, refill: Bool = true) async throws {
        try await step("discard", [("tab", .string(t)), ("refill", .bool(refill))]) { store.discard(id(t), refillingPane: refill); return nil }
    }

    func closeAll(_ w: String, private p: Bool = false, profile: String? = nil) async throws {
        try await step("close_all", [("window", .string(w)), ("private", .bool(p)), ("profile", ContractValue(profile))]) {
            store.closeAllTabs(in: id(w), private: p, profile: profile.map(id)); return nil
        }
    }

    func closeOthers(_ t: String, confirmed: [String]? = nil) async throws {
        try await step("close_others", [("tab", .string(t)), ("confirmed", confirmed.map { ContractValue($0) } ?? .null)]) { list(store.closeOtherTabs(keeping: id(t), confirmed: confirmed?.map(id))) }
    }

    func move(_ t: String, to place: Int, among shown: [String]? = nil) async throws {
        try await step("move", [("tab", .string(t)), ("to", place < 0 ? .string("\(place)") : ContractValue(place)), ("among", shown.map { ContractValue($0) } ?? .null)]) {
            if let shown { store.move(id(t), to: place, among: shown.map(id)) } else { store.move(id(t), to: place) }
            return nil
        }
    }

    func pin(_ t: String, _ on: Bool = true) async throws { try await step("pin", [("tab", .string(t)), ("on", .bool(on))]) { store.setPinned(on, for: id(t)); return nil } }

    func page(_ t: String, url: String?, title: String? = nil) async throws {
        try await step("page", [("tab", .string(t)), ("url", ContractValue(url)), ("title", ContractValue(title))]) { store.updatePage(id(t), url: Self.url(url), title: title); return nil }
    }

    func splitWindow(_ w: String, showing t: String?) async throws {
        try await step("split", [("window", .string(w)), ("tab", ContractValue(t))]) { store.split(id(w), showing: t.map(id)); return nil }
    }

    func focusPane(_ pane: Int, _ w: String) async throws {
        try await step("focus_pane", [("pane", ContractValue(pane)), ("window", .string(w))]) { store.focusPane(pane, in: id(w)); return nil }
    }

    func closePane(_ pane: Int, _ w: String, touching: Bool = true) async throws {
        try await step("close_pane", [("pane", ContractValue(pane)), ("window", .string(w)), ("touching", .bool(touching))]) { store.closePane(pane, in: id(w), touching: touching); return nil }
    }

    func swapPanes(_ w: String) async throws { try await step("swap_panes", [("window", .string(w))]) { store.swapPanes(in: id(w)); return nil } }

    func onSplit(_ what: String, _ s: String, _ w: String) async throws {
        try await step(what, [("split", .string(s)), ("window", .string(w))]) {
            if what == "separate" { store.separate(id(s), in: id(w)) } else { store.swapSplit(id(s), in: id(w)) }
            return nil
        }
    }

    func moveSplit(_ s: String, _ w: String, to place: Int, among shown: [String]) async throws {
        try await step("move_split", [("split", .string(s)), ("window", .string(w)), ("to", ContractValue(place)), ("among", ContractValue(shown))]) {
            store.moveSplit(id(s), in: id(w), to: place, among: shown.map(id)); return nil
        }
    }

    func pair(_ s: String, _ l: String, _ r: String, focused: Int, _ w: String, show: Bool) async throws {
        try await step("pair", [("split", .string(s)), ("left", .string(l)), ("right", .string(r)), ("focused", ContractValue(focused)), ("window", .string(w)), ("show", .bool(show))]) {
            String(store.pair(id(l), id(r), focused: focused, in: id(w), show: show, id: id(s)))
        }
    }

    func onWindow(_ what: String, _ w: String, into other: String? = nil) async throws {
        try await step(what, [("window", .string(w))] + (other.map { [("into", .string($0))] } ?? [])) {
            switch what {
            case "add_window": return window(store.addWindow(id: id(w)))
            case "close_window": store.closeWindow(id(w))
            case "merge_window": store.mergeWindow(id(w), into: id(other!))
            default: fatalError(what)
            }
            return nil
        }
    }

    func reopenLast(profile: String? = nil, window w: String? = nil) async throws {
        try await step("reopen_last", [("profile", ContractValue(profile)), ("window", ContractValue(w))]) { list(store.reopenLastClosed(in: profile.map(id), window: w.map(id))) }
    }

    func reopen(_ c: String, fallbackWindow: String? = nil, profile: String? = nil, background: Bool = false) async throws {
        try await step("reopen", [("closed", .string(c)), ("fallback_window", ContractValue(fallbackWindow)), ("profile", ContractValue(profile)), ("background", .bool(background))]) {
            list(store.reopenClosed(id(c), fallbackWindow: fallbackWindow.map(id), profile: profile.map(id), inBackground: background))
        }
    }

    func clearClosed() async throws { try await step("clear_closed") { store.clearRecentlyClosed(); return nil } }

    func archive(_ after: ArchiveAfter, room: Int? = nil) async throws {
        try await step("archive_idle", [("idle_for", .string(after.rawValue)), ("room", number(room))]) { list(await store.archiveIdleTabs(after: after, room: room ?? .max)) }
    }

    func closeIdleEmpty(_ after: ArchiveAfter) async throws { try await step("close_idle_empty", [("idle_for", .string(after.rawValue))]) { list(store.closeIdleEmptyTabs(after: after)) } }

    func archiveNotice(_ p: String) async throws { try await step("take_archive_notice", [("profile", .string(p))]) { String(store.takeArchiveNotice(for: id(p))) } }

    func restoreArchived(_ t: String, url: String, title: String? = nil, picture: Int? = nil, profile: String = "personal", archivedAt: UInt64? = nil, in w: String? = nil, background: Bool = false) async throws {
        try await step("restore_archived", [("tab", .string(t)), ("url", .string(url)), ("title", ContractValue(title)), ("picture", number(picture)), ("profile", .string(profile)), ("archived_at", archivedAt.map { .int($0) } ?? .null),
                                            ("window", ContractValue(w)), ("background", .bool(background))]) {
            // What an archived tab may hold and its restored one may not: an opener and a pin.
            let entry = self.entry(Saved(name: t, url: url, title: title, profile: profile, pinned: true, seen: 50, opener: "t1", picture: picture))
            return store.restoreArchived(entry, archivedAt: archivedAt.map { start + Double($0) }, in: w.map(id), inBackground: background).map(tab)
        }
    }

    func archiveRows(_ what: String, _ ts: [String] = []) async throws {
        try await step(what, what == "delete_archived" ? [("tabs", ContractValue(ts))] : []) {
            switch what {
            case "delete_archived": store.deleteArchived(ts.map(id))
            case "prune_archive": store.pruneArchive()
            case "clear_archive": store.clearArchive()
            default: fatalError(what)
            }
            return nil
        }
    }

    func addProfile(_ text: String) async throws { try await step("add_profile", [("name", .string(text))]) { store.addProfile(named: text).map(profile) } }
    func renameProfile(_ p: String, _ text: String) async throws { try await step("rename_profile", [("profile", .string(p)), ("name", .string(text))]) { String(store.renameProfile(id(p), to: text)) } }
    func deleteProfile(_ p: String) async throws { try await step("delete_profile", [("profile", .string(p))]) { list(store.deleteProfile(id(p))) } }

    func remoteProfiles(_ remote: [(String, String)]) async throws {
        try await step("remote_profiles", [("profiles", .array(remote.map { ["profile": .string($0.0), "id": .string(id($0.0).uuidString.lowercased()), "name": .string($0.1)] }))]) {
            String(store.applyRemoteProfiles(remote.map { Profile(id: id($0.0), name: $0.1) }))
        }
    }

    func restorePrivate(_ ts: [Saved], _ w: String) async throws {
        try await step("restore_private", [("tabs", .array(ts.map(given))), ("window", .string(w))]) {
            store.restorePrivateTabs(ts.map(entry), in: id(w)); return nil
        }
    }
}
