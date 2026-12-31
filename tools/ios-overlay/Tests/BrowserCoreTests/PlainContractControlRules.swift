// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// contract/vectors/browser/control-rules.json: which control shows in which state (docs/state-rules.md of iOS).
@Suite struct PlainContractExportControlRules {
    /// One member of a state and the values it is tried with; the first one is its value in a new state.
    struct Field<S> {
        let name: String, values: [(String, (inout S) -> Void)]

        static func flag(_ name: String, _ path: WritableKeyPath<S, Bool>, _ first: S) -> Field {
            let on = first[keyPath: path]
            return Field(name: name, values: [on, !on].map { v in ("\(v)", { $0[keyPath: path] = v }) })
        }
        static func number(_ name: String, _ path: WritableKeyPath<S, Int>, _ values: [Int]) -> Field {
            Field(name: name, values: values.map { v in ("\(v)", { $0[keyPath: path] = v }) })
        }
        static func one<V>(_ name: String, _ path: WritableKeyPath<S, V>, _ values: [V]) -> Field {
            Field(name: name, values: values.map { v in ("\(v)", { $0[keyPath: path] = v }) })
        }
    }

    /// States as text: each base, each base with one member changed in every way, and some chosen by a fixed seed.
    private struct States<S> {
        let fields: [Field<S>], new: S
        private(set) var all: [String] = [], seen = Set<String>()

        init(_ new: S, _ fields: [Field<S>], bases: [String], random: Int) throws {
            (self.new, self.fields) = (new, fields)
            let members = Mirror(reflecting: new).children.compactMap(\.label)
            try Contract.require(members == fields.map(\.name), "other members than here: \(Set(members).symmetricDifference(fields.map(\.name)).sorted())")
            for base in bases {
                let picks = try read(base)
                add(picks)
                for (f, field) in fields.enumerated() {
                    for v in field.values.indices where v != picks[f] { var one = picks; one[f] = v; add(one) }
                }
            }
            var bits: UInt64 = 0x1F2E_3D4C_5B6A_7988
            func next(_ bound: Int) -> Int {      // SplitMix64
                bits &+= 0x9E37_79B9_7F4A_7C15
                var z = bits
                z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
                z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
                return Int((z ^ (z >> 31)) % UInt64(bound))
            }
            for _ in 0..<random {
                var one = try read(bases[next(bases.count)])
                for _ in 0..<(2 + next(8)) { let f = next(fields.count); one[f] = next(fields[f].values.count) }
                add(one)
            }
        }

        private func read(_ text: String) throws -> [Int] {
            var picks = fields.map { _ in 0 }
            for word in text.split(separator: " ") {
                let parts = word.split(separator: "=").map(String.init)
                guard let f = fields.firstIndex(where: { $0.name == parts[0] }), let v = fields[f].values.firstIndex(where: { $0.0 == (parts.count > 1 ? parts[1] : "true") }) else {
                    throw Contract.Failure("\(word) is no member with that value")
                }
                picks[f] = v
            }
            return picks
        }

        private mutating func add(_ picks: [Int]) {
            let text = zip(fields, picks).filter { $1 > 0 }.map { f, v in f.values[v].0 == "true" ? f.name : "\(f.name)=\(f.values[v].0)" }.joined(separator: " ")
            if seen.insert(text).inserted { all.append(text) }
        }

        func state(_ text: String) throws -> S {
            var s = new
            for (field, v) in zip(fields, try read(text)) { field.values[v].1(&s) }
            return s
        }

