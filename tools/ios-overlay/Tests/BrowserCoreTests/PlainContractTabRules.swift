// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// contract/vectors/browser/tab-rules.json: scripts of calls on iOS's TabStore, with the whole store after each call.
@MainActor @Suite struct PlainContractExportTabRules {
    @Test func write() async throws {
        let script = Scripts()
        try await written(script)
        try await corners(script)
        try await seenByNoWalk(script)
        for seed in 1...32 {
            try await script("walk \(seed)") { try await Walk($0, seed: UInt64(seed)).run() }
        }
        for seed in 1...12 {
            try await script("batches \(seed)") { try await Walk($0, seed: UInt64(1000 + seed)).batches() }
        }
        try Contract.write("browser/tab-rules.json", [
            "_note": """
                Each script starts with 'launch' (the saved session it starts from) and makes one call per step; docs/development.md has every call, what it is \
                given and how its text is made. 'after' is the whole store as text: print yours the same way and compare. 'sent' is all that went to \
                persistence, each session whole. 'ask' puts every question to the store. Names stand for ids. The walks are chosen by a fixed seed, and every step \
                is written out.
                """,
            "scripts": .array(script.all),
        ])
    }

    /// One script for each break that only a lucky walk had shown (docs/reviews/overlay-r3-codex.md): these stay when the walks change.
    private func seenByNoWalk(_ script: Scripts) async throws {
        let one: [TabScript.SavedWindow] = [.init(name: "w1", tabs: [], panes: [nil])]
        try await script("a child opens in the window of its opener") { s in
            try await s.launch(windows: one); try await s.open("t1", url: "a"); try await s.onWindow("add_window", "w2")
            try await s.open("t2", url: "b", in: "w2"); try await s.open("t3", url: "c", opener: "t2"); try await s.open("t4", url: "d", opener: "t2", background: true)
            try await s.open("t5", url: "e", opener: "nobody"); try await s.ask()
        }
        try await script("a saved tab on screen brings its own pair, not the first") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3", "t4"], panes: ["t4"], splits: [("q1", ["t1", "t2"], 1), ("q2", ["t3", "t4"], 0)])],
                               tabs: (1...4).map { .init(name: "t\($0)", url: "a\($0)") })
            try await s.ask(); try await s.select("t1")
        }
        try await script("a tab chosen for the other pane trades places") { s in
            try await s.launch(windows: one); try await s.open("t1", url: "a"); try await s.open("t2", url: "b"); try await s.pair("q1", "t1", "t2", focused: 0, "w1", show: true)
            try await s.wait(5); try await s.select("t1", pane: 1); try await s.wait(5); try await s.select("t2", pane: 1); try await s.ask()
        }
        try await script("a pane that is traded takes no third tab") { s in
            try await s.launch(windows: one); try await s.open("t1", url: "a"); try await s.open("t2", url: "b"); try await s.open("t3", url: "c")
            try await s.pair("q1", "t1", "t2", focused: 1, "w1", show: true); try await s.select("t2", pane: 0); try await s.ask()
        }
        try await script("a tab chosen for the pane beside an empty half") { s in
            try await s.launch(windows: one); try await s.open("t1", url: "a"); try await s.open("t3", url: "c"); try await s.select("t1")
            try await s.splitWindow("w1", showing: nil); try await s.select("t3", pane: 0); try await s.ask()
        }
        try await script("a fallback that ends on screen stays") { s in
            try await s.launch(windows: one); try await s.open("t1", url: "a"); try await s.open("t2"); try await s.splitWindow("w1", showing: "t1")
            try await s.mark("mark_fallback", "t2"); try await s.select("t1"); try await s.ask()
        }
    }

    /// Cases that a break of the pinned rules showed to be missing (scripts/ios-overlay.sh mutants).
    private func corners(_ script: Scripts) async throws {
        let one: [TabScript.SavedWindow] = [.init(name: "w1", tabs: [], panes: [nil])]
        let profiles = [("personal", "Personal"), ("p1", "Work"), ("p2", "Travel")]
        /// Pages t1, t2 and so on in w1, the last on screen.
        func pages(_ s: TabScript, _ count: Int) async throws { for n in 1...count { try await s.open("t\(n)", url: "a\(n)"); try await s.wait(3) } }

        try await script("a child is never put into a split") { s in
            try await s.launch(windows: one); try await pages(s, 4)
            try await s.pair("q1", "t2", "t3", focused: 0, "w1", show: false); try await s.open("t5", url: "e", opener: "t1", background: true); try await s.close("t5")
            try await s.onSplit("separate", "q1", "w1"); try await s.close("t2"); try await s.open("t6", url: "f", opener: "t1", background: true)
            try await s.pair("q2", "t6", "t3", focused: 0, "w1", show: false); try await s.open("t7", url: "g", opener: "t1", background: true); try await s.open("t8", url: "h", opener: "t3", background: true)
        }
        try await script("the start page stays") { s in
            try await s.launch(windows: one); try await pages(s, 3)
            try await s.open("t4", url: "d", private: true); try await s.closeAll("w1", private: true); try await s.closeOthers("t1"); try await s.reopenLast()
            try await s.pin("t2"); try await s.pair("q1", "t2", "t3", focused: 1, "w1", show: true); try await s.closeOthers("t1"); try await s.reopenLast()
            try await s.closeAll("w1"); try await s.move("t2", to: -1, among: ["t1", "t3", "t2"]); try await s.reopenLast(); try await s.move("t3", to: -1, among: ["t2", "t1", "t3"])
        }
        try await script("a deleted profile and other windows") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3"], panes: ["t3"], profile: "p1"), .init(name: "w2", tabs: ["t4", "t5"], panes: [nil]), .init(name: "w3", tabs: ["t6"], panes: ["t6"], profile: "p2")],
                               tabs: [.init(name: "t1", url: "a", seen: 5), .init(name: "t2", url: "b", seen: 4), .init(name: "t3", url: "c", profile: "p1"), .init(name: "t4", url: "d"), .init(name: "t5", url: "e", profile: "p1"),
                                      .init(name: "t6", url: "f", profile: "p2")], profiles: profiles)
            // Two start pages side by side, then a tab in one of them.
            try await s.closeAll("w1"); try await s.splitWindow("w1", showing: nil); try await s.open("t7", url: "g", background: true, profile: "personal"); try await s.open("t8", url: "h", background: true, profile: "personal")
            try await s.select("t3", picking: true); try await s.open("t9", url: "i", profile: "p1"); try await s.ask(); try await s.deleteProfile("p1"); try await s.ask()
        }
        try await script("a saved session that holds private tabs") { s in
            // iOS writes none; one that is there all the same (a damaged file, another version) never comes back: not in a list, a pane, a split or as an opener.
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "x1", "t2", "x2", "t3", "t4"], panes: ["t2", "x2"], focused: 1, splits: [("q1", ["t2", "x2"], 1), ("q2", ["t3", "t4"], 0)]),
                                         .init(name: "w2", tabs: ["x3", "t5"], panes: ["x3"]), .init(name: "w3", tabs: ["x4"], panes: ["x4"], profile: "p1"), .init(name: "w4", tabs: ["x5", "x6", "t6"], panes: ["x5", "x6"], splits: [("q3", ["x5", "x6"], 0)])],
                               tabs: [.init(name: "t1", url: "a", opener: "x1"), .init(name: "x1", url: "xa", hidden: true, opener: "t1"), .init(name: "t2", url: "b"), .init(name: "x2", url: "xb", hidden: true), .init(name: "t3", url: "c", opener: "t1"), .init(name: "t4", url: "d"),
                                      .init(name: "x3", url: "xc", hidden: true), .init(name: "t5", url: "e", opener: "x3"), .init(name: "x4", url: "xd", profile: "p1", hidden: true), .init(name: "x5", url: "xe", pinned: true, hidden: true), .init(name: "x6", hidden: true), .init(name: "t6", url: "f"),
                                      .init(name: "x7", url: "xf", hidden: true), .init(name: "t7", url: "g", opener: "x7")],
                               closed: [("old1", 5, [.init(tab: .init(name: "x8", url: "xg", hidden: true), window: "w1", place: 1)]), ("old2", 4, [.init(tab: .init(name: "t8", url: "h", opener: "x1"), window: "w1", place: 0, after: "x1"), .init(tab: .init(name: "x9", url: "xh", hidden: true), window: "w1", place: 1)])], profiles: profiles)
            try await s.ask(); try await s.select("t1"); try await s.open("t9", url: "i", opener: "x1", background: true); try await s.close("t1"); try await s.close("t5"); try await s.reopenLast(); try await s.reopenLast(); try await s.reopenLast(); try await s.ask()
            // The ids are free again, and what is saved now holds none of them.
            try await s.open("x1", url: "j"); try await s.restorePrivate([.init(name: "x2", url: "xb", hidden: true, opener: "x1")], "w1"); try await s.relaunch(); try await s.ask()
        }
        try await script("names that clash from the start") { s in
            // The numbers go by the ids, not by the order of the list, and Personal's name is taken too.
            let sorted = ["p3", "p4", "p5"].sorted { s.id($0).uuidString < s.id($1).uuidString }, two = [sorted[1], sorted[2], sorted[0]]
            try await s.launch(windows: one, profiles: [("personal", "Personal")] + two.map { ($0, "Work") } + [("p2", "personal")])
            try await s.remoteProfiles([]); try await s.remoteProfiles([]); try await s.remoteProfiles([(two[0], "Tours")]); try await s.remoteProfiles([(two[1], "Tours"), (two[0], "Tours")])
        }
        try await script("private tabs of another profile") { s in
            // A private tab moves no window to its profile, and pairs with one of any profile.
            try await s.launch(windows: one, profiles: profiles)
            try await s.open("t1", url: "a"); try await s.open("t2", url: "b", private: true, profile: "p1"); try await s.open("t3", url: "c", private: true, profile: "p2"); try await s.open("t4", url: "d", private: true); try await s.wait(3)
            try await s.select("t2"); try await s.splitWindow("w1", showing: "t4"); try await s.focusPane(0, "w1"); try await s.focusPane(1, "w1"); try await s.closePane(1, "w1"); try await s.select("t1"); try await s.wait(3)
            try await s.select("t4"); try await s.splitWindow("w1", showing: "t2"); try await s.close("t4"); try await s.reopenLast(); try await s.open("t5", url: "e", private: true, profile: "p2")
            try await s.pair("q1", "t2", "t5", focused: 0, "w1", show: false); try await s.onSplit("swap_split", "q1", "w1"); try await s.select("t2"); try await s.close("t5", "t3")
            try await s.pair("q2", "t2", "t1", focused: 0, "w1", show: true); try await s.splitWindow("w1", showing: nil); try await s.open("t6", url: "f", private: true, profile: "p1"); try await s.swapPanes("w1")
            try await s.select("t1"); try await s.select("t2"); try await s.splitWindow("w1", showing: "t2"); try await s.select("t6", pane: 0); try await s.select("t2", pane: 1); try await s.select("t1"); try await s.fallback("w1", private: true, profile: "p1"); try await s.fallback("w1", private: true, profile: "p2"); try await s.ask()
            try await s.open("t7", url: "g", private: true, profile: "p1"); try await s.ask(); try await s.closeAll("w1", private: true); try await s.splitWindow("w1", showing: "t1")
        }
        try await script("a fallback becomes a tab") { s in
            try await s.launch(windows: one); try await s.fallback("w1"); try await s.page("new1", url: nil, title: "Title"); try await s.ask(); try await s.page("new1", url: "a"); try await s.ask()
            try await s.fallback("w1"); try await s.open("t1", url: "b", background: true); try await s.pair("q1", "new2", "t1", focused: 0, "w1", show: true); try await s.ask(); try await s.close("t1"); try await s.close("new2")
            try await s.open("t2"); try await s.mark("mark_fallback", "t2"); try await s.pair("q2", "new1", "t2", focused: 0, "w1", show: false); try await s.ask(); try await s.close("t2")
            // A pair takes the screen from a third tab that is a fallback, and its child loses it.
            try await s.open("t3", url: "c"); try await s.open("t4", url: "d"); try await s.fallback("w1"); try await s.pair("q3", "t3", "t4", focused: 1, "w1", show: true); try await s.ask()
            try await s.open("t5"); try await s.mark("mark_fallback", "t5"); try await s.open("t6", url: "f", opener: "t5"); try await s.ask()
            // Private ones: only the one that is let go leaves.
            try await s.open("t7", url: "g", private: true); try await s.open("t8", url: "h", private: true); try await s.fallback("w1", private: true); try await s.select("t7"); try await s.ask()
            try await s.splitWindow("w1", showing: nil); try await s.select("t8"); try await s.ask()
        }
        try await script("windows that merge with a pinned fallback and a pair") { s in
            try await s.launch(windows: one); try await s.open("t1", url: "a"); try await s.onWindow("add_window", "w2"); try await s.onWindow("add_window", "w3")
            try await s.open("t2", in: "w2"); try await s.mark("mark_fallback", "t2"); try await s.pin("t2"); try await s.ask(); try await s.onWindow("merge_window", "w2", into: "w1"); try await s.ask()
            try await s.open("t3", in: "w3"); try await s.mark("mark_fallback", "t3"); try await s.splitWindow("w3", showing: nil); try await s.ask(); try await s.onWindow("merge_window", "w3", into: "w1"); try await s.ask()
            try await s.onWindow("add_window", "w4"); try await s.fallback("w4"); try await s.onWindow("close_window", "w4"); try await s.ask()
        }
        try await script("two pairs beside each other") { s in
            try await s.launch(windows: one); try await pages(s, 5)
            try await s.pair("q1", "t1", "t2", focused: 0, "w1", show: false); try await s.pair("q2", "t3", "t4", focused: 0, "w1", show: false); try await s.onSplit("separate", "q2", "w1")
            try await s.pair("q3", "t4", "t3", focused: 1, "w1", show: true); try await s.closePane(5, "w1"); try await s.wait(4); try await s.closePane(1, "w1"); try await s.ask()
            try await s.pair("q4", "t4", "t3", focused: 1, "w1", show: true); try await s.wait(4); try await s.onSplit("separate", "q1", "w1"); try await s.ask(); try await s.pair("q5", "t1", "t2", focused: 1, "w1", show: false); try await s.onSplit("separate", "q4", "w1"); try await s.ask()
            try await s.onWindow("add_window", "w2"); try await s.open("t6", url: "f", in: "w2"); try await s.pair("q6", "t6", "t5", focused: 0, "w1", show: false); try await s.pair("q7", "t5", "t6", focused: 0, "w1", show: false)
            try await s.select("t5"); try await s.wait(4); try await s.splitWindow("w1", showing: "t5"); try await s.closePane(0, "w1"); try await s.wait(4); try await s.splitWindow("w1", showing: "t5")
        }
        try await script("a tab chosen beside an empty half") { s in
            try await s.launch(windows: one, profiles: profiles); try await pages(s, 3); try await s.open("t4", url: "d", background: true, profile: "p1"); try await s.open("t5", url: "e", background: true, private: true)
            try await s.close("t2"); try await s.splitWindow("w1", showing: nil); try await s.wait(3); try await s.reopenLast(); try await s.select("t3"); try await s.focusPane(1, "w1"); try await s.wait(3)
            try await s.select("t5"); try await s.select("t3"); try await s.focusPane(1, "w1"); try await s.select("t4", picking: true); try await s.select("t3", picking: true); try await s.focusPane(1, "w1"); try await s.select("t1")
            try await s.closePane(1, "w1"); try await s.select("t3"); try await s.splitWindow("w1", showing: nil); try await s.onWindow("close_window", "w1"); try await s.reopenLast(); try await s.ask()
        }
        try await script("which closed tabs come back") { s in
            try await s.launch(windows: one, profiles: profiles); try await s.onWindow("add_window", "w2")
            try await pages(s, 2); try await s.open("t3", url: "c", in: "w2"); try await s.open("t4", url: "d", in: "w2"); try await s.open("t5", url: "e", in: "w2", profile: "p1"); try await s.open("t6", url: "f", in: "w2", background: true, profile: "p1")
            try await s.close("t6"); try await s.wait(1); try await s.close("t3"); try await s.wait(1); try await s.close("t1"); try await s.ask()
            try await s.reopenLast(window: "w2"); try await s.reopenLast(profile: "p1", window: "w1"); try await s.close("t4"); try await s.close("t2"); try await s.reopenLast(profile: "personal", window: "w2"); try await s.reopenLast(window: "w9")
        }
        try await script("a batch of two windows and two profiles") { s in
            // The profile that is asked for is shown, and only what the reopen brought back.
            func fresh() async throws {
                try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2"], panes: ["t1"]), .init(name: "w2", tabs: ["t5", "t6", "t7"], panes: ["t5"], profile: "p1")], tabs: [.init(name: "t1", url: "a"), .init(name: "t2", url: "b")]
                    + ["t5", "t6", "t7"].map { .init(name: $0, url: $0, profile: "p1") }, profiles: profiles)
            }
            try await fresh(); try await s.close("t1", "t6"); try await s.reopenLast(profile: "p1"); try await fresh(); try await s.close("t6", "t1"); try await s.reopenLast(profile: "personal"); try await fresh(); try await s.close("t6", "t1"); try await s.reopenLast()
            try await fresh(); try await s.close("t1", "t6", "t7"); try await s.open("t6", url: "z", in: "w2", background: true, profile: "p1"); try await s.reopenLast(profile: "p1")
            try await fresh(); try await s.close("t1", "t6"); try await s.select("t2"); try await s.reopenLast(profile: "p1", window: "w1"); try await s.ask()
        }
        try await script("a private tab opens a split in a window of another profile") { s in
            try await s.launch(windows: one, profiles: profiles); try await s.open("t1", url: "a", private: true, profile: "p1"); try await s.splitWindow("w1", showing: "t1"); try await s.ask()
        }
        try await script("a closed batch from an older version") { s in
            func closed(_ t: String, _ place: Int, pane: Int? = nil, focused: Bool = false, split: String? = nil, side: Int? = nil, profile: String = "personal") -> TabScript.SavedClosed {
                .init(tab: .init(name: t, url: t, profile: profile), window: "w1", place: place, pane: pane, focused: focused, split: split, side: side)
            }
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1"], panes: ["t1"])], tabs: [.init(name: "t1", url: "a")], closed: [
                ("k1", 9, [closed("ax", 0, pane: 0, focused: true), closed("ay", 1, pane: 1)]), ("k2", 8, [closed("bx", 0, split: "q1", side: 0), closed("by", 1, split: "q1", side: 1, profile: "p1")]),
                ("k3", 7, [closed("cx", 0), closed("cy", 1), closed("cz", 2)]), ("k4", 6, [closed("dx", 0, pane: 0), closed("dy", 1, profile: "p1"), closed("dz", 2, profile: "p1")]),
            ], profiles: profiles)
            try await s.reopen("k1"); try await s.reopen("k2", background: true); try await s.open("cx", url: "z", background: true); try await s.reopen("k3")
            try await s.open("dy", url: "z", background: true, profile: "p1"); try await s.reopen("k4", profile: "p1"); try await s.ask()
        }
        try await script("a tab goes to the archive again") { s in
            try await s.launch(windows: one); try await pages(s, 2)
            for _ in 1...2 { try await s.wait(90_000); try await s.archive(.oneDay); try await s.restoreArchived("t1", url: "a1"); try await s.restoreArchived("t1", url: "a1"); try await s.select("t2") }
            try await s.wait(90_000); try await s.archive(.oneDay); try await s.ask()
        }
        try await script("an opener that a tab cannot go back to") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3"], panes: ["t2"], profile: "p1")], tabs: [.init(name: "t1", url: "a"), .init(name: "t2", url: "b", profile: "p1", opener: "t1"), .init(name: "t3", url: "c", profile: "p1", opener: "t1")], profiles: profiles)
            try await s.close("t2"); try await s.close("t3"); try await s.reopenLast(); try await s.reopenLast(); try await s.select("t2", picking: true); try await s.close("t2", "t9"); try await s.reopenLast()
            try await s.launch(windows: one); try await pages(s, 3)
            for more in [[], ["t9"], ["t2"]] {      // alone, in a batch with one that is not there, and in a batch
                try await s.open("t5", url: "e", private: true); try await s.open("t4", url: "d", opener: "t1", private: true); try await s.close(["t4"] + more); try await s.close("t5"); try await s.open("t6", url: "f", opener: "t1", private: true); try await s.close(["t6"] + more)
            }
        }
        try await script("a batch, tab by tab") { s in
            // What a tab that closes leaves on screen may close next: each time as if the tabs closed one after the other.
            func fresh(_ openers: [String: String] = [:]) async throws {
                try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3", "t4", "t5"], panes: ["t2"])], tabs: (1...5).map { .init(name: "t\($0)", url: "a\($0)", seen: 9, opener: openers["t\($0)"]) })
            }
            try await fresh(); try await s.close("t2", "t3", "t4", "t5"); try await fresh(); try await s.close("t5", "t1", "t2")
            try await fresh(["t3": "t1"]); try await s.pair("q1", "t3", "t4", focused: 0, "w1", show: false); try await s.close("t2", "t3")          // the pair comes, and its other half stays
            try await fresh(["t2": "t4"]); try await s.pair("q1", "t3", "t4", focused: 0, "w1", show: false); try await s.close("t2", "t5")          // the pair comes with its right half
            // A pair with a tab between its halves is brought together only when it shows.
            for (opener, doomed) in [([:], ["t2", "t3"]), (["t2": "t5"], ["t2", "t5"]), ([:], ["t1", "t2"]), ([:], ["t1", "t3"])] as [([String: String], [String])] {
                try await fresh(opener); try await s.pair("q1", "t3", "t5", focused: 0, "w1", show: false); try await s.move("t4", to: 3); try await s.close(doomed)
            }
            try await fresh(); try await s.pair("q1", "t2", "t4", focused: 0, "w1", show: true); try await s.move("t3", to: 2); try await s.close("t1", "t2")
            for opener in [nil, "e5"] {      // the same with private ones
                try await s.launch(windows: [.init(name: "w1", tabs: [], panes: [nil])])
                try await s.restorePrivate([.init(name: "e1", url: "a", hidden: true), .init(name: "e2", url: "b", hidden: true, opener: opener), .init(name: "e3", url: "c", hidden: true), .init(name: "e4", url: "d", hidden: true), .init(name: "e5", url: "e", hidden: true)], "w1")
                try await s.select("e2"); try await s.pair("q1", "e3", "e5", focused: 0, "w1", show: false); try await s.move("e4", to: 3); try await s.close("e2", opener ?? "e3")
            }
            try await fresh(["t2": "t5"]); try await s.pair("q1", "t3", "t5", focused: 0, "w1", show: false); try await s.move("t4", to: 3); try await s.close("t2", "t3")
            // The first private tab of a window without others, then an empty tab before a pair that is apart.
            try await s.launch(windows: [.init(name: "w1", tabs: [], panes: [nil])]); try await s.restorePrivate((1...4).map { .init(name: "e\($0)", url: "a", hidden: true) }, "w1"); try await s.select("e1"); try await s.close("e1", "e4")
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3", "t4", "t5"], panes: ["t2"])], tabs: (1...5).map { .init(name: "t\($0)", url: $0 == 2 || $0 == 3 ? nil : "a\($0)") })
            try await s.pair("q1", "t3", "t5", focused: 0, "w1", show: false); try await s.move("t4", to: 3); try await s.close("t2", "t3")
            // An opener in another window is no way back.
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1"], panes: ["t1"]), .init(name: "w2", tabs: ["t2", "t3", "t4"], panes: ["t4"])], tabs: (1...4).map { .init(name: "t\($0)", url: "a\($0)", opener: $0 > 2 ? "t1" : nil) })
            try await s.close("t4"); try await s.close("t3", "t9")
            // A private tab goes back to an opener of another profile.
            try await s.launch(windows: [.init(name: "w1", tabs: [], panes: [nil])], profiles: profiles)
            try await s.restorePrivate([.init(name: "e1", url: "a", profile: "p1", hidden: true), .init(name: "e2", url: "b", hidden: true, opener: "e1"), .init(name: "e3", url: "c", hidden: true), .init(name: "e4", url: "d", hidden: true)], "w1"); try await s.select("e2"); try await s.close("e2", "e4")
        }
        try await script("a start page beside a tab") { s in
            try await s.launch(windows: one); try await pages(s, 3); try await s.pair("q1", "t1", "t2", focused: 0, "w1", show: false); try await s.open("t4", private: true); try await s.closeAll("w1", private: true); try await s.splitWindow("w1", showing: nil)
            try await s.select("t3"); try await s.focusPane(0, "w1"); try await s.wait(4); try await s.select("t1")
            try await s.launch(windows: one); try await pages(s, 3); try await s.open("t4", private: true); try await s.closeAll("w1", private: true); try await s.splitWindow("w1", showing: nil); try await s.select("t2"); try await s.close("t2", "t9"); try await s.close("t3", "t1")
        }
        try await script("a pair that moves, turns, loses a side and comes back") { s in
            try await s.launch(windows: one); try await pages(s, 6)
            try await s.pair("q1", "t1", "t2", focused: 0, "w1", show: false); try await s.pair("q2", "t4", "t5", focused: 1, "w1", show: false)
            try await s.moveSplit("q1", "w1", to: 2, among: ["t3", "t4", "t5", "t6"]); try await s.moveSplit("q2", "w1", to: 0, among: ["t3", "t1", "t2", "t6"]); try await s.moveSplit("q1", "w1", to: 9, among: ["t4", "t5", "t3", "t6"])
            try await s.moveSplit("q2", "w1", to: 1, among: ["t3", "t6", "t1", "t2"]); try await s.moveSplit("q1", "w1", to: 0, among: ["t3", "t4", "t5", "t6"]); try await s.moveSplit("q9", "w1", to: 0, among: ["t3"]); try await s.ask()
            // On screen: turned from either side, and the side that goes is the left one, then the right one.
            try await s.select("t1"); try await s.wait(3); try await s.swapPanes("w1"); try await s.wait(3); try await s.focusPane(1, "w1"); try await s.swapPanes("w1"); try await s.closePane(0, "w1"); try await s.wait(3)
            try await s.select("t4"); try await s.wait(3); try await s.swapPanes("w1"); try await s.closePane(1, "w1"); try await s.wait(3); try await s.splitWindow("w1", showing: "t3"); try await s.wait(3); try await s.swapPanes("w1"); try await s.closePane(0, "w1"); try await s.wait(3)
            // One half, then both, then a tab from between: each comes back, twice, and a third time there is nothing to bring.
            try await s.pair("q3", "t3", "t6", focused: 0, "w1", show: true); try await s.close("t3"); try await s.wait(1); try await s.reopen("c1"); try await s.wait(1); try await s.close("t3", "t6"); try await s.wait(1); try await s.reopen("c2", background: true); try await s.reopen("c2")
            try await s.close("t2"); try await s.wait(1); try await s.reopen("c3"); try await s.close("t2"); try await s.wait(1); try await s.reopen("c4"); try await s.ask(); try await s.relaunch(); try await s.ask()
        }
        try await script("nothing is left of a fallback") { s in
            try await s.launch(windows: one); try await s.open("t1", url: "a"); try await s.fallback("w1"); try await s.discard("new1"); try await s.fallback("w1"); try await s.close("new2", "t1"); try await s.ask()
        }
        try await script("pairs and doubles in a saved session") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3", "t4", "t5"], panes: ["t5"], splits: [("q1", ["t1", "t2"], 0), ("q2", ["t2", "t3"], 0), ("q1", ["t3", "t4"], 1)]), .init(name: "w2", tabs: ["t6", "t7"], panes: ["t6", "t6"], focused: 1),
                                         .init(name: "w3", tabs: ["t8", "t9", "t10"], panes: ["t8", "t9", "t10"], focused: 2), .init(name: "w4", tabs: ["t11", "t12", "t13"], panes: ["t11"], splits: [("q3", ["t12", "t13"], 5)])],
                               tabs: (1...13).map { .init(name: "t\($0)", url: "a\($0)", pinned: $0 == 7) })
            try await s.ask(); try await s.close("t1", "t2"); try await s.ask(); try await s.close("t5"); try await s.ask()
        }
        try await script("what two stores both hold") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3"], panes: ["t3"])], tabs: [.init(name: "t1", url: "a"), .init(name: "t2", url: "b"), .init(name: "t3", url: "c")])
            try await s.pair("q1", "t1", "t2", focused: 0, "w1", show: false); try await s.splitWindow("w1", showing: nil); try await s.select("t1"); try await s.open("e1", url: "e", background: true, private: true)
            // The empty half is new1, in a pair that is off screen: the new store cannot know that.
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3", "new1"], panes: ["t1"], splits: [("q2", ["t3", "new1"], 1)])], tabs: [.init(name: "t1", url: "a"), .init(name: "t2", url: "b"), .init(name: "t3", url: "c"), .init(name: "new1")], keeping: true)
            try await s.adopt(from: "w1", into: "w1"); try await s.keepEmptyHalves(); try await s.ask(); try await s.select("t3"); try await s.focusPane(1, "w1"); try await s.open("t9", url: "i")
        }
    }

    private func written(_ script: Scripts) async throws {
        let one: [TabScript.SavedWindow] = [.init(name: "w1", tabs: [], panes: [nil])]
        let profiles = [("personal", "Personal"), ("p1", "Work"), ("p2", "Travel")]

        try await script("open, children and close") { s in
            try await s.launch(windows: one)
            try await s.open("t1", url: "a"); try await s.wait(10)
            try await s.open("t2", url: "b", background: true)
            try await s.open("t3", url: "c", opener: "t1", background: true); try await s.open("t4", url: "d", opener: "t1")
            try await s.wait(5); try await s.close("t4"); try await s.select("t3"); try await s.mark("forget_opener", "t3")
            try await s.close("t3"); try await s.close("t1"); try await s.close("t2"); try await s.close("t2")
            try await s.reopenLast(); try await s.reopenLast(); try await s.clearClosed(); try await s.reopenLast()
        }
        try await script("a batch closes and comes back as one") { s in
            try await s.launch(windows: one)
            for (n, url) in ["a", "b", "c", "d", "e"].enumerated() { try await s.open("t\(n + 1)", url: url) }
            try await s.pin("t2"); try await s.open("t6", opener: "t3", private: true); try await s.select("t3")
            try await s.close("t5", "t3", "t6", "t1"); try await s.reopenLast(); try await s.closeAll("w1"); try await s.closeAll("w1", private: true)
            try await s.reopenLast(); try await s.closeOthers("t4", confirmed: ["t1", "t2"]); try await s.closeOthers("t4"); try await s.reopenLast()
        }
        try await script("pinned tabs stay first") { s in
            try await s.launch(windows: one)
            for (n, url) in ["a", "b", "c", "d"].enumerated() { try await s.open("t\(n + 1)", url: url) }
            try await s.pin("t3"); try await s.pin("t4"); try await s.move("t4", to: 0); try await s.move("t1", to: 0); try await s.move("t3", to: 9)
            try await s.open("t5", url: "e", opener: "t4"); try await s.pin("t4", false); try await s.close("t3"); try await s.reopenLast()
            try await s.move("t2", to: 0, among: ["t2", "t1"]); try await s.move("t2", to: 5, among: ["t4", "t2"])
        }
        try await script("a split is one entry") { s in
            try await s.launch(windows: one)
            for (n, url) in ["a", "b", "c", "d"].enumerated() { try await s.open("t\(n + 1)", url: url) }
            try await s.select("t2"); try await s.splitWindow("w1", showing: "t4"); try await s.open("t5", url: "e", opener: "t2", background: true)
            try await s.select("t1"); try await s.select("t4"); try await s.focusPane(0, "w1"); try await s.swapPanes("w1")
            try await s.select("t3"); try await s.onSplit("swap_split", "s1", "w1"); try await s.moveSplit("s1", "w1", to: 0, among: ["t1", "t2", "t4", "t3"])
            try await s.select("t2"); try await s.closeOthers("t2"); try await s.reopenLast(); try await s.close("t2"); try await s.reopenLast()
            try await s.splitWindow("w1", showing: "t3"); try await s.close("t2", "t3"); try await s.reopenLast()
        }
        try await script("a split's empty half") { s in
            try await s.launch(windows: one)
            try await s.open("t1", url: "a"); try await s.open("t2", url: "b"); try await s.splitWindow("w1", showing: nil)
            try await s.select("t1"); try await s.closePane(1, "w1"); try await s.splitWindow("w1", showing: nil)
            try await s.page("new2", url: "c", title: "C"); try await s.select("t2"); try await s.onSplit("separate", s.shown("w1"), "w1")
            try await s.pair("s9", "t2", "new2", focused: 1, "w1", show: false); try await s.relaunch(); try await s.select("new2")
        }
        try await script("a waiting or loading empty half stays") { s in
            try await s.launch(windows: one)
            try await s.open("t1", url: "a"); try await s.open("t2", url: "b"); try await s.splitWindow("w1", showing: nil)
            try await s.engine(waiting: ["new1"]); try await s.select("t1"); try await s.splitWindow("w1", showing: nil)
            try await s.engine(holding: ["new2"]); try await s.select("t2")
        }
        try await script("the fallback") { s in
            try await s.launch(windows: one)
            try await s.fallback("w1"); try await s.open("t1", url: "a"); try await s.close("t1"); try await s.fallback("w1")
            try await s.fallback("w1", private: true); try await s.reopenLast(); try await s.open("t2"); try await s.mark("mark_fallback", "t2")
            try await s.open("t3", url: "b", background: true); try await s.mark("end_fallback", "t2"); try await s.select("t3")
            try await s.mark("mark_fallback", "t3"); try await s.discard("t2"); try await s.discard("t3", refill: false)
        }
        try await script("private tabs are never saved") { s in
            try await s.launch(windows: one)
            try await s.open("t1", url: "a"); try await s.open("t2", url: "b", private: true); try await s.open("t3", url: "c", opener: "t2")
            try await s.splitWindow("w1", showing: "t2"); try await s.splitWindow("w1", showing: "t1"); try await s.move("t3", to: 0); try await s.pin("t2")
            try await s.page("t2", url: "d"); try await s.close("t3"); try await s.reopenLast(); try await s.relaunch(); try await s.restorePrivate([.init(name: "t7", url: "g", hidden: true, seen: 3), .init(name: "t8", hidden: true, opener: "t7"), .init(name: "t9", url: "i"), .init(name: "t7", url: "x", hidden: true)], "w1")
            try await s.closeAll("w1", private: true)
        }
        try await script("profiles") { s in
            try await s.launch(windows: one, profiles: profiles)
            try await s.open("t1", url: "a"); try await s.open("t2", url: "b", profile: "p1"); try await s.select("t1"); try await s.select("t1", picking: true)
            try await s.open("t3", url: "c", opener: "t2"); try await s.splitWindow("w1", showing: "t2"); try await s.pair("s9", "t1", "t2", focused: 0, "w1", show: true)
            try await s.closeAll("w1", profile: "p1"); try await s.reopenLast(profile: "personal"); try await s.reopenLast(profile: "p1")
            try await s.addProfile("  work "); try await s.addProfile("W\u{f6}rk"); try await s.addProfile(" New   One "); try await s.addProfile("")
            try await s.renameProfile("p1", "Personal"); try await s.renameProfile("p1", "Job"); try await s.renameProfile("p1", "job"); try await s.renameProfile("t1", "X")
            try await s.close("t3"); try await s.select("t2", picking: true); try await s.deleteProfile("p1"); try await s.deleteProfile("personal"); try await s.reopenLast()
        }
        try await script("profiles from another device") { s in
            try await s.launch(windows: one, profiles: profiles)
            try await s.remoteProfiles([("p3", "work"), ("p2", "Trips")]); try await s.remoteProfiles([("p2", "Trips")])
            try await s.remoteProfiles([("p4", "personal"), ("p5", "  "), ("p6", String(repeating: "Long name ", count: 12)), ("p7", String(repeating: "Long name ", count: 12))])
        }
        try await script("windows") { s in
            try await s.launch(windows: one, profiles: profiles)
            try await s.open("t1", url: "a"); try await s.pin("t1"); try await s.onWindow("add_window", "w2"); try await s.onWindow("add_window", "w2")
            try await s.open("t2", url: "b", in: "w2"); try await s.open("t3", url: "c", in: "w2"); try await s.pin("t3"); try await s.splitWindow("w2", showing: "t2")
            try await s.open("t4", in: "w2", private: true); try await s.splitWindow("w1", showing: "t2"); try await s.onWindow("add_window", "w3"); try await s.fallback("w3")
            try await s.onWindow("merge_window", "w3", into: "w1"); try await s.onWindow("merge_window", "w2", into: "w1"); try await s.onWindow("add_window", "w4")
            try await s.open("t5", url: "e", in: "w4", profile: "p1"); try await s.onWindow("close_window", "w4"); try await s.reopenLast(profile: "p1", window: "w1")
            try await s.onWindow("close_window", "w1"); try await s.reopenLast()
        }
        try await script("the archive") { s in
            try await s.launch(windows: one, profiles: profiles)
            for (n, url) in ["a", "b", "c", "d", "e"].enumerated() { try await s.open("t\(n + 1)", url: url); try await s.wait(60) }
            try await s.open("t6", opener: "t2", background: true); try await s.pin("t1"); try await s.engine(inUse: ["t4"]); try await s.wait(12 * 3600 - 200)
            try await s.archive(.never); try await s.archive(.twelveHours, room: 1); try await s.wait(86_400); try await s.archive(.oneWeek)
            try await s.archive(.oneDay); try await s.closeIdleEmpty(.oneDay); try await s.archiveNotice("personal"); try await s.archiveNotice("personal")
            try await s.restoreArchived("t2", url: "b"); try await s.restoreArchived("t2", url: "b", background: true); try await s.close("t2"); try await s.restoreArchived("t2", url: "b")
            try await s.archiveRows("delete_archived", ["t3"]); try await s.restoreArchived("t3", url: "c"); try await s.archiveRows("delete_archived")
            try await s.restoreArchived("t8", url: "h", profile: "p9"); try await s.restoreArchived("t9", url: "i", profile: "p1", background: true)
            try await s.archiveRows("clear_archive"); try await s.restoreArchived("t10", url: "j", archivedAt: 100); try await s.archiveRows("prune_archive")
        }
        try await script("a pair on screen ends") { s in
            try await s.launch(windows: one)
            for (n, url) in ["a", "b", "c", "d", "e"].enumerated() { try await s.open("t\(n + 1)", url: url); try await s.wait(10) }
            // The left tab, the right one and the one before are each touched at another time.
            try await s.pair("q1", "t1", "t2", focused: 1, "w1", show: true); try await s.ask(); try await s.wait(10); try await s.onSplit("separate", "q1", "w1"); try await s.wait(10)
            try await s.pair("q2", "t4", "t1", focused: 0, "w1", show: true); try await s.wait(10); try await s.focusPane(1, "w1"); try await s.focusPane(1, "w1"); try await s.focusPane(2, "w1")
            try await s.wait(10); try await s.onSplit("separate", "q2", "w1"); try await s.onSplit("separate", "q2", "w1"); try await s.wait(10)
            try await s.pair("q3", "t3", "t5", focused: 1, "w1", show: true); try await s.wait(10); try await s.closePane(0, "w1", touching: false); try await s.wait(10)
            try await s.pair("q4", "t3", "t5", focused: 7, "w1", show: true); try await s.wait(10); try await s.closePane(1, "w1"); try await s.closePane(0, "w1"); try await s.closePane(5, "w1")
            try await s.pair("q5", "t3", "t3", focused: 0, "w1", show: true); try await s.pair("q6", "t3", "t99", focused: 0, "w1", show: true); try await s.pair("q7", "t1", "t2", focused: 0, "w9", show: true)
            try await s.closePane(0, "w9"); try await s.focusPane(0, "w9"); try await s.swapPanes("w9"); try await s.onSplit("separate", "q1", "w9"); try await s.splitWindow("w9", showing: "t1")
        }
        try await script("a pair beside the screen") { s in
            try await s.launch(windows: one)
            for (n, url) in ["a", "b", "c", "d", "e", "f"].enumerated() { try await s.open("t\(n + 1)", url: url); try await s.wait(10) }
            try await s.pair("q1", "t4", "t2", focused: 1, "w1", show: false); try await s.pair("q2", "t1", "t2", focused: 0, "w1", show: false); try await s.pair("q2", "t2", "t1", focused: 0, "w1", show: false)
            try await s.ask(); try await s.onSplit("swap_split", "q1", "w1"); try await s.onSplit("swap_split", "q9", "w1"); try await s.wait(10); try await s.onSplit("separate", "q1", "w1")
            try await s.pair("q3", "t1", "t6", focused: 1, "w1", show: false); try await s.select("t2"); try await s.wait(10); try await s.select("t1"); try await s.wait(10); try await s.select("t2")
            try await s.moveSplit("q3", "w1", to: 9, among: ["t1", "t6", "t2", "t3"]); try await s.moveSplit("q3", "w1", to: 1, among: ["t2", "t1", "t6", "t3"]); try await s.moveSplit("q9", "w1", to: 0, among: ["t1"])
            try await s.pin("t3"); try await s.pair("q4", "t3", "t4", focused: 0, "w1", show: false); try await s.pair("q5", "t2", "t5", focused: 0, "w1", show: true); try await s.select("t4")
            try await s.pin("t2"); try await s.pin("t5"); try await s.swapPanes("w1"); try await s.close("t1", "t6"); try await s.reopenLast(); try await s.ask(); try await s.relaunch(); try await s.ask()
        }
        try await script("pairs of private tabs") { s in
            try await s.launch(windows: one)
            try await s.open("t1", url: "a"); try await s.open("t2", private: true); try await s.open("t3", url: "c", private: true); try await s.open("t4", url: "d", private: true)
            try await s.pair("q1", "t4", "t2", focused: 1, "w1", show: false); try await s.pair("q2", "t1", "t3", focused: 1, "w1", show: false); try await s.ask()
            try await s.pair("q3", "t3", "t1", focused: 0, "w1", show: true); try await s.select("t1"); try await s.wait(9); try await s.select("t2"); try await s.onSplit("swap_split", "q1", "w1")
            try await s.moveSplit("q1", "w1", to: 5, among: ["t2", "t4", "t3"]); try await s.splitWindow("w1", showing: nil); try await s.onSplit("separate", "q1", "w1"); try await s.splitWindow("w1", showing: nil)
            try await s.ask(); try await s.move("t3", to: 0); try await s.close("t2", "t3", "t4"); try await s.select("t1"); try await s.closeAll("w1", private: true); try await s.relaunch()
        }
        try await script("the closed list is full") { s in
            try await s.launch(windows: one)
            for n in 1...27 { try await s.open("t\(n)", url: "a\(n)"); try await s.wait(1); try await s.close("t\(n)") }
            try await s.ask(); try await s.reopenLast(); try await s.reopen("c1"); try await s.reopen("c3"); try await s.clearClosed(); try await s.clearClosed()
        }
        try await script("as many profiles as there can be") { s in
            try await s.launch(windows: one, profiles: [("personal", "Me"), ("p1", "Work"), ("p2", "Travel")])
            for name in ["Four", "Five", "Six", "Seven"] { try await s.addProfile(name); try await s.ask() }
            try await s.deleteProfile("p1"); try await s.addProfile("Seven"); try await s.addProfile("Eight"); try await s.remoteProfiles([("p1", "Work"), ("p7", "Nine")]); try await s.addProfile("Ten")
            try await s.renameProfile("p7", "A name of twenty-five let"); try await s.renameProfile("p7", "A name of twenty-four le"); try await s.renameProfile("p7", " \t "); try await s.relaunch()
        }
        try await script("an empty session") { s in
            try await s.launch()
            try await s.ask(); try await s.open("t1", url: "a"); try await s.save(); try await s.flush(); try await s.relaunch(); try await s.ask()
            try await s.launch(tabs: [.init(name: "t1", url: "a"), .init(name: "t2", url: "b", title: "B", pinned: true, picture: 2)]); try await s.select("t1"); try await s.flush()
        }
        try await script("a session with everything") { s in
            try await s.launch(
                windows: [.init(name: "w1", tabs: ["t1", "t2", "t3"], panes: ["t1"], splits: [("q8", ["t2", "t3"], 1)]), .init(name: "w2", tabs: [], panes: []), .init(name: "w3", tabs: ["t4"], panes: ["t4"], profile: "p1")],
                tabs: [.init(name: "t1", url: "a", title: "A", seen: 9, picture: 4), .init(name: "t2", url: "b", hidden: true), .init(name: "t3", url: "c", title: "C", seen: 7, opener: "t1"),
                       .init(name: "t4", url: "d", profile: "p1", seen: 6), .init(name: "t5", url: "e", hidden: true)],
                closed: [("k1", 90, [.init(tab: .init(name: "t6", url: "f", title: "F", picture: 1), window: "w1", place: 1, after: "t1")]),
                         ("k2", 80, [.init(tab: .init(name: "t7", url: "g", profile: "p9"), window: "w1", place: 0)]),
                         ("k3", 70, [.init(tab: .init(name: "t8", url: "h", profile: "p9"), window: "w1", place: 0), .init(tab: .init(name: "t9", url: "i", profile: "p1", opener: "t8"), window: "w9", place: 5, pane: 0, focused: true)]),
                         ("k4", 60, [.init(tab: .init(name: "t10", url: "j", seen: 60), window: "w1", place: 1, after: "t99", pane: 0, split: "q5", side: 0),
                                     .init(tab: .init(name: "t11", url: "k", seen: 60, opener: "t10"), window: "w1", place: 2, after: "t10", pane: 1, focused: true, split: "q5", side: 1, splitFocused: true)])],
                profiles: [("p1", "Work"), ("personal", "Me")]
            )
            try await s.ask(); try await s.reopen("k3", fallbackWindow: "w3"); try await s.reopen("k4"); try await s.ask(); try await s.reopen("k1", background: true); try await s.reopen("k1"); try await s.relaunch(); try await s.ask()
        }
        try await script("a closed list that is too long") { s in
            try await s.launch(windows: one, closed: (1...27).map { n in ("k\(n)", UInt64(100 - n), [.init(tab: .init(name: "t\(n)", url: "a\(n)", profile: n == 20 ? "p9" : "personal"), window: "w1", place: 0)]) })
            try await s.reopenLast()
        }
        try await script("how a closed split comes back") { s in
            // Which half is focused: its own mark, else the window's, else the left one. A half that is there already, a side that is missing.
            func half(_ t: String, _ side: Int, focused: Bool = false, own: Bool = false) -> TabScript.SavedClosed {
                .init(tab: .init(name: t, url: t), window: "w1", place: side, pane: side, focused: focused, split: "s" + t.dropLast(), side: side, splitFocused: own)
            }
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1"], panes: ["t1"])], tabs: [.init(name: "t1", url: "a")], closed: [
                ("k1", 9, [half("ax", 1), half("ay", 0)]), ("k2", 8, [half("bx", 0), half("by", 1, focused: true)]), ("k3", 7, [half("cx", 0, focused: true), half("cy", 1, own: true)]), ("k4", 6, [half("dx", 0)]),
                ("k5", 5, [half("ex", 0), half("ey", 1)]), ("k6", 4, [half("fx", 0), half("fy", 1, focused: true)]),
            ])
            for k in ["k1", "k2", "k3", "k4"] { try await s.wait(5); try await s.reopen(k) }
            try await s.reopen("k5", background: true); try await s.open("fx", url: "z"); try await s.reopen("k6"); try await s.ask()
        }
        try await script("room and age in the archive") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3", "t4", "t5"], panes: ["t5"]), .init(name: "w2", tabs: ["t6", "t7"], panes: ["t7"])], tabs: [
                .init(name: "t1", url: "a", title: "A", seen: 101, picture: 3), .init(name: "t2", url: "b", seen: 300, opener: "t1"), .init(name: "t3", url: "c", profile: "p1", seen: 200), .init(name: "t4", seen: 900),
                .init(name: "t5", url: "e", seen: 900), .init(name: "t6", url: "f", seen: 100), .init(name: "t7", url: "g", seen: 1),
            ], profiles: profiles)
            let day: UInt64 = 86_400
            try await s.wait(day / 2 - 301); try await s.archive(.twelveHours); try await s.wait(1); try await s.archive(.oneDay); try await s.archive(.twelveHours, room: 0); try await s.archive(.twelveHours, room: 5)
            try await s.wait(day / 2 - 1); try await s.archive(.oneDay); try await s.wait(200); try await s.archive(.never); try await s.archive(.oneDay, room: 1); try await s.ask()
            try await s.engine(inUse: ["t1"]); try await s.wait(1); try await s.archive(.oneDay, room: 1); try await s.wait(6 * day - 2); try await s.archive(.oneWeek)
            try await s.wait(1); try await s.archive(.oneWeek); try await s.engine(); try await s.archive(.oneWeek); try await s.archiveNotice("p1"); try await s.archiveNotice("p2"); try await s.archiveNotice("personal")
        }
        try await script("idle empty tabs") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3", "t4", "t5", "t6", "t7", "t8", "t9", "t12"], panes: ["t9"], splits: [("q8", ["t7", "t8"], 0)]), .init(name: "w2", tabs: ["t10", "t11"], panes: ["t11"])], tabs: [
                .init(name: "t1", seen: 10), .init(name: "t2", seen: 9), .init(name: "t3", seen: 10), .init(name: "t4", seen: 10), .init(name: "t5", seen: 10), .init(name: "t6", pinned: true, seen: 10),
                .init(name: "t7", url: "g", seen: 10), .init(name: "t8", seen: 10), .init(name: "t9", seen: 10), .init(name: "t10", profile: "p1", seen: 10), .init(name: "t11", url: "k", seen: 10, opener: "t10"), .init(name: "t12", url: "l", seen: 10),
            ], profiles: profiles)
            try await s.open("t13", background: true, private: true); try await s.mark("mark_fallback", "t1"); try await s.wait(43_189); try await s.closeIdleEmpty(.twelveHours); try await s.engine(inUse: ["t3"], waiting: ["t4"], holding: ["t5"])
            try await s.wait(1); try await s.closeIdleEmpty(.never); try await s.closeIdleEmpty(.oneDay); try await s.closeIdleEmpty(.oneWeek); try await s.closeIdleEmpty(.twelveHours); try await s.closeIdleEmpty(.twelveHours)
            try await s.engine(); try await s.wait(7 * 86_400 - 43_200); try await s.archive(.oneWeek); try await s.closeIdleEmpty(.oneWeek); try await s.wait(86_400); try await s.closeIdleEmpty(.oneWeek); try await s.ask()
        }
        try await script("what the archive gives back") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1"], panes: ["t1"]), .init(name: "w2", tabs: ["t2", "t3"], panes: ["t2"])], tabs: [.init(name: "t1", url: "a"), .init(name: "t2", url: "b"), .init(name: "t3", url: "c")], profiles: profiles)
            let life: UInt64 = 30 * 86_400
            try await s.wait(life + 1000); try await s.archiveRows("prune_archive")      // from 1000 on
            for (n, at) in [999, 1000, 1001].enumerated() { try await s.restoreArchived("a\(n)", url: "a\(n)", title: "T", picture: 5, archivedAt: UInt64(at), in: "w2") }
            try await s.wait(500); try await s.archiveRows("prune_archive"); try await s.restoreArchived("b1", url: "b1", archivedAt: 1499); try await s.restoreArchived("b2", url: "b2", archivedAt: 1500, background: true)
            try await s.archiveRows("clear_archive")
            for (n, before) in [1, 0].enumerated() { try await s.restoreArchived("d\(n)", url: "d\(n)", archivedAt: life + 1500 - UInt64(before), in: "w9") }
            try await s.restoreArchived("d2", url: "d2", archivedAt: life + 1501, in: "w9"); try await s.restoreArchived("d3", url: "d3"); try await s.ask()
            try await s.restoreArchived("t3", url: "x", in: "w1"); try await s.restoreArchived("t3", url: "x", in: "w2", background: true); try await s.restoreArchived("t3", url: "x", in: "w2"); try await s.restoreArchived("t1", url: "x")
            try await s.close("t3"); try await s.restoreArchived("t3", url: "c", profile: "p1", in: "w2"); try await s.close("t3"); try await s.restoreArchived("t3", url: "c")
            try await s.engine(); try await s.wait(86_400); try await s.archive(.oneDay); try await s.restoreArchived("t3", url: "c"); try await s.archiveRows("delete_archived", ["e1", "e2"]); try await s.restoreArchived("e1", url: "e")
        }
        try await script("a tab with something in it is no empty tab") { s in
            try await s.launch(windows: one)
            for held in [[], ["f"]] as [[String]] {      // the same twice: with nothing in the new tab, and with something
                let n = held.isEmpty ? "1" : "2"
                try await s.engine(holding: held.map { $0 + n }); try await s.open("a" + n, url: "a"); try await s.open("f" + n); try await s.mark("mark_fallback", "f" + n); try await s.select("a" + n)
                try await s.engine(waiting: held.map { "g" + $0 + n }); try await s.open("gf" + n); try await s.mark("mark_fallback", "gf" + n); try await s.select("a" + n)
                try await s.engine(holding: held.map { "h" + $0 + n }); try await s.onWindow("add_window", "w" + n + "x"); try await s.open("hf" + n, in: "w" + n + "x"); try await s.mark("mark_fallback", "hf" + n)
                try await s.onWindow("merge_window", "w" + n + "x", into: "w1")
            }
        }
        try await script("windows that merge") { s in
            try await s.launch(windows: one, profiles: profiles)
            try await s.open("t1", url: "a"); try await s.onWindow("add_window", "w2"); try await s.fallback("w2"); try await s.pin("new1"); try await s.fallback("w2", private: true); try await s.open("t2", in: "w2")
            try await s.pair("q1", "t2", "new1", focused: 1, "w2", show: true); try await s.fallback("w2", profile: "p1"); try await s.fallback("w2", profile: "p9"); try await s.ask()
            try await s.onWindow("merge_window", "w2", into: "w2"); try await s.onWindow("merge_window", "w2", into: "w9"); try await s.onWindow("merge_window", "w9", into: "w1"); try await s.onWindow("merge_window", "w2", into: "w1")
            try await s.ask(); try await s.onWindow("close_window", "w9"); try await s.onWindow("close_window", "w1"); try await s.ask()
        }
        try await script("a closed window comes back") { s in
            try await s.launch(windows: one, profiles: profiles)
            try await s.onWindow("add_window", "w2")
            for (n, url) in ["a", "b", nil, "d", "e"].enumerated() { try await s.open("t\(n + 1)", url: url, in: "w2") }
            try await s.open("t6", url: "f", in: "w2", profile: "p1"); try await s.open("t7", url: "g", in: "w2", opener: "t6", background: true); try await s.select("t5", picking: true)
            try await s.pair("q1", "t1", "t2", focused: 1, "w2", show: false); try await s.pair("q2", "t5", "t4", focused: 0, "w2", show: true); try await s.open("t8", url: "h", in: "w1", opener: "t1")
            try await s.onWindow("close_window", "w2"); try await s.ask(); try await s.reopenLast(profile: "p2"); try await s.reopen("c1", profile: "p2"); try await s.reopen("c1", fallbackWindow: "w1", profile: "p1", background: true)
            try await s.closeAll("w1"); try await s.reopenLast(profile: "personal", window: "w1"); try await s.reopenLast(profile: "p1", window: "w1"); try await s.ask()
        }
        try await script("the picture of a tab") { s in
            try await s.launch(windows: one)
            try await s.open("t1", url: "a", title: "A"); try await s.thumbnail("t1", 1); try await s.thumbnail("t1", 1); try await s.thumbnail("t1", 2); try await s.thumbnail("t9", 1)
            try await s.open("t2", url: "b", private: true); try await s.thumbnail("t2", 1); try await s.select("t1"); try await s.close("t1"); try await s.reopenLast(); try await s.relaunch(); try await s.thumbnail("t1", nil)
            try await s.page("t1", url: "a", title: "A"); try await s.page("t1", url: "a", title: nil); try await s.page("t9", url: "a"); try await s.page("t1", url: nil); try await s.page("t1", url: nil)
        }
        try await script("a change that nobody saved") { s in
            try await s.launch(windows: one)
            try await s.open("t1", url: "a"); try await s.open("t2", url: "b", opener: "t1"); try await s.mark("forget_opener", "t2"); try await s.mark("forget_opener", "t1"); try await s.mark("forget_opener", "t9"); try await s.relaunch()
            try await s.mark("forget_opener", "t2"); try await s.save(); try await s.relaunch(); try await s.archiveRows("clear_archive"); try await s.renameProfile("personal", "Personal"); try await s.relaunch()
            try await s.open("t3", private: true); try await s.splitWindow("w1", showing: nil); try await s.relaunch(); try await s.open("t4", url: "d", background: true, private: true); try await s.close("t4")
            try await s.open("t5", url: "e", background: true, private: true); try await s.discard("t5"); try await s.discard("t9"); try await s.close("t9"); try await s.close([]); try await s.close(["t8", "t9"])
        }
        try await script("the tabs of the time before the session was read") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: [], panes: [nil])])
            try await s.open("e1", url: "a", private: true); try await s.open("e2", url: "b", private: true); try await s.open("e3", private: true); try await s.open("e4", url: "d", private: true)
            try await s.open("e5", url: "e", background: true); try await s.open("e6", url: "f", private: true)
            try await s.pair("q1", "e4", "e1", focused: 1, "w1", show: false); try await s.pair("q2", "e2", "e3", focused: 0, "w1", show: true)
            try await s.launch(windows: [.init(name: "w2", tabs: ["t1"], panes: ["t1"]), .init(name: "w3", tabs: [], panes: [nil])], tabs: [.init(name: "t1", url: "z")], keeping: true)
            try await s.adopt(from: "w9", into: "w2"); try await s.adopt(from: "w1", into: "w9"); try await s.adopt(from: "w1", into: "w2", homes: [("e6", "w3"), ("e1", "w3"), ("e2", "w3"), ("e5", "w3")]); try await s.ask()
            try await s.adopt(from: "w1", into: "w2")
            // One tab alone on screen, then a regular one: only a private one is shown again.
            try await s.launch(windows: one); try await s.open("e1", url: "a", private: true); try await s.open("e2", url: "b", private: true)
            try await s.launch(windows: [.init(name: "w2", tabs: [], panes: [nil]), .init(name: "w3", tabs: [], panes: [nil])], keeping: true); try await s.adopt(from: "w1", into: "w2", homes: [("e1", "w3"), ("e2", "w3")])
            try await s.launch(windows: one); try await s.open("e1", url: "a", private: true); try await s.open("t1", url: "b")
            try await s.launch(windows: [.init(name: "w2", tabs: ["t1", "t2"], panes: ["t2"])], tabs: [.init(name: "t1", url: "b"), .init(name: "t2", url: "c")], keeping: true); try await s.adopt(from: "w1", into: "w2", homes: [("e1", "w9")])
        }
        try await script("the empty halves of the time before") { s in
            // t2: an empty half that Plain made. t4: one the user opened. t6: Plain's, and a page by now.
            func saved(_ url: String?) -> ([TabScript.SavedWindow], [TabScript.Saved]) {
                ([.init(name: "w1", tabs: ["t1", "t2"], panes: ["t1", "t2"], splits: [("q1", ["t1", "t2"], 0)]), .init(name: "w2", tabs: ["t3", "t4"], panes: ["t3", "t4"], splits: [("q2", ["t3", "t4"], 0)]),
                  .init(name: "w3", tabs: ["t5", "t6"], panes: ["t5", "t6"], splits: [("q3", ["t5", "t6"], 0)])],
                 [.init(name: "t1", url: "a"), .init(name: "t2"), .init(name: "t3", url: "c"), .init(name: "t4", url: url), .init(name: "t5", url: "e"), .init(name: "t6", url: nil)])
            }
            let (windows, early) = saved("d"), (_, late) = saved(nil)
            try await s.launch(windows: windows, tabs: early); try await s.open("t7", url: "g"); try await s.splitWindow("w1", showing: nil)
            try await s.launch(windows: windows, tabs: late, keeping: true); try await s.page("t6", url: "f"); try await s.keepEmptyHalves(); try await s.ask(); try await s.focusPane(1, "w2"); try await s.open("t8", url: "h", in: "w2")
            try await s.focusPane(1, "w1"); try await s.open("t9", url: "i", in: "w1")
        }
        try await script("tabs of another profile") { s in
            try await s.launch(windows: one, profiles: profiles)
            for (n, p) in ["personal", "p1", "personal", "p1", "personal"].enumerated() { try await s.open("t\(n + 1)", url: "a\(n + 1)", background: n > 0, profile: p); try await s.wait(3) }
            try await s.ask(); try await s.move("t2", to: 5); try await s.move("t5", to: 0); try await s.move("t5", to: -3); try await s.move("t2", to: 0, among: ["t4", "t1", "t2"]); try await s.move("t9", to: 0); try await s.move("t9", to: 0, among: [])
            try await s.pair("q1", "t2", "t4", focused: 0, "w1", show: true); try await s.splitWindow("w1", showing: "t2"); try await s.splitWindow("w1", showing: "t3"); try await s.select("t2"); try await s.select("t2", picking: true)
            try await s.pair("q2", "t2", "t4", focused: 0, "w1", show: true); try await s.open("t6", url: "f", opener: "t1"); try await s.open("t7", url: "g", opener: "t1", profile: "p1"); try await s.open("t8", url: "h", profile: "p9")
            try await s.closeOthers("t1"); try await s.closeOthers("t9"); try await s.closeAll("w1", profile: "p2"); try await s.closeAll("w9"); try await s.deleteProfile("p1"); try await s.deleteProfile("p1"); try await s.ask()
        }
        try await script("a deleted profile leaves the screen") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2", "t3", "t4"], panes: ["t3", "t4"], focused: 1, profile: "p1", splits: [("q1", ["t3", "t4"], 1)]), .init(name: "w2", tabs: ["t5", "t6", "t7"], panes: ["t7"], profile: "p1", splits: [("q2", ["t5", "t6"], 1)])],
                               tabs: [.init(name: "t1", url: "a", seen: 9), .init(name: "t2", url: "b", seen: 5), .init(name: "t3", url: "c", profile: "p1", seen: 1), .init(name: "t4", url: "d", profile: "p1", seen: 1),
                                      .init(name: "t5", url: "e", seen: 4), .init(name: "t6", url: "f", seen: 3, opener: "t7"), .init(name: "t7", url: "g", profile: "p1", seen: 1)], profiles: profiles)
            try await s.open("t8", url: "h", background: true, private: true, profile: "p1"); try await s.close("t1", "t3"); try await s.deleteProfile("p1"); try await s.reopenLast(); try await s.ask()
        }
        try await script("a damaged session") { s in
            try await s.launch(
                windows: [.init(name: "w1", tabs: ["t1", "t2", "t9", "t1"], panes: ["t1", "t1", "t2"], focused: 7, profile: "p9", splits: [("s8", ["t1", "t3"], 0), ("s9", ["t2", "t1"], 5)]),
                          .init(name: "w1", tabs: ["t3"], panes: ["t3"]), .init(name: "w2", tabs: ["t2", "t4"], panes: ["t2"], splits: [("s7", ["t4", "t5"], 1)])],
                tabs: [.init(name: "t1", url: "a", seen: 9), .init(name: "t2", url: "b", pinned: true, seen: 8), .init(name: "t3", url: "c", seen: 7),
                       .init(name: "t4", url: "d", profile: "p1", seen: 6), .init(name: "t5", url: "e", profile: "p8", seen: 5)],
                profiles: [("p1", "Work"), ("p1", "Again")]
            )
            try await s.select("t2")
        }
        try await script("an old split with an empty pane") { s in
            try await s.launch(windows: [.init(name: "w1", tabs: ["t1", "t2"], panes: [nil, "t2"], focused: 1)], tabs: [.init(name: "t1", url: "a"), .init(name: "t2", url: "b", profile: "p1")],
                               profiles: profiles)
            try await s.select("t2"); try await s.closePane(0, "w1")
        }
    }
}

