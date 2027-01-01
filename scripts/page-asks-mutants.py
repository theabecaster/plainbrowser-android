#!/usr/bin/env python3
"""Breaks a rule of what pages ask for (docs/plan/02, step 7.18), one by one, in a copy, and checks that its tests notice each (scripts/lib/mutants.py).
Arguments keep only the breaks whose name contains one of them. A build job."""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

LINKS, FILES, MENU, SITE = "AppLinkRules.kt", "FileInputRules.kt", "LinkMenuRules.kt", "PermissionSite.kt"

# Name, file, the line as it is, the line broken.
RULES = [
    ("link: the person asked for Plain, and an app takes it", LINKS, "source != LinkSource.System && mayBelongToAnApp", "mayBelongToAnApp"),
    ("link: a script's link opens an app", LINKS, "isPersons && (page == null", "(page == null"),
    ("link: a link within the site opens an app", LINKS, "(page == null || host(page) != host(link))", "true"),
    ("link: a private tab's redirects are offered", LINKS, " && source != LinkSource.Card && !isPrivate", " && source != LinkSource.Card"),
    ("link: a card's redirects are offered", LINKS, " && source != LinkSource.Card && !isPrivate", " && !isPrivate"),
    ("link: Plain's own site leaves", LINKS, "!isPlainHost(host) && ", ""),
    ("link: a host that ends like Plain's is Plain's", LINKS, 'it.endsWith(".$PLAIN")', "it.endsWith(PLAIN)"),
    ("link: a search leaves", LINKS, " && !(searchEngine != null && isSearchPage(link, searchEngine))", ""),
    ("link: every page of the search engine is a search", LINKS, ' && (page.path.isEmpty() || page.path == "/")', ""),
    ("redirect: a form is offered", LINKS, '|| !(method ?: "GET").equals("GET", ignoreCase = true)', ""),
    ("redirect: the next load is offered too", LINKS, "!isOpen || !isSameLoad ||", "!isOpen ||"),
    ("redirect: offered twice", LINKS, "if (address in asked) return Hop.Pass", "if (address in asked) return Hop.Ask"),
    ("redirect: one too many", LINKS, "asked.size > FixedChoices", "asked.size - 1 > FixedChoices"),
    ("redirect: an end is no end", LINKS, "fun end() { isOpen = false }", "fun end() = Unit"),
    ("return: for ever", LINKS, "mark.elapsedNow() < FixedChoices.appLinkReturnWindow", "true"),
    ("return: never", LINKS, "taken[host] = clock.markNow()", "Unit"),
    ("file: Plain's own files go to a page", FILES, "own.none { it.equals(provider, ignoreCase = true) }", "true"),
    ("file: an own name in large letters", FILES, "it.equals(provider, ignoreCase = true)", "it == provider"),
    ("file: another user hides an own name", FILES, "authority.substringAfterLast('@')", "authority"),
    ("file: an own name in code", FILES, "percentDecoded(address.removePrefix(\"content://\").takeWhile { it !in \"/\\\\?#\" }) ?: return false", "address.removePrefix(\"content://\").takeWhile { it !in \"/\\\\?#\" }"),
    ("file: a sign that nobody sees", FILES, "if (authority.any { it <= ' ' || it == '\\u007f' }) return false", ""),
    ("file: any kind of address", FILES, 'if (!address.startsWith("content://")) return false', ""),
    ("file: the good ones of a bad answer", FILES, "        if (good.size != given.distinct().size) return emptyList()\n", ""),
    ("file: many for an input that takes one", FILES, "good.take(1)", "good"),
    ("file: the camera's own is refused", FILES, "it == camera || ", ""),
    ("file: an unknown ending hides the rest", FILES, "?: return listOf(ALL)", '?: "x/unknown"'),
    ("file: no camera for a page that wants it now", FILES, "if (ask.isCapture) FileChooser.Camera", "if (false) FileChooser.Camera"),
    ("menu: a private page offers a private tab", MENU, ".takeIf { !isPrivate }", ""),
    ("menu: a pane that is not there", MENU, ".takeIf { hasOtherPane }", ""),
    ("menu: a mail address opens in a tab", MENU, "if (isWeb) add(\n", "if (true) add(\n"),
    ("menu: a mail address is a file", MENU, "if (isWeb) add(listOf(LinkMenuItem.DownloadFile))", "add(listOf(LinkMenuItem.DownloadFile))"),
    ("menu: a mail address has a preview", MENU, "element.link != null && OutsideLinks.kind(element.link) == OutsideLinks.Kind.Web", "element.link != null"),
    ("menu: a picture that only the page knows", MENU, 'setOf("http", "https", "data")', 'setOf("http", "https", "data", "blob")'),
    ("site: the frame is named", SITE, "return page?.let(::origin)", "return origin(asker)"),
    ("site: any frame may ask", SITE, "        if (origin(asker) == null) return null\n", ""),
    ("site: an open page may ask", SITE, "if (!isSecure && !isThisPhone(host)) return null", ""),
    ("site: a name in front of the host", SITE, " && !it.hasUser", ""),
    ("site: the usual port is said", SITE, "?.takeIf { it != if (isSecure) 443L else 80L }", ""),
]

