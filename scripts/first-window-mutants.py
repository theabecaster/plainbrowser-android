#!/usr/bin/env python3
"""Breaks the rules of a window one by one, in a copy, and checks that the tests notice each: what it remembers and hands to Android, its first frame, the
hand-off of its keys, the claim of its tabs, the flows over them, the line of this start of the phone, Compose's values, and the lint for all of it (docs/plan/01, A1.3).

scripts/first-window-mutants.py [part of a name ...]

Runs in the job queue. It takes about half a minute for each rule, so ask for a part: "lint:", "core:", "phone:", "app:" or "compose:". Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

SOURCES, MEMORY, FRAME, KEYS, TABLE, PICTURE = "SourceRules.kt", "WindowMemory.kt", "FirstFrame.kt", "KeyHandOff.kt", "WindowTable.kt", "RecentsPicture.kt"
REGISTRY, FLOWS, START, TASKS, STATE, COVER, OWNER = "WindowRegistry.kt", "TabFlows.kt", "PhoneStart.kt", "OpenTasks.kt", "HostState.kt", "RecentsCover.kt", "SystemOwnerCheck.kt"

LINT = [
    ("lint: any class saves state", SOURCES, "if (path in savesByWindowState) emptyList()", "if (true) emptyList()"),
    ("lint: the window writes into the bundle itself", SOURCES, 'find(writesTheState, "WindowState alone writes what Android keeps of a window (2.3)") +', ""),
    ("lint: Compose stands anywhere", SOURCES, "if (path == COMPOSE_HOST) emptyList()", "if (true) emptyList()"),
    ("lint: a View collects a flow itself", SOURCES, 'if (!path.startsWith("ui/") || isAModel(code)) emptyList()', "if (path.isNotEmpty()) emptyList()"),
]
CORE = [
    ("core: a claim after the read forgets what its task had", TABLE, "if (claims[id]?.isUnbound != true) lastTasks", "lastTasks"),
    ("core: a new window is offered what its task had", TABLE, "if (claims[id]?.isUnbound != true) lastTasks", "if (id !in claims) lastTasks"),
    ("core: nobody looks for a closed window that is still named", TABLE, " ?: proof.since?.let { lastLook + maxOf(FixedChoices.windowGoneLook, lastLook - it) }", ""),
    ("core: a task that stays is looked for each second", TABLE, "maxOf(FixedChoices.windowGoneLook, lastLook - it)", "FixedChoices.windowGoneLook"),
    ("core: a picture before the ordinary screen is drawn", PICTURE, "afterNextFrame { if (screen == mine) permit() }", "permit()"),
    ("core: a picture of the private screen that came since", PICTURE, "if (screen == mine) permit()", "permit()"),
    ("core: a picture of a private screen", PICTURE, "            isAllowed = false\n            allow(false)", "            isAllowed = false"),
    ("core: cover: any reason covers", COVER, "reason !in LEAVING || ", ""),
    ("core: cover: Home does not", COVER, 'setOf("recentapps", "homekey")', 'setOf("recentapps")'),
    ("core: cover: Recents does not", COVER, 'setOf("recentapps", "homekey")', 'setOf("homekey")'),
    ("core: cover: the word covers the unused half of a split screen", COVER, "|| !isTopmost && !isUnderOurSheet", ""),
    ("core: cover: the word does not cover under a sheet of ours", COVER, "!isTopmost && !isUnderOurSheet", "!isTopmost"),
    ("core: cover: a word after the focus has gone is doubted", COVER, "hasLostFocus = !hasFocus", "hasLostFocus = false"),
    ("core: cover: an earlier word ends a later one", COVER, "if (mine == words && word == Word.Covers && !hasLostFocus)", "if (word == Word.Covers && !hasLostFocus)"),
    ("core: cover: Recents is open and the cover goes", COVER, "word == Word.Covers && !hasLostFocus", "word == Word.Covers"),
    ("core: cover: a word that nothing follows stays", COVER, "become(Word.Doubted) }", "Unit }"),
    ("core: cover: a word counts for ever", COVER, "if (mine == words && word == Word.Doubted) become(Word.None)", "Unit"),
    ("core: cover: a slow phone stays uncovered", COVER, "if (word == Word.Doubted) become(Word.Covers)", ""),
    ("core: cover: the focus alone covers", COVER, "if (word == Word.Doubted) become(Word.Covers)", "become(Word.Covers)"),
    ("core: cover: the focus comes back and it stays", COVER, "else if (hasLostFocus) become(Word.None)", ""),
    ("core: cover: the other half is in use and it stays", COVER, "!this.isTopmost && !isPaused) become(Word.None)", "false) become(Word.None)"),
    ("core: cover: it goes on the way out", COVER, "!this.isTopmost && !isPaused)", "!this.isTopmost)"),
    ("core: cover: a sheet of ours covers", COVER, "isPaused && !isUnderOurSheet", "isPaused"),
    ("core: cover: a pause does not cover", COVER, "|| isPaused && !isUnderOurSheet", ""),
    ("core: cover: the app chosen in a sheet of ours shows the page", COVER, "|| isStopped ||", "||"),
    ("core: cover: a sheet that was never seen counts for the next", COVER, "if (!isPaused) isUnderOurSheet = false", "Unit"),
    ("core: cover: the answer covers before the way back", COVER, "if (!isPaused) isUnderOurSheet = false", "isUnderOurSheet = false; update()"),
    ("core: cover: a sheet of ours counts for ever", COVER, "        isUnderOurSheet = false\n", ""),
    ("core: cover: the way back over a sheet leaves it", COVER, "        become(Word.None)\n    }\n\n    private fun become", "        update()\n    }\n\n    private fun become"),
    ("core: a private window saves its field", MEMORY, "if (isPrivate != false) return SavedWindow(id, isPrivate = true)", ""),
    ("core: an unknown mode is saved as regular", MEMORY, "if (isPrivate != false)", "if (isPrivate == true)"),
    ("core: a long text is saved", MEMORY, "in 1..FixedChoices.savedTextLimit", ">= 1"),
    ("core: an empty text is saved", MEMORY, "in 1..FixedChoices.savedTextLimit", "<= FixedChoices.savedTextLimit"),
    ("core: a private window restores a text", MEMORY, "if (!saved.isPrivate && saved.id", "if (saved.id"),
    ("core: what was saved replaces what is known", MEMORY, " && saved.id !in regular", ""),
    ("core: both modes share their values", MEMORY, "(if (isPrivate) secret else regular).getOrPut", "regular.getOrPut"),
    ("core: a closed window leaves its values", MEMORY, "                    regular -= window.id\n", ""),
    ("core: a closed window leaves its private values", MEMORY, "window.after == null || window.privateTabsChanged && window.after.privateTabIDs.isEmpty()", "window.after != null && window.privateTabsChanged && window.after.privateTabIDs.isEmpty()"),
    ("core: the last private tab leaves its values", MEMORY, "|| window.privateTabsChanged && window.after.privateTabIDs.isEmpty()", ""),
    ("core: any private tab takes the values along", MEMORY, "window.privateTabsChanged && window.after.privateTabIDs.isEmpty()", "window.privateTabsChanged"),
    ("core: the store before it still counts", MEMORY, "stop?.invoke()", ""),
    ("core: the frame runs nothing that waited", FRAME, "while (waiting.isNotEmpty()) waiting.removeFirst()()", ""),
    ("core: nothing waits for the frame", FRAME, "if (isDrawn) act() else waiting += act", "act()"),
    ("core: what waits runs before the frame counts", FRAME, "        isDrawn = true\n        while (waiting.isNotEmpty()) waiting.removeFirst()()", "        while (waiting.isNotEmpty()) waiting.removeFirst()()\n        isDrawn = true"),
    ("core: the keys go at once", KEYS, "        waiting = act\n        if (!isAsked) nextTurn { settle() }", "        act()"),
    ("core: a key does not run it", KEYS, "        waiting = null\n        act()\n        return true", "        return true"),
    ("core: it runs twice", KEYS, "        waiting = null\n        act()", "        act()"),
    ("core: each asks for a turn", KEYS, "if (!isAsked) nextTurn", "nextTurn"),
]
PHONE = [
    ("owner: an error is a yes", OWNER, "            else -> Answer.Failed", "            else -> Answer.Confirmed"),
    ("owner: who gives up is a yes", OWNER, "BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> Answer.Cancelled", "BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT -> Answer.Confirmed"),
    ("phone: any address names a window", TASKS, "address?.takeIf { it.startsWith(SCHEME) }", "address"),
    ("phone: a damaged address throws", TASKS, "runCatching { UUID.fromString(it.removePrefix(SCHEME)) }.getOrNull()", "UUID.fromString(it.removePrefix(SCHEME))"),
    ("phone: a text that is no line of the kernel counts", START, "UUID.fromString(source.readText().trim())", "source.readText().trim().also { check(it.isNotEmpty()) }"),
    ("phone: all processes share a line when none is there", START, "getOrElse { UUID.randomUUID() }", "getOrElse { UUID(0, 0) }"),
    ("phone: a line that cannot be read throws", START, "runCatching { UUID.fromString(source.readText().trim()) }.getOrElse { UUID.randomUUID() }", "UUID.fromString(source.readText().trim())"),
    ("phone: the answer changes", START, "private val line by lazy { runCatching { UUID.fromString(source.readText().trim()) }.getOrElse { UUID.randomUUID() }.toString() }",
     "private val line get() = runCatching { UUID.fromString(source.readText().trim()) }.getOrElse { UUID.randomUUID() }.toString()"),
]
APP = [
    ("app: a private screen outlives its last tab", REGISTRY, " || values !== memory.values(now.id, isPrivate)", ""),
    ("app: a window without a tab loses its mode", REGISTRY, "now.showsPrivate ?: (isPrivate && !(isSettled && now.id in cameBack))", "now.showsPrivate ?: false"),
    ("app: flows of windows that went pile up", FLOWS, "        if (change.windows.any { it.after == null }) windows.values.removeAll { it.get() == null }\n", ""),
    ("app: an old Activity takes the new one away", REGISTRY, "if (live[window] === activity) {", "run {"),
    ("app: a window that went is live", REGISTRY, "            live -= window\n", ""),
    ("app: another window's text comes along", REGISTRY, "saved?.takeIf { it.id == id }", "saved"),
    ("app: a window forgets what was saved", REGISTRY, "own?.let(memory::restore)", ""),
    ("app: a private window comes back as an ordinary one", REGISTRY, "mode(it, wasPrivate)", "mode(it, false)"),
    ("app: a window without a word is private", REGISTRY, "val wasPrivate = own?.isPrivate == true", "val wasPrivate = own?.isPrivate != false"),
    ("app: the tab in front does not decide the mode", REGISTRY, "store.window(id)?.let { mode(it, wasPrivate) } ?: wasPrivate", "wasPrivate"),
    ("app: the screen decides what is saved, not the store", REGISTRY, "it.showsPrivate ?: isPrivate", "isPrivate"),
    ("app: a window that is not there is saved as the screen says", REGISTRY, "store.window(window)?.let { it.showsPrivate ?: isPrivate }", "store.window(window)?.showsPrivate ?: isPrivate"),
    ("app: a claim opens the database", REGISTRY, "activity.getTaskId())\n        planLook()", "activity.getTaskId())\n        cameToFront()"),
    ("app: a window in front reads nothing", REGISTRY, "        look()\n        scope.launch { load() }", "        look()"),
    ("app: a window in front does not look", REGISTRY, "        look()\n        scope.launch { load() }", "        scope.launch { load() }"),
    ("app: leaving writes nothing", REGISTRY, "            tabs.flush()\n            planLook()", "            planLook()"),
    ("app: nobody looks a second time", REGISTRY, "            delay(due - now())\n            look()", "            delay(due - now())"),
    ("app: the memory stays with the store before", REGISTRY, "            memory.follow(it)\n", ""),
    ("app: the flows do not hear of the stored tabs", REGISTRY, "            flows.follow(it)\n", ""),
    ("app: a list repeats itself", FLOWS, ".orEmpty() }.distinctUntilChanged()", ".orEmpty() }"),
    ("app: a private list shows the ordinary one", FLOWS, "if (isPrivate) it?.privateTabIDs else it?.tabIDs", "it?.tabIDs"),
    ("app: the flows stay with the store before", FLOWS, "for ((id, flow) in windows) flow.get()?.value = next.window(id)", ""),
    ("app: the store before still speaks", FLOWS, "        stop()\n        store = next", "        store = next"),
    ("app: the next store is not heard", FLOWS, "stop = observe()\n        for", "for"),
]
COMPOSE = [
    ("compose: an Activity that ends takes the values along", STATE, "if (isEnding()) {", "if (false) {"),
    ("compose: each value that goes writes again", STATE, "                    isKept = true\n", ""),
    ("compose: any value that goes writes all", STATE, "if (isEnding()) {", "if (true) {"),
    ("compose: a host that leaves writes nothing", STATE, "        values?.keep(name, all.performSave().toMap(), of)\n", ""),
    ("compose: a host begins with nothing", STATE, "SaveableStateRegistry(values?.composed(name, of), ::mayBeKept)", "SaveableStateRegistry(null, ::mayBeKept)"),
    ("compose: another profile's values come", STATE, "toMap(), of)", "toMap(), null)"),
]
SETS = [
    (COMPOSE, {STATE: ["HostStateTests"]}, "ui/design-system-compose", "testDebugUnitTest", "ui/design-system-compose/src/main/kotlin/com/plainbrowser/ui/designsystem/compose/"),
    (LINT, {SOURCES: ["DependencyRulesTest"]}, "build-logic", "test", "build-logic/src/main/kotlin/"),
    (CORE, {TABLE: ["WindowTableTests", "WindowTableWalkTests", "StoredWindowRulesTests"], PICTURE: ["RecentsPictureTests"], COVER: ["RecentsCoverTests"],MEMORY: ["WindowMemoryTests"], FRAME: ["FirstFrameTests"], KEYS: ["KeyHandOffTests"]}, "core/browser-core", "test", None),
    (PHONE, {START: ["PhoneStartTests"], TASKS: ["OpenTasksTests"], OWNER: ["SystemOwnerCheckTests"]}, "platform/android", "testDebugUnitTest", None),
    (APP, {REGISTRY: ["WindowRegistryTests", "StoredWindowsTests"], FLOWS: ["TabFlowsTests"]}, "app", "testDevFullDebugUnitTest", None),
]
if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("first-window-mutants", rules, tests, module=module, task=task, sources=sources) for rules, tests, module, task, sources in chosen], default=1))