@MainActor private final class Scripts {
    private(set) var all: [ContractValue] = []

    func callAsFunction(_ name: String, _ work: @MainActor (TabScript) async throws -> Void) async throws {
        let s = TabScript()
        try await work(s)
        all.append(["name": .string(name), "steps": .array(s.steps)])
    }
}

/// Calls chosen by a fixed seed, most of them possible at that moment and some not.
@MainActor private final class Walk {
    let s: TabScript, seed: UInt64
    var bits: UInt64, made = 0, windows = 2, turn: Int

    /// The start is far from that of the next seed: with the step of `next` as the factor each walk would be the one before it, one number later.
    init(_ s: TabScript, seed: UInt64) { (self.s, self.seed, bits, turn) = (s, seed, seed &* 0xD134_2543_DE82_EF95, Int(seed) * 5) }

    /// SplitMix64.
    func next(_ bound: Int) -> Int {
        bits &+= 0x9E37_79B9_7F4A_7C15
        var z = bits
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return Int((z ^ (z >> 31)) % UInt64(bound))
    }

    func chance(_ percent: Int) -> Bool { next(100) < percent }
    func any<T>(_ list: [T]) -> T? { list.isEmpty ? nil : list[next(list.count)] }

    func run() async throws {
        let profiles = [("personal", "Personal"), ("p1", "Work")]
        switch seed % 3 {
        case 0: try await s.launch(windows: [.init(name: "w1", tabs: [], panes: [nil])], profiles: profiles)
        case 1:
            try await s.launch(windows: [.init(name: "w1", tabs: ["a1", "a2", "a3", "a4"], panes: ["a2"])],
                               tabs: [.init(name: "a1", url: "a1", pinned: true, seen: 100_000), .init(name: "a2", url: "a2", seen: 10), .init(name: "a3", url: "a3", profile: "p1", seen: 90_000),
                                      .init(name: "a4", seen: 50_000, opener: "a2")], profiles: profiles)
        default:
            try await s.launch(windows: [.init(name: "w1", tabs: ["a1", "a2", "a3"], panes: ["a1", "a2"], focused: 1, splits: [("sa", ["a1", "a2"], 1)]), .init(name: "w2", tabs: ["a4"], panes: ["a4"], profile: "p1")],
                               tabs: [.init(name: "a1", url: "a1", seen: 30), .init(name: "a2", url: "a2", seen: 10), .init(name: "a3", url: "a3", seen: 90_000), .init(name: "a4", url: "a4", profile: "p1", seen: 5)],
                               profiles: profiles)
        }
        for n in 1...32 {
            try await call()
            if n % 8 == 0 {
                for _ in 1...4 { try await rare() }
                try await s.ask()
            }
        }
    }