NOTICE = "SystemAccessRules.kt"
PHONE = [
    ("notice: a first no is a last one", NOTICE, "get() = this == AccessState.DENIED_FOR_GOOD", "get() = this == AccessState.DENIED || this == AccessState.DENIED_FOR_GOOD"),
    ("notice: names what is allowed", NOTICE, "asked.distinct().filter { state(it).isBlocked }", "asked.distinct()"),
    ("notice: settings that cannot help", NOTICE, "AccessNotice(line(restricted, RESTRICTED), opensSettings = false)", "AccessNotice(line(restricted, RESTRICTED), opensSettings = true)"),
    ("notice: once and never again", NOTICE, "told.removeAll { it.feature in features }", "Unit"),
    ("notice: every time", NOTICE, "told += blocked(asked, site, state)", "Unit"),
    ("row: a site that never asked", NOTICE, "remembered == null && !(askedWhileOff && state.isBlocked) -> null", "remembered == null && !askedWhileOff -> null"),
]

PERMISSIONS, ASKS, SHELL, LEADING, PICTURES, SLOT, TRY, WAYS = "SitePermissions.kt", "PageAsks.kt", "TabShell.kt", "LeadingLoad.kt", "PagePictures.kt", "PageSlot.kt", "HttpsTry.kt", "LoadAddresses.kt"
ENGINE = [
    ("ask: no answer is kept as a no", PERMISSIONS, "if (said != null) try { answers.remember(said,", "if (true) try { answers.remember(said == true,"),
    ("ask: a stored no is asked again", PERMISSIONS, "if (request.permissions.any { known[it] == false }) return false", ""),
    ("ask: what was deleted counts", PERMISSIONS, "if (clears != answers.clears()) continue", ""),
    ("ask: by a page that nobody sees", PERMISSIONS, "            if (!request.isShown()) return false\n            val key", "            val key"),
    ("ask: Android's by a page that nobody sees", PERMISSIONS, "        if (!request.isShown()) return false\n        phone.ask", "        phone.ask"),
    ("ask: two at once", PERMISSIONS, "val others = open[key]", "val others: Question? = null"),
    ("ask: a yes to one is a yes to both", PERMISSIONS, "said == true && question.permissions == unknown ->", "said == true ->"),
    ("ask: a no to one is asked about again", PERMISSIONS, "said == false && question.permissions.any { it in unknown } -> return false", "said == false && question.permissions.any { it in unknown } -> Unit"),
    ("ask: a no to one is a no to all", PERMISSIONS, "said == false && question.permissions.any { it in unknown } ->", "said == false ->"),
    ("ask: a page of an ended private session gets a yes", PERMISSIONS, " && !(request.isPrivate && began != session)", ""),
    ("ask: a yes to a page that has left the screen", PERMISSIONS, "decide(request) && request.isShown() &&", "decide(request) &&"),
    ("ask: a page that left during its question gets a no", PERMISSIONS, "!request.isShown() -> request.untilShown()", "!request.isShown() -> return false"),
    ("ask: a question that nobody sees stays open", ASKS, "if (one.question is PageQuestion.SignIn) waiting += one", "if (one.question is PageQuestion.SignIn || one.question is PageQuestion.Allows) waiting += one"),
    ("file: a page goes under its picker", SLOT, " && tab?.opener != null || hasPicker", " && tab?.opener != null"),
    ("ask: Android's no is a yes", PERMISSIONS, "now.values.all { it == AccessState.ALLOWED } || refused(request, now)", "true"),
    ("ask: private answers reach the disk", PERMISSIONS, "if (isPrivate) private else regular", "regular"),
    ("ask: private answers outlive the session", PERMISSIONS, "        private.answers.clear()\n", ""),
    ("ask: a notice that nobody saw counts", PERMISSIONS, "&& tell(request.tab, notice)) kept.told", "&& (tell(request.tab, notice) || true)) kept.told"),
    ("ask: the page goes and hears nothing", PERMISSIONS, "            end(false)\n            job.cancel()", "            job.cancel()"),
    ("link: an app that took it leaves its redirects", SHELL, "return false\n        tab.redirects = null\n", "return false\n"),
    ("link: the tap outlives its link", SHELL, "        if (isPersons) gate.spend()\n", ""),
    ("link: any load's redirects", SHELL, 'hop(address, "GET", isSameLoad)', 'hop(address, "GET", isSameLoad = true)'),
    ("link: a page that nobody sees leaves its redirects", SHELL, "        tab?.redirects = null\n", "        shown()?.redirects = null\n"),
    ("link: a try is another link", TRY, " || tried?.let { isSame(it, address) } == true", ""),
    ("way: the end of one is the end of all", WAYS, "loads.subList(0, loads.indexOfFirst { bare(address) in it.addresses } + 1).clear()", "loads.clear()"),
    ("way: of two the newer ends", WAYS, "loads.indexOfFirst {", "loads.indexOfLast {"),
    ("way: what is older stays", WAYS, "loads.subList(0, loads.indexOfFirst { bare(address) in it.addresses } + 1).clear()", "loads.indexOfFirst { bare(address) in it.addresses }.let { if (it >= 0) loads.removeAt(it) }"),
    ("way: every request is a load of its own", WAYS, "loads.firstOrNull { !it.isRequested && it.addresses.first() == bare(address) } ?: ", ""),
    ("way: a request belongs to one that has gone out", WAYS, "!it.isRequested && ", ""),
    ("way: a form's redirect is all of it", WAYS, "?: Load(bare(address)).also { loads += it }", "?: Load(bare(address))"),
    ("way: a place in a page is another page", WAYS, "address.substringBefore('#')", "address"),
    ("try: a redirect before its start is no answer", TRY, "else if (isSameLoad || open.navigation != null) over()", "else if (open.navigation != null) over()"),
    ("try: any redirect is its answer", TRY, "else if (isSameLoad || open.navigation != null) over()", "else over()"),
    ("try: sent on, it is another page", TRY, " || address in sentOn } == true", " } == true"),
    ("try: a form's redirect is its own", TRY, "if (tried != null && isSameLoad) sentOn", "if (tried != null) sentOn"),
    ("try: sent there for ever", TRY, "        tried = null\n        sentOn.clear()\n", "        tried = null\n"),
    ("link: what comes in place is no link", LEADING, "|| address in link\n", "|| !isByApp && address in link\n"),
    ("link: over, and still under way", LEADING, "if (navigation === own) own = null", "Unit"),
    ("link: a form in its place is it", LEADING, "isOwn = isByApp && isAsked || address in link", "isOwn = isByApp && isAsked || link.isNotEmpty()"),
    ("link: a reload is a load", LEADING, "isOwn = isByApp && isAsked ||", "isOwn = isByApp ||"),
    ("link: told after its start", LEADING, "if (begun != null) own = begun else link += address", "link += address"),
    ("link: a redirect before its start is another load", LEADING, "own != null || isAsked || link.isNotEmpty()", "own != null || isAsked"),
    ("link: a redirect of the app before its start", LEADING, "own != null || isAsked || link.isNotEmpty()", "own != null || link.isNotEmpty()"),
    ("link: a start is told as it set out", LEADING, "        if (link.isNotEmpty()) link += address\n", ""),
    ("link: any redirect is one of a link", LEADING, "if (link.isNotEmpty()) link += address", "link += address"),
    ("picture: any size in the page", PICTURES, "        if ((if (isBase64) length / 4 * 3 - 2 else length) > limit) return null\n", ""),
    ("picture: percent signs count", PICTURES, " - 2L * body.count { it == '%' }", ".toLong()"),
    ("picture: on the main thread", PICTURES, "withContext(Dispatchers.IO)", "withContext(Dispatchers.Unconfined)"),
    ("picture: a page of a fault", PICTURES, "if (answer.status in 200..299)", "if (true)"),
    ("picture: words in another script", PICTURES, "String(body.toByteArray(), Charsets.ISO_8859_1)", "body"),
    ("picture: the site's word counts", PICTURES, "begun(bytes) ?: said?.substringBefore(';')?.trim()?.lowercase()", "said?.substringBefore(';')?.trim()?.lowercase()?.ifEmpty { null } ?: begun(bytes)"),
    ("file: the camera's picture stays", ASKS, "        files.toList().also { files.clear() }.forEach { it() }\n", ""),
    ("file: a picture that came too late stays", ASKS, "if (isWanted) files += it.forget else it.forget()", "if (isWanted) files += it.forget"),
    ("file: the chooser ends its own question", ASKS, "            if (one.question is PageQuestion.Files) continue\n", ""),
    ("ask: a page that has gone still asks", ASKS, "        wishes.toList().forEach { it() }\n", ""),
]