        /// The answers in the new state in full, and in every other state those that differ from them. Each answer has to be seen with two values.
        /// 'tables' has each answer for every combination of the members its rule reads in the source, itself or through another rule: so no input is left
        /// out. The cases show the same from the other side: whatever else is in the state, the answer is the one of the table.
        func answers<R>(but constant: Set<String>, _ asks: [Ask<R>], _ rules: (S) -> R, reads: [String: Set<String>]) throws -> ContractValue {
            let first = rules(new), before = asks.map { $0.answer(first) }
            var values = asks.map { _ in Set<String>() }, tables: [(String, ContractValue)] = [], inputs: [[Int]] = [], found: [[String]] = []
            for ask in asks {
                guard let names = reads[String(ask.name.split(separator: ".")[0])] else { throw Contract.Failure("\(ask.name): no rule in the source") }
                let mine = fields.indices.filter { names.contains(fields[$0].name) }, size = mine.reduce(1) { $0 * fields[$1].values.count }
                try Contract.require(mine.count == names.count && size <= 8000, "\(ask.name): \(size) combinations of \(names.sorted())")
                let answers = (0..<size).map { n in
                    var s = new, rest = n
                    for f in mine.reversed() { fields[f].values[rest % fields[f].values.count].1(&s); rest /= fields[f].values.count }
                    return ask.answer(rules(s))
                }
                let kinds = Set(answers).sorted(), signs = Array("0123456789abcdefghijklmnopqrstuvwxyz")
                try Contract.require(kinds.count <= signs.count, "\(ask.name): \(kinds.count) answers")
                tables.append((ask.name, ["inputs": .array(mine.map { .string(fields[$0].name) }), "answers": ContractValue(kinds), "table": .string(String(answers.map { signs[kinds.firstIndex(of: $0)!] }))]))
                inputs.append(mine)
                found.append(answers)
            }
            let cases: [(String, ContractValue)] = try all.map { text in
                let picks = try read(text), now = rules(try state(text))
                var other: [String] = []
                for (a, ask) in asks.enumerated() {
                    let value = ask.answer(now)
                    values[a].insert(value)
                    if value != before[a] { other.append("\(ask.name)=\(value)") }
                    try Contract.require(value == found[a][inputs[a].reduce(0) { $0 * fields[$1].values.count + picks[$1] }], "\(ask.name) reads more than its table has: \(text)")
                }
                return (text.isEmpty ? "new" : text, .string(other.joined(separator: " ")))
            }
            let same = Set(zip(asks, values).filter { $1.count < 2 }.map(\.0.name))
            try Contract.require(same == constant, "one value only: \(same.symmetricDifference(constant).sorted())")
            return ["members": .array(fields.map { .string("\($0.name): " + $0.values.map(\.0).joined(separator: ", ")) }),
                    "new": .object(zip(asks, before).map { ($0.name, .string($1)) }), "cases": .object(cases), "tables": .object(tables)]
        }
    }

    /// One answer of the rules, as text.
    struct Ask<R> { let name: String, answer: (R) -> String }

    @Test func write() throws {
        UserDefaults.standard.setVolatileDomain(["AppleLocale": "en_US", "AppleLanguages": ["en"]], forName: UserDefaults.argumentDomain)
        try Contract.require(String(localized: "\(1000)") == "1,000", "the numbers in the words are not those of en_US, but of \(Locale.current.identifier)")
        let flags = [false, true], shown: [ControlVisibility] = [.shown, .dimmed, .hidden]
        try Contract.write("browser/control-rules.json", [
            "_note": """
                ControlRules and GalleryRules of iOS. 'members' are the members of the state and the values tried, its value in a new state first. A case \
                is a state, the members that are not as in a new one (a name alone is true), and the answers that are not as in 'new', where all of \
                them are. So compare all answers in each case. An answer with a word behind the point is the function's with that argument; siteComments \
                has a host key there, or none. 'tables' has each answer for all combinations of the members its rule reads: the first of 'inputs' changes \
                slowest, the last one at every step, each through its values as in 'members', and each sign of 'table' is the place of the answer in 'answers' (0-9, \
                then a-z). The other parts are lists of calls. Lengths are points, as text. Words are the English of the source for a phone set to en_US, before the \
                plural forms of contract/generated/strings.json.
                """,
            "chrome": try chrome(), "gallery": try gallery(),
            "forward_held": .array(shown.flatMap { rule in flags.flatMap { placed in flags.map { finger in
                ["rule": .string("\(rule)"), "is_placed": .bool(placed), "finger_on_bar": .bool(finger),
                 "shows": .string("\(ControlRules.forwardHeld(rule, isPlaced: placed, fingerOnBar: finger))")]
            } } }),
            "opens_saved_copy": .array(savedCopy()),
            "close_others_asks": .array((0...12).map { ["count": ContractValue($0), "asks": .bool(CloseOthersWording.asks(count: $0))] }),
            "unread": .array([-3, 0, 1, 9, 10, 99, 100, 1000].map { n in
                let u = MessagesUnread(n)
                return ["given": .string("\(n)"), "count": ContractValue(u.count), "badge": ContractValue(u.badge), "dot": .bool(u.showsDot), "spoken": ContractValue(u.spoken), "spoken_on_more": ContractValue(u.spokenOnMore)]
            }),
            "visibility": .array(shown.map { v in
                ["rule": .string("\(v)"), "is_visible": .bool(v.isVisible), "is_enabled": .bool(v.isEnabled), "or_dims": .string("\(v.dimmingInsteadOfHiding(true))"), "or_dims_not": .string("\(v.dimmingInsteadOfHiding(false))")]
            }),
            "wording": .array([0, 1, 2, 3, 1000].flatMap { n in flags.map { hidden in
                ["count": ContractValue(n), "private": .bool(hidden), "close_all": .string(CloseAllWording.title(count: n, isPrivate: hidden)), "close_others": .string(CloseOthersWording.title(count: n, isPrivate: hidden)),
                 "reopen": .string(CloseOthersWording.reopen(count: n))]
            } }),
            "gallery_list_to_open": .array([nil, false, true].flatMap { (screen: Bool?) in [0, 1].flatMap { regular in [0, 1].map { hidden in
                ["screen_tab_is_private": screen.map { .bool($0) } ?? .null, "regular": ContractValue(regular), "private": ContractValue(hidden),
                 "opens_private": GalleryRules.listToOpen(screenTabIsPrivate: screen, regularCount: regular, privateCount: hidden).map { .bool($0) } ?? .null]
            } } }),
            "gallery_after_last_card": .array(flags.flatMap { open in [0, 1].map { other in
                ["screen_tab_still_open": .bool(open), "other_list": ContractValue(other), "then": .string("\(GalleryRules.afterLastCard(screenTabStillOpen: open, otherListCount: other))")]
            } }),
            "intro_unfold_row": .array((0..<32).map { n in
                let f = (0..<5).map { n >> $0 & 1 == 1 }
                return ["is_phone": .bool(f[0]), "has_hinge": .bool(f[1]), "has_vertical_bar_edge": .bool(f[2]), "width_regular": .bool(f[3]), "height_regular": .bool(f[4]),
                        "shows": .bool(IntroRules.showsUnfoldRow(isPhone: f[0], hasHinge: f[1], hasVerticalBarEdge: f[2], widthRegular: f[3], heightRegular: f[4]))]
            }),
            "intro_columns": .array(columns()),
        ])
    }