    /// The calls that chance picks too seldom, in turn, so that every one of them is made often in all the walks together.
    func rare() async throws {
        let store = s.store
        let open = store.windows.flatMap { $0.tabIDs + $0.privateTabIDs }.map { s.tab($0) }
        let w = s.window(any(store.windows)!.id), t = any(open), other = any(open)
        turn += 1
        switch turn % 14 {
        case 0: if let t { try await s.closeOthers(t) }
        case 1: try await s.closePane(next(2), w, touching: chance(70))
        case 2: if let b = any(store.recentlyClosed) { try await s.reopen(s.batch(b.id), fallbackWindow: w, profile: nil, background: chance(40)) }
        case 3: windows += 1; try await s.onWindow("add_window", "w\(windows)"); if let t { try await s.move(t, to: next(4)) }
        case 4: try await s.onWindow("close_window", w)
        case 5: if let t { try await s.discard(t, refill: chance(60)) }
        case 6: try await s.wait(50_000); try await s.archive(.twelveHours, room: chance(30) ? 1 : nil)
        case 7: if let t, let other { made += 1; try await s.pair("q\(made)", t, other, focused: next(2), w, show: chance(50)) }
        case 8: if let into = any(store.windows) { try await s.onWindow("merge_window", w, into: s.window(into.id)) }
        case 9: try await s.relaunch()
        case 10: try await s.closeAll(w, private: chance(30), profile: nil)
        case 11: try await s.engine(inUse: t.map { [$0] } ?? [], waiting: other.map { [$0] } ?? [], holding: any(open).map { [$0] } ?? [])
        case 12: try await s.closeIdleEmpty(.twelveHours)
        default: if let t { try await s.thumbnail(t, next(5)) }
        }
    }

