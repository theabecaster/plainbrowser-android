#!/usr/bin/env python3
"""Breaks a rule of the pop-ups that were held back (docs/plan/02, 2.17), one by one, in a copy, and checks that its tests notice each (scripts/lib/mutants.py).
Arguments keep only the breaks whose name contains one of them. A build job."""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

HELD, LISTS, SLOT, TAB, POOL = "HeldPopups.kt", "SiteList.kt", "PageSlot.kt", "EngineTab.kt", "EnginePool.kt"
WIRED = ["PageHeldWindowsTests"]

# Name, file, the line as it is, the line broken.
RULES = [
    ("held: a child of one that opened by itself does so too", HELD, "!isByItself && opened", "opened"),
    ("held: a tab opens without end", HELD, "opened < FixedChoices.popupsOpenedPerTab", "opened >= 0"),
    ("held: a tab opens one too many", HELD, "opened < FixedChoices.popupsOpenedPerTab", "opened <= FixedChoices.popupsOpenedPerTab"),
    ("held: what opens is not counted in the tab", HELD, "tab()?.opens()", "tab()?.mayOpen"),
    ("held: Open works for ever", HELD, "if (notice !== this) return false\n            notice = null", "if (notice === null) return false"),
    ("held: Open twice", HELD, "            notice = null\n            Signposter", "            Signposter"),
    ("held: Allow of a page that is gone", HELD, "if (notice !== this) return false\n            sites()", "sites()"),
    ("held: Allow remembers nothing", HELD, "            sites().set(site, true)\n", ""),
    ("held: Allow is offered to an allowed site", HELD, "site !in sites()", "true"),
    ("held: a late word of the page before", HELD, "if (document.isMainFrame && document !== page.document) return", "Unit"),
    ("held: a frame's opens", HELD, "document.isMainFrame && WEB", "WEB"),
    ("held: a blob opens", HELD, "document.isMainFrame && WEB.any { popup.url.startsWith(it, ignoreCase = true) }", "document.isMainFrame"),
    ("held: a page behind opens one", HELD, "canOpen && isShown() && tab()", "canOpen && tab()"),
    ("held: a tab that is none opens one", HELD, "tab()?.mayOpen == true", "tab()?.mayOpen != false"),
    ("held: every site opens by itself", HELD, " && site in sites() && (", " && ("),
    ("held: a page behind tells", HELD, "canOpen && isShown() && tell", "canOpen && tell"),
    ("held: a frame's is told", HELD, "val isTold = canOpen && ", "val isTold = "),
    ("held: the old notice stays", HELD, "        drop()\n        new.takeAway", "        new.takeAway"),
    ("held: the old notice goes also when the new one has no place", HELD, "val takeAway = shows(new) ?: return false\n        drop()", "drop()\n        val takeAway = shows(new) ?: return false"),
    ("held: the new notice cannot be taken away", HELD, "        new.takeAway = takeAway\n", ""),
    ("held: each one is told", HELD, "        page.popups.didTell()\n", ""),
    ("held: a tap is not heard", HELD, "page?.popups?.userTapped(start.elapsedNow())", "Unit"),
    ("held: a frame begins a page", HELD, "        if (!document.isMainFrame) return\n", ""),
    ("held: the next page keeps the notice", HELD, "        drop()\n        page = Page(document)", "        page = Page(document)"),
    ("held: the end of an older page ends this one", HELD, "if (document === page?.document) pageHasGone()", "if (document.isMainFrame) pageHasGone()"),
    ("held: the end of a page is not heard", HELD, "if (document === page?.document) pageHasGone()", "Unit"),
    ("held: a dead page keeps the notice", HELD, "        drop()\n        page = null", "        page = null"),
    ("held: a dead page still counts", HELD, "        drop()\n        page = null", "        drop()"),
    ("held: a change of tab keeps it", HELD, "fun disappeared() = drop()", "fun disappeared() = Unit"),
    ("held: the notice stays on the screen", HELD, "        old.takeAway()\n", ""),
    ("held: an allowed site opens only its own", HELD, "FixedChoices.popupsLeadAnywhere || ", ""),
    ("held: small letters only", HELD, "popup.url.startsWith(it, ignoreCase = true)", "popup.url.startsWith(it)"),
    ("sites: a private choice is written", LISTS, "if (isPrivate) private else stored", "stored"),
    ("sites: a private tab knows no stored one", LISTS, "chosen[site] ?: (site in stored)", "chosen[site] == true"),
    ("sites: the stored one goes over a private one", LISTS, "chosen[site] ?: (site in stored)", "site in stored || chosen[site] == true"),
    ("sites: a private choice outlives its session", LISTS, "fun privateSessionEnded() = chosen.clear()", "fun privateSessionEnded() = Unit"),
    ("slot: a window that nobody sees counts as seen", SLOT, " && window?.isSeen == true", ""),
    ("slot: a page goes and nobody hears it", SLOT, "= popups.ended(document)", "= Unit"),
    ("slot: a page behind keeps its notice", SLOT, "                popups.disappeared()\n", ""),
    ("slot: a tap is not heard", SLOT, "        popups.tapped()\n", ""),
    ("slot: a private tab's go to the stored list", SLOT, "popupSites.of(tab?.isPrivate == true)", "popupSites.of(false)"),
    ("slot: one that opens by itself is the person's wish", SLOT, "tab?.isNobodys == true ->", "false ->"),
    ("slot: it stays nobody's once its page is there", SLOT, "            tab.isNobodys = false\n", ""),
    ("tab: it stays nobody's when the person asks", TAB, "        isNobodys = false\n", ""),
    ("pool: the session's sites stay", POOL, "        shell.popupSites.privateSessionEnded()\n", ""),
    ("pool: a tab without a place is loaded", POOL, "if (!shell.opened(child, opener)) return close(child)\n        // Now", "val _ = shell.opened(child, opener)\n        // Now"),
    ("pool: Open opens one that is nobody's", POOL, "opener = opener.id, isByItself = isByItself)", "opener = opener.id, isByItself = true)"),
]

if __name__ == "__main__":
    sys.exit(mutants.main("held-popups-mutants", RULES, {HELD: ["HeldPopupsTests"], LISTS: ["SiteListsTests"], SLOT: WIRED, TAB: WIRED, POOL: WIRED}, "engine/web", "testDebugUnitTest", only=["HeldPopupsTests", "SiteListsTests", *WIRED]))