    private func chrome() throws -> ContractValue {
        typealias F = Field<ChromeState>
        let new = ChromeState()
        func flag(_ name: String, _ path: WritableKeyPath<ChromeState, Bool>) -> F { .flag(name, path, new) }
        let fields: [F] = [
            flag("hasTab", \.hasTab), flag("isFallback", \.isFallback), flag("hasPage", \.hasPage),
            .one("condition", \.condition, [.loaded, .loading, .failed, .crashed, .awaitingResubmit]), flag("isPrivate", \.isPrivate), flag("canGoBack", \.canGoBack),
            flag("canGoForward", \.canGoForward), flag("isReaderOpen", \.isReaderOpen), flag("isFindOpen", \.isFindOpen), flag("isEditing", \.isEditing),
            flag("hasDownloads", \.hasDownloads), flag("hasQuery", \.hasQuery), flag("showsFocusRows", \.showsFocusRows), .number("others", \.others, [0, 1, 2]),
            .number("listCount", \.listCount, [0, 1, 2, 3]), .number("closableInList", \.closableInList, [0, 1, 2, 3]), .number("closableOthers", \.closableOthers, [0, 1, 2]),
            flag("hasPrevious", \.hasPrevious), flag("hasNext", \.hasNext), flag("isSwitchingTabs", \.isSwitchingTabs), flag("hasClosed", \.hasClosed),
            flag("hasArchived", \.hasArchived), flag("offersImport", \.offersImport), flag("usesVerticalBar", \.usesVerticalBar), flag("usesTopBar", \.usesTopBar),
            flag("isWebPage", \.isWebPage), flag("isPostFrame", \.isPostFrame), flag("isReaderAvailable", \.isReaderAvailable), flag("isPDF", \.isPDF),
            .one("darkPages", \.darkPages, [.none, .available, .converted, .off]), .one("pageAppearance", \.pageAppearance, [.off, .light, .dark]),
            flag("pageAppearanceIsOwn", \.pageAppearanceIsOwn), flag("isForeignLanguage", \.isForeignLanguage), flag("isUnreadLanguage", \.isUnreadLanguage),
            flag("isSummaryLanguage", \.isSummaryLanguage), flag("isTranslated", \.isTranslated), flag("isCookieBannersOff", \.isCookieBannersOff),
            .number("hiddenItemCount", \.hiddenItemCount, [0, 1, 2]), flag("isHidingItems", \.isHidingItems), flag("offersMessages", \.offersMessages),
            flag("isMessagesInPane", \.isMessagesInPane), flag("isNarrowWindow", \.isNarrowWindow), flag("isMessagesSurfaceOpen", \.isMessagesSurfaceOpen),
            flag("hasCommentThread", \.hasCommentThread), flag("isRecordable", \.isRecordable), flag("canSplit", \.canSplit), flag("isSplit", \.isSplit),
            flag("canShowSidePane", \.canShowSidePane), flag("isSidePaneOpen", \.isSidePaneOpen), flag("sideTabs", \.sideTabs), flag("usesAssistiveTech", \.usesAssistiveTech),
            flag("isAIAvailable", \.isAIAvailable), flag("queryIsSearch", \.queryIsSearch),
        ]
        let page = "hasTab hasPage isWebPage isRecordable listCount=1"
        // Everything that can be offered on a page, so that taking one thing away shows what depends on it.
        let rich = "hasTab hasPage isWebPage isRecordable canGoBack canGoForward isReaderAvailable isForeignLanguage hiddenItemCount=1 offersMessages hasCommentThread isAIAvailable "
            + "others=2 listCount=2 closableInList=2 closableOthers=1 hasPrevious hasNext hasClosed hasArchived hasDownloads"
        let states = try States(new, fields, bases: [
            "", "hasTab", "hasTab isFallback listCount=1", "hasTab isFallback listCount=2 others=1", "hasTab isEditing hasQuery queryIsSearch isAIAvailable",
            "hasClosed hasArchived offersImport", page, page + " condition=loading", page + " condition=failed", page + " condition=crashed", page + " condition=awaitingResubmit",
            page + " isPrivate", page + " isEditing", page + " isHidingItems", page + " isPostFrame", rich, rich + " condition=loading", rich + " isReaderOpen",
            rich + " isReaderOpen condition=failed", rich + " isPDF", rich + " isPrivate", rich + " isTranslated pageAppearance=dark", rich + " pageAppearanceIsOwn", rich + " isNarrowWindow",
            rich + " usesVerticalBar canSplit canShowSidePane", rich + " usesVerticalBar canSplit isSplit isMessagesSurfaceOpen", rich + " usesTopBar canSplit canShowSidePane",
            rich + " usesTopBar sideTabs canShowSidePane isSidePaneOpen isMessagesInPane", "usesTopBar", "usesTopBar sideTabs hasTab", "usesVerticalBar hasTab",
        ], random: 300)
        let files = ["ControlRules", "ControlRules+Messages", "ControlRules+Packages", "Listen/ControlRules+Listen", "SiteComments/ControlRules+SiteComments"]
        let reads = try reads("ControlRules", in: files, state: fields.map(\.name))
        let here = Set(Self.chromeAsks.map { String($0.name.split(separator: ".")[0]) })
        try Contract.require(reads.count > 70 && Set(reads.keys) == here, "not asked for, or not there: \(Set(reads.keys).symmetricDifference(here).sorted())")
        return try states.answers(but: ["menuNewTab", "menuNewPrivateTab", "pillMessages.unread", "moreShowsUnread.unread", "pillMessages.none", "moreShowsUnread.none", "pillListen.off", "pillPackage.hidden",
                                        "siteComments.none", "resting.dimmed", "resting.hidden"], Self.chromeAsks, ControlRules.init, reads: reads)
    }