APPS, WINDOWS = "AppLinks.kt", "WindowRegistry.kt"
APP = [
    ("app: a link that came back leaves again", APPS, "        source == LinkSource.OtherApp && link in returns -> Arrival.Page\n", ""),
    ("app: what an app took is not known", APPS, ".also { if (it) returns.took(link) }", ""),
    ("app: a tab beside the app", WINDOWS, "AppLinks.Arrival.App -> return\n", "AppLinks.Arrival.App -> Unit\n"),
    ("app: a kept link leaves", WINDOWS, "if (!wasKept) when", "when"),
    ("app: a kept link leaves from its own window", WINDOWS, "if (delivery.id in store.tabs) { if (!isCovered)", "if (delivery.id in store.tabs && !wasKept) { if (!isCovered)"),
]

FAILURES = "WebViewFailures.kt"
WEBVIEW = [
    ("network: the engine's word is not known", FAILURES, '    "LOCAL_NETWORK_PERMISSION_MISSING" -> LoadFailure.LocalNetwork\n', ""),
    ("network: a local name is only not found", FAILURES, "&& !mayUseLocalNetwork()) LoadFailure.LocalNetwork else failure", "&& !mayUseLocalNetwork()) failure else failure"),
    ("network: asked although it is allowed", FAILURES, " && !mayUseLocalNetwork())", ")"),
]