    /// Closes several tabs at once, those on screen most of the time: openers, neighbours, pairs beside the screen, pins, two profiles, private tabs and windows.
    func batches() async throws {
        let names = (1...12).map { "b\($0)" }
        try await s.launch(windows: [.init(name: "w1", tabs: Array(names[0..<9]), panes: ["b3"]), .init(name: "w2", tabs: Array(names[9...]), panes: ["b10"])], tabs: names.enumerated().map { n, t in
            .init(name: t, url: chance(90) ? t : nil, profile: chance(20) && n != 2 && n != 9 ? "p1" : "personal", pinned: n < 2, seen: 50, opener: chance(40) ? any(names) : nil)
        }, profiles: [("personal", "Personal"), ("p1", "Work")])
        for n in 1...4 { try await s.open("h\(n)", url: "h\(n)", in: "w1", opener: n > 1 && chance(50) ? "h1" : nil, background: true, private: true, profile: chance(30) ? "p1" : nil) }
        for _ in 1...5 {
            let w = chance(75) ? "w1" : "w2", hidden = w == "w1" && chance(35)
            func list() -> [String] { let own = s.store.window(s.id(w))!; return (hidden ? own.privateTabIDs : own.tabIDs).map { s.tab($0) } }
            for _ in 1...2 { if let l = any(list()), let r = any(list()) { made += 1; try await s.pair("q\(made)", l, r, focused: next(2), w, show: chance(35)) } }
            // A tab moved between two that are a pair off screen: they are brought together only when they show.
            if chance(70), let t = any(list()) { made += 1; try await s.open("t\(made)", url: "u\(made)", in: w, opener: t, background: chance(50)) }
            if chance(70), let t = any(list()) { try await s.move(t, to: next(8)) }
            if chance(80), let t = any(list()) { try await s.select(t, picking: chance(50)) }
            let own = s.store.window(s.id(w))!, shown = own.panes.compactMap { $0 }.map { s.tab($0) }
            var doomed = shown.filter { _ in chance(75) }
            for _ in 0...(1 + next(5)) { if let t = any(list()), !doomed.contains(t) { doomed.append(t) } }
            if chance(30), let t = any(s.store.windows.flatMap(\.tabIDs)).map({ s.tab($0) }), !doomed.contains(t) { doomed.append(t) }
            if doomed.count == 1 { doomed.append("nobody") }
            if chance(60) { doomed.sort { s.id($0).uuidString < s.id($1).uuidString } }
            try await s.wait(5); try await s.close(doomed)
            if chance(60) { try await s.reopenLast(window: chance(50) ? w : nil) }
        }
        try await s.ask()
    }