    /// The members of the state that each public answer in the source reads, itself or through the other rules it uses.
    private func reads(_ rules: String, in files: [String], state: [String], file: String = #filePath) throws -> [String: Set<String>] {
        let folder = URL(fileURLWithPath: file).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("Sources/BrowserCore")
        var bodies: [String: String] = [:], isPublic = Set<String>()
        for path in files {
            var isRules = false, name: String?
            for line in try String(contentsOf: folder.appendingPathComponent(path + ".swift"), encoding: .utf8).components(separatedBy: "\n") {
                if !line.hasPrefix(" "), line.contains("{") { (isRules, name) = (line.hasPrefix("public struct \(rules)") || line.hasPrefix("extension \(rules)"), nil) }
                guard isRules else { continue }
                if let match = line.firstMatch(of: #/^    (public )?(?:private )?(static )?(?:var|func) (\w+)/#) {
                    name = match.2 == nil ? String(match.3) : nil
                    if let name, match.1 != nil { isPublic.insert(name) }
                }
                if let name { bodies[name, default: ""] += line.components(separatedBy: "//")[0] + "\n" }
            }
        }
        var reads: [String: Set<String>] = [:], uses: [String: Set<String>] = [:]
        for (name, body) in bodies {
            var before = "", word = ""      // the word before a point, and this one
            for c in body + " " {
                if c.isLetter || c.isNumber || c == "_" { word.append(c); continue }
                if !word.isEmpty {
                    if before == "state." { reads[name, default: []].insert(word) } else if !before.hasSuffix("."), word != name, bodies[word] != nil { uses[name, default: []].insert(word) }
                    before = word
                }
                before = c == "." ? before + "." : ""
                word = ""
            }
        }
        for _ in bodies { for (name, others) in uses { for other in others { reads[name, default: []].formUnion(reads[other] ?? []) } } }
        try Contract.require(reads.values.allSatisfy { $0.isSubset(of: state) }, "a member that the state does not have: \(reads.values.reduce(into: Set()) { $0.formUnion($1) }.subtracting(state))")
        return Dictionary(uniqueKeysWithValues: isPublic.map { ($0, reads[$0] ?? []) })
    }

