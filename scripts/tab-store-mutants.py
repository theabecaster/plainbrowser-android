#!/usr/bin/env python3
"""Breaks the tab store's rules one by one, in a copy, and checks that the tests of :core:browser-core notice each.

scripts/tab-store-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

STORE, SAVED, TEXT, SPLITS, BATCH, MODEL = (
    "TabStore.kt", "SavedSession.kt", "SwiftText.kt", "SplitsJson.kt", "BatchWindow.kt", "TabModel.kt")

# Name, file, the line as it is, the line broken.
BREAKS = [
    # Reading a saved session
    ("a private tab is restored from a session", STORE, "if (!entry.isPrivate && entry.profileID in known)", "if (entry.profileID in known)"),
    ("a tab of a deleted profile is restored", STORE, "if (!entry.isPrivate && entry.profileID in known)", "if (!entry.isPrivate)"),
    ("a private closed tab is restored", STORE, "{ !it.isPrivate && it.profileID in known }", "{ it.profileID in known }"),
    ("a tab two windows list is in both", STORE, "if (id !in entriesByID || id in windowOfTab) continue", "if (id !in entriesByID) continue"),
    ("a session's splits stay the caller's", STORE, "TabSplit(it.id, it.tabs.toList(), it.focused)", "it"),
    ("a tab no window lists is lost", STORE, "read[0] = read[0].copy(tabIDs = read[0].tabIDs + unplaced)", ""),
    # Saving one
    ("a private tab is saved", SAVED, "if (entry == null || entry.isPrivate) hides = true else open += entry", "if (entry == null) hides = true else open += entry"),
    ("a private pane is saved", SAVED, "window.panes.map { if (isPrivate(it)) null else it }", "window.panes"),
    ("a private split is saved", SAVED, "window.splits.filter { it.tabs.none(::isPrivate) }", "window.splits"),
    ("a private closed tab is saved", SAVED, "batch.tabs.filterNot { it.entry.isPrivate }", "batch.tabs"),
    # Opening
    ("an open id is taken twice", STORE, 'require(id !in entriesByID) { "the tab $id is open" }', ""),
    ("a new tab splits a pair", STORE, "if (place < list.size && isSplitPair(openerAt)) place++", ""),
    ("a new tab stands before pinned ones", STORE, "return if (isPrivate) place else maxOf(place, pinnedCount(list))", "return place"),
    ("a private page's child is not private", STORE, "val private = isPrivate || openerEntry?.isPrivate == true", "val private = isPrivate"),
    ("a late popup moves the window's profile", STORE, "val behind = inBackground || (!private && profileID != shownProfile && profile != profileID)", "val behind = inBackground"),
    # Closing and reopening
    ("a half closed alone comes back in its pane", STORE, "if (split != null && whole == null && !keepsPaneAlone) -1", "if (false) -1"),
    ("an empty tab joins the closed batch", STORE, "if (entry.isPrivate || entry.url == null) continue\n            val index = indexOf(id)", "if (entry.isPrivate) continue\n            val index = indexOf(id)"),
    ("a batch is not in window order", STORE, "compareBy<ClosedTab> { plan.indexOf(it.windowID) }.thenBy { it.index }", "compareBy<ClosedTab> { it.index }"),
    ("each closing tab looks through every split", STORE, "else plan.splits(index)[id]", "else splitsOf(window)[id]"),
    ("each closing tab looks through every window", STORE, "else plan.indexOfWindowWith(id)\n", "else indexOfWindowWith(id)\n"),
    ("a reopened tab stands one place early", STORE, "if (previous >= 0) previous + 1 else", "if (previous >= 0) previous else"),
    ("Close All closes pinned tabs", STORE, "if (isPrivate || !keepsAsPinned(it)) ids += it.id", "ids += it.id"),
    ("a batch shows the previous tab, not the next", BATCH, "if (after != NONE) nodes[after] else if (before != NONE) nodes[before] else null", "if (before != NONE) nodes[before] else if (after != NONE) nodes[after] else null"),
    ("a batch gives a pane another profile's tab", BATCH, "(closing.isPrivate || entry.profileID == closing.profileID)", "true"),
    # Moving, splits
    ("a moved tab ignores the pinned group", STORE, "if (entry.isPinned) minOf(to, it) else maxOf(to, it)", "to"),
    ("two profiles share a split", STORE, "return a.isPrivate == b.isPrivate && (a.isPrivate || a.profileID == b.profileID)", "return a.isPrivate == b.isPrivate"),
    ("a private tab shares a split with another", STORE, "return a.isPrivate == b.isPrivate && (a.isPrivate || a.profileID == b.profileID)", "return a.profileID == b.profileID"),
    ("a split's id is not looked at", STORE, "split.tabs.none { it in used } &&\n                    ids.add(split.id)", "split.tabs.none { it in used }"),
    # Archive
    ("a pinned tab is archived", STORE, "if (entry.isPrivate || entry.isPinned || id in visible", "if (entry.isPrivate || id in visible"),
    ("the archive takes more than its room", STORE, "if (archived.size >= room) break", ""),
    ("a tab in use is archived", STORE, "!after.isDue(entry.lastActiveAt, date) || isTabInUse(id)) continue", "!after.isDue(entry.lastActiveAt, date)) continue"),
    ("a pruned tab comes back", STORE, "it != null && archivedAt < it }", "false }"),
    ("a row archived at the moment of a clear comes back", STORE, "it != null && archivedAt <= it }", "it != null && archivedAt < it }"),
    ("the writer gets the caller's list", STORE, "val gone = ids.toList()", "val gone = ids"),
    ("a deleted tab comes back", STORE, "leftArchive += gone", ""),
    ("a tab is due one moment late", MODEL, "now - lastActive >= it", "now - lastActive > it"),
    # Profiles and names
    ("a profile too many", STORE, "profiles.size < FixedChoices.maxProfiles", "profiles.size <= FixedChoices.maxProfiles"),
    ("two spellings are two names", TEXT, "return a.inOneSpelling() == b.inOneSpelling()", "return false"),
    ("two spellings have two keys", TEXT, "return out.toString().inOneSpelling()\n}\n\nprivate fun losesAccent", "return out.toString()\n}\n\nprivate fun losesAccent"),
    ("a mark on a foreign letter goes from the key", TEXT, "if (!everyMark && !marksGo", "if (false && !marksGo"),
    ("a mark on a foreign letter makes another name", TEXT, "if (!everyMark && !marksGo", "if (!marksGo"),
    ("search takes two spellings for two words", "OpenTabSearch.kt", "words(text).map { it.inOneSpelling() }", "words(text)"),
    ("the first profile has any id", STORE, "?: Profile(Profile.defaultID, personalName)", "?: Profile(name = personalName)"),
    ("a split's half is rounded", SPLITS, "return text.toLongOrNull()", "return text.toDouble().toLong()"),
    # Observers and the thread
    ("a removed observer still hears", STORE, "if (subscription.isActive) runCatching", "runCatching"),
    ("an observer's failure is swallowed", STORE, "for (failure in failures) thread.uncaughtExceptionHandler.uncaughtException(thread, failure)", ""),
    ("any thread may use the store", STORE, "check(current === thread)", "check(current === thread || true)"),
    ("a change inside an observer jumps the queue", STORE, "if (isDelivering || undelivered.isEmpty()) return", "if (undelivered.isEmpty()) return"),
]

TABS = [
    "TabStoreTests", "TabStoreAndroidTests", "TabStoreBorderTests", "TabStoreEdgeTests", "TabStoreProfilesTests", "TabStoreTraceTests", "TabSplitTests",
    "TabFallbackTests", "TabCloseCostTests", "PhantomTabTests", "ContractRulesTests",
]
# Which classes test the rules of a file.
TESTS = {STORE: TABS, SAVED: TABS, SPLITS: TABS, BATCH: TABS, MODEL: TABS, TEXT: TABS + ["OpenTabSearchTests"], "OpenTabSearch.kt": ["OpenTabSearchTests", "TabStoreBorderTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("tab-store-mutants", BREAKS, TESTS))