RULE_TESTS = {LINKS: ["AppLinkRulesTests"], FILES: ["FileInputRulesTests"], MENU: ["LinkMenuRulesTests"], SITE: ["PermissionSiteTests"]}
ENGINE_TESTS = {PERMISSIONS: ["SitePermissionsTests", "PageAsksTests"], ASKS: ["PageAsksTests", "SitePermissionsTests"], SLOT: ["PageAsksTests"], TRY: ["HttpsTryTests"], WAYS: ["LoadAddressesTests"], SHELL: ["PageExitsTests"], LEADING: ["LeadingLoadTests"], PICTURES: ["LinkMenuTests"]}
SETS = [
    (RULES, RULE_TESTS, "core/browser-core", "test", ["AppLinkRulesTests", "FileInputRulesTests", "LinkMenuRulesTests", "PermissionSiteTests"]),
    (PHONE, {NOTICE: ["SystemAccessRulesTests"]}, "platform/android", "testDebugUnitTest", ["SystemAccessRulesTests"]),
    (ENGINE, ENGINE_TESTS, "engine/web", "testDebugUnitTest", ["SitePermissionsTests", "PageAsksTests", "PageExitsTests", "LeadingLoadTests", "LinkMenuTests", "HttpsTryTests", "LoadAddressesTests"]),
    (WEBVIEW, {FAILURES: ["WebViewFailuresTests"]}, "engine/web-webview", "testDebugUnitTest", ["WebViewFailuresTests"]),
    (APP, {APPS: ["CommandTests"], WINDOWS: ["CommandTests"]}, "app", "testDevBrowserDebugUnitTest", ["CommandTests"]),
]

if __name__ == "__main__":
    # A set of which no name was asked for has nothing to do.
    chosen = [s for s in SETS if not sys.argv[1:] or any(word in rule[0] for rule in s[0] for word in sys.argv[1:])]
    sys.exit(max([mutants.main("page-asks-mutants", rules, tests, module, task, only=only) for rules, tests, module, task, only in chosen], default=1))
