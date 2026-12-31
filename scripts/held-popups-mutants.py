#!/usr/bin/env python3
"""Breaks a rule of the pop-ups that were held back (docs/plan/02, 2.17), one by one, in a copy, and checks that its tests notice each (scripts/lib/mutants.py).
Arguments keep only the breaks whose name contains one of them. A build job."""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

HELD = "HeldPopups.kt"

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
    ("held: a frame's opens", HELD, "document.isMainFrame && !popup", "!popup"),
    ("held: a blob opens", HELD, 'document.isMainFrame && !popup.url.startsWith("blob:", ignoreCase = true)', "document.isMainFrame"),
    ("held: a blob in capitals opens", HELD, '"blob:", ignoreCase = true', '"blob:"'),
    ("held: a page behind opens one", HELD, "canOpen && isShown() && tab()", "canOpen && tab()"),
    ("held: a tab that is none opens one", HELD, "tab()?.mayOpen == true", "tab()?.mayOpen != false"),
    ("held: every site opens by itself", HELD, " && site in sites() &&", " &&"),
    ("held: an allowed site opens another", HELD, " && FaviconRules.siteKey(popup.url) == site", ""),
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
]

if __name__ == "__main__":
    sys.exit(mutants.main("held-popups-mutants", RULES, {HELD: ["HeldPopupsTests"]}, "engine/web", "testDebugUnitTest", only=["HeldPopupsTests"]))