    func call() async throws {
        let store = s.store
        let open = store.windows.flatMap { $0.tabIDs + $0.privateTabIDs }.map { s.tab($0) }
        let w = s.window(any(store.windows)!.id), t = any(open), other = any(open)
        let split = any(store.windows.flatMap { w in w.splits.map { (s.split($0.id), s.window(w.id)) } })
        let shown = store.window(s.id(w))!.tabIDs.map { s.tab($0) }
        let profile = chance(30) ? any(store.profiles).map { s.profile($0.id) } : nil
        switch next(100) {
        case 0..<20:
            made += 1
            try await s.open("t\(made)", url: chance(80) ? "u\(made)" : nil, in: chance(50) ? w : nil, opener: chance(35) ? t : nil, background: chance(35), private: chance(20),
                             pane: chance(15) ? next(2) : nil, profile: profile)
        case 20..<33: if let t { try await s.select(t, pane: chance(25) ? next(2) : nil, picking: chance(40)) }
        case 33..<41: if let t { try await s.close(chance(35) ? [t, other!] : [t]) }
        case 41..<50: try await s.splitWindow(w, showing: chance(75) ? t : nil)
        case 50..<54: if chance(50) { try await s.focusPane(next(2), w) } else { try await s.closePane(next(2), w, touching: chance(70)) }
        case 54..<56: try await s.swapPanes(w)
        case 56..<61: if let split { try await s.onSplit(chance(50) ? "separate" : "swap_split", split.0, split.1) }
        case 61..<63: if let split { try await s.moveSplit(split.0, split.1, to: next(4), among: shown) }
        case 63..<66: if let t, let other { made += 1; try await s.pair("q\(made)", t, other, focused: next(2), w, show: chance(50)) }
        case 66..<70: if let t { try await s.move(t, to: next(5), among: chance(50) ? shown : nil) }
        case 70..<74: if let t { try await s.pin(t, chance(70)) }
        case 74..<75: if let t { try await s.thumbnail(t, chance(80) ? next(5) : nil) }
        case 75..<77: if let t { try await s.page(t, url: chance(85) ? "v\(next(9))" : nil, title: "T") }
        case 77..<83: if chance(60) { try await s.reopenLast(profile: profile, window: chance(50) ? w : nil) }
            else if let b = any(store.recentlyClosed) { try await s.reopen(s.batch(b.id), fallbackWindow: w, profile: profile, background: chance(40)) }
        case 83..<85: try await s.closeAll(w, private: chance(40), profile: profile)
        case 85..<87: if let t { try await s.closeOthers(t) }
        case 87..<90: try await s.fallback(w, private: chance(30), profile: profile)
        case 90..<92: if let t { try await s.discard(t, refill: chance(60)) }
        case 92..<94:
            if chance(70) { try await s.wait([5, 3600, 50_000, 90_000][next(4)]) } else { try await s.engine(inUse: t.map { [$0] } ?? [], waiting: other.map { [$0] } ?? [], holding: any(open).map { [$0] } ?? []) }
        case 94..<95: try await s.archive(chance(50) ? .twelveHours : .oneDay, room: chance(30) ? 1 : nil)
        case 95..<96: try await s.closeIdleEmpty(.twelveHours)
        case 96..<97: windows += 1; try await s.onWindow("add_window", "w\(windows)")
        case 97..<98: if let into = any(store.windows) { try await s.onWindow("merge_window", w, into: s.window(into.id)) }
        case 98..<99: try await s.onWindow("close_window", w)
        default: if chance(50) { try await s.relaunch() } else { try await s.deleteProfile("p1") }
        }
    }
}