    private static var chromeAsks: [Ask<ControlRules>] {
        var all: [Ask<ControlRules>] = []
        func ask(_ name: String, _ answer: @escaping (ControlRules) -> Any) { all.append(Ask(name: name) { "\(answer($0))" }) }
        let unread = MessagesUnread(3)
        ask("isStart") { $0.isStart }; ask("barShown") { $0.barShown }; ask("barBesidePill") { $0.barBesidePill }; ask("usesPhoneBar") { $0.usesPhoneBar }
        ask("chromeMayHide") { $0.chromeMayHide }; ask("back") { $0.back }; ask("narrowPhoneBar") { $0.narrowPhoneBar }; ask("forward") { $0.forward }
        ask("forwardInPhoneBar") { $0.forwardInPhoneBar }; ask("newTab") { $0.newTab }; ask("standsForNoTab") { $0.standsForNoTab }
        ask("usesSkinnyBar") { $0.usesSkinnyBar }; ask("more") { $0.more }; ask("tabsSlot") { $0.tabsSlot }; ask("opensGallery") { $0.opensGallery }
        ask("tabsSlotIsGrabber") { $0.tabsSlotIsGrabber }; ask("tabsButton") { $0.tabsButton }; ask("barGrabber") { $0.barGrabber }
        ask("galleryHasCards") { $0.galleryHasCards }; ask("swipeUpOpensGallery") { $0.swipeUpOpensGallery }; ask("acceptsBarGestures") { $0.acceptsBarGestures }
        ask("barSwipeSwitchesTabs") { $0.barSwipeSwitchesTabs }; ask("offersNewTabCard") { $0.offersNewTabCard }; ask("pullToRefresh") { $0.pullToRefresh }
        ask("pillReload") { $0.pillReload }; ask("reloadFromOrigin") { $0.reloadFromOrigin }; ask("menuNewTab") { $0.menuNewTab }
        ask("menuNewPrivateTab") { $0.menuNewPrivateTab }; ask("menuPreviousTab") { $0.menuPreviousTab }; ask("menuNextTab") { $0.menuNextTab }
        ask("menuShowAllTabs") { $0.menuShowAllTabs }; ask("offersTabUndo") { $0.offersTabUndo }; ask("menuReopenClosedTab") { $0.menuReopenClosedTab }
        ask("menuArchivedTabs") { $0.menuArchivedTabs }; ask("menuCloseTab") { $0.menuCloseTab }; ask("menuCloseAllPrivateTabs") { $0.menuCloseAllPrivateTabs }
        ask("menuCloseAllTabs") { $0.menuCloseAllTabs }; ask("menuCloseOtherTabs") { $0.menuCloseOtherTabs }; ask("reload") { $0.reload }
        ask("findOnPage") { $0.findOnPage }; ask("reader") { $0.reader }; ask("savePDF") { $0.savePDF }; ask("shareAndCopy") { $0.shareAndCopy }
        ask("zoom") { $0.zoom }; ask("desktopSite") { $0.desktopSite }; ask("blockingToggle") { $0.blockingToggle }
        ask("pageAppearanceMenu") { $0.pageAppearanceMenu }
        ask("pageAppearanceIndicator") { if case .shown(let look) = $0.pageAppearanceIndicator { look } else { "hidden" } }; ask("translate") { $0.translate }
        ask("print") { $0.print }; ask("saveAsPDF") { $0.saveAsPDF }; ask("fullPage") { $0.fullPage }; ask("hideItems") { $0.hideItems }
        ask("showHiddenItems") { $0.showHiddenItems }; ask("cookieBanners") { $0.cookieBanners }; ask("favorite") { $0.favorite }; ask("readLater") { $0.readLater }
        ask("summarizePage") { $0.summarizePage }; ask("downloads") { $0.downloads }; ask("openInOtherPane") { $0.openInOtherPane }; ask("paneItems") { $0.paneItems }
        ask("sidePane") { $0.sidePane }; ask("historyInSidePane") { $0.historyInSidePane }; ask("findInSidePane") { $0.findInSidePane }
        ask("moreNewTabOpensPrivate") { $0.moreNewTabOpensPrivate }; ask("moreNewTab") { $0.moreNewTab }; ask("moreShowAllTabs") { $0.moreShowAllTabs }
        ask("browseForMe") { $0.browseForMe }; ask("startScreenRecedes") { $0.startScreenRecedes }
        ask("startShortcuts") { $0.startShortcuts.isEmpty ? "none" : $0.startShortcuts.map { "\($0)" }.joined(separator: "+") }
        ask("messagesInSidePane") { $0.messagesInSidePane }; ask("sendInPlain") { $0.sendInPlain }; ask("pillMessages.unread") { $0.pillMessages(unread) }
        ask("moreShowsUnread.unread") { $0.moreShowsUnread(unread) }; ask("pillMessages.none") { $0.pillMessages(.none) }
        ask("moreShowsUnread.none") { $0.moreShowsUnread(.none) }; ask("messagesButton") { $0.messagesButton }
        ask("messagesButtonSelected") { $0.messagesButtonSelected }; ask("barRestsForMessages") { $0.barRestsForMessages }
        ask("resting.shown") { $0.resting(.shown) }; ask("resting.dimmed") { $0.resting(.dimmed) }; ask("resting.hidden") { $0.resting(.hidden) }
        ask("listenToPage") { $0.listenToPage }; ask("pillListen.off") { $0.pillListen(.off) }; ask("pillListen.playing") { $0.pillListen(.playing) }
        ask("pillListen.paused") { $0.pillListen(.paused) }; ask("pillPackage.hidden") { $0.pillPackage(.hidden) }
        ask("pillPackage.unsaved") { $0.pillPackage(.unsaved) }; ask("pillPackage.saved") { $0.pillPackage(.saved) }
        ask("siteComments.key") { $0.siteComments(hostKey: "example.com") }; ask("siteComments.none") { $0.siteComments(hostKey: nil) }
        ask("pillComments") { $0.pillComments }
        return all
    }

    private func gallery() throws -> ContractValue {
        typealias F = Field<GalleryState>
        let new = GalleryState()
        func flag(_ name: String, _ path: WritableKeyPath<GalleryState, Bool>) -> F { .flag(name, path, new) }
        let states = try States(new, [
            .number("listCount", \.listCount, [0, 1, 2, 3]), .number("closableCount", \.closableCount, [0, 1, 2, 3]), flag("isPrivateList", \.isPrivateList),
            flag("selectionInList", \.selectionInList), flag("hasClosed", \.hasClosed), flag("hasArchived", \.hasArchived), .number("profileCount", \.profileCount, [0, 1, 2, 3]),
            flag("canSearch", \.canSearch), flag("hasOtherDevices", \.hasOtherDevices),
        ], bases: ["", "listCount=1 closableCount=1 selectionInList profileCount=1", "listCount=2 closableCount=2 hasClosed hasArchived profileCount=2 canSearch hasOtherDevices",
                   "listCount=2 closableCount=1 isPrivateList hasClosed hasArchived profileCount=1 canSearch hasOtherDevices"], random: 120)
        var all: [Ask<GalleryRules>] = []
        func ask(_ name: String, _ answer: @escaping (GalleryRules) -> Bool) { all.append(Ask(name: name) { "\(answer($0))" }) }
        ask("newTabButton") { $0.newTabButton }
        ask("done") { $0.done }
        ask("reopenClosedTab") { $0.reopenClosedTab }
        ask("archivedTabs") { $0.archivedTabs }
        ask("closeAllTabs") { $0.closeAllTabs }
        ask("profileSwitcher") { $0.profileSwitcher }
        ask("newProfile") { $0.newProfile }
        ask("searchTabs") { $0.searchTabs }
        ask("otherDevices") { $0.otherDevices }
        ask("more") { $0.more }
        ask("reopenToastAfterClose.page") { $0.reopenToastAfterClose(cardHasPage: true) }
        ask("reopenToastAfterClose.empty") { $0.reopenToastAfterClose(cardHasPage: false) }
        return try states.answers(but: ["reopenToastAfterClose.empty"], all, GalleryRules.init, reads: try reads("GalleryRules", in: ["ControlRules"], state: states.fields.map(\.name)))
    }

    private func savedCopy() -> [ContractValue] {
        let codes: [(String, Int)] = [
            ("not connected", NSURLErrorNotConnectedToInternet), ("connection lost", NSURLErrorNetworkConnectionLost), ("data not allowed", NSURLErrorDataNotAllowed),
            ("cannot find host", NSURLErrorCannotFindHost), ("DNS lookup failed", NSURLErrorDNSLookupFailed), ("timed out", NSURLErrorTimedOut), ("cannot connect", NSURLErrorCannotConnectToHost),
            ("roaming off", NSURLErrorInternationalRoamingOff), ("call is active", NSURLErrorCallIsActive), ("cancelled", NSURLErrorCancelled), ("bad address", NSURLErrorBadURL),
            ("secure connection failed", NSURLErrorSecureConnectionFailed), ("certificate not trusted", NSURLErrorServerCertificateUntrusted), ("bad server answer", NSURLErrorBadServerResponse),
            ("too many redirects", NSURLErrorHTTPTooManyRedirects),
        ]
        return codes.map { ["error": .string($0.0), "ios_code": .string("\($0.1)"), "opens": .bool(ControlRules.opensSavedCopy(errorDomain: NSURLErrorDomain, code: $0.1))] }
            + [["error": "another domain", "ios_code": .string("\(NSURLErrorTimedOut)"), "opens": .bool(ControlRules.opensSavedCopy(errorDomain: "Other", code: NSURLErrorTimedOut))]]
    }

    private func columns() -> [ContractValue] {
        let minimum = FixedChoices.splitMinimumPaneWidth
        typealias Case = (safe: ClosedRange<Double>, regular: (Bool, Bool), large: Bool, height: Double, fold: ClosedRange<Double>?, active: Bool)
        let cases: [Case] = [
            (0...1024, (true, true), false, 700, nil, false), (0...1024, (false, true), false, 700, nil, false), (0...1024, (true, false), false, 700, nil, false),
            (0...1024, (true, true), true, 700, nil, false), (0...(2 * minimum), (true, true), false, 0, nil, false), (0...(2 * minimum - 1), (true, true), false, 0, nil, false),
            (0...800, (true, true), false, 800, nil, false), (0...800, (true, true), false, 799, nil, false), (60...1300, (true, true), false, 700, nil, false),
            (0...900, (true, true), false, 600, 450...450, false), (0...900, (true, true), false, 600, 440...470, true), (0...900, (true, true), false, 600, 440...470, false),
            (0...900, (true, true), false, 600, 100...130, false), (0...900, (true, true), false, 600, 100...130, true), (20...880, (true, true), false, 600, 380...380, true),
        ]
        func range(_ r: ClosedRange<Double>?) -> ContractValue { r.map { .string("\($0.lowerBound)...\($0.upperBound)") } ?? .null }
        return cases.map { c in
            let found = IntroRules.columns(safe: c.safe, widthRegular: c.regular.0, heightRegular: c.regular.1, accessibilityText: c.large, safeHeight: c.height, fold: c.fold, foldActive: c.active)
            return ["safe": range(c.safe), "width_regular": .bool(c.regular.0), "height_regular": .bool(c.regular.1), "accessibility_text": .bool(c.large), "safe_height": .string("\(c.height)"),
                    "fold": range(c.fold), "fold_active": .bool(c.active), "words": range(found?.words), "picture": range(found?.picture)]
        }
    }
}
