#!/usr/bin/env python3
"""Breaks a rule of the pages that other apps share, one by one, in a copy, and checks that its tests notice each (scripts/lib/mutants.py).
Arguments keep only the breaks whose name contains one of them. Runs on a test Mac."""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

PAGE, SAVES, INPUT = "SharedPage.kt", "ShareSaves.kt", "SharedInput.kt"

# Name, file, the line as it is, the line broken.
PAGES = [
    ("any address is kept", PAGE, "it.isWeb && ", ""),
    ("an address without a host is kept", PAGE, "!it.host.isNullOrEmpty() && ", ""),
    ("a long address is kept", PAGE, " && it.text.encodeToByteArray().size <= MAX_ADDRESS_BYTES", ""),
    ("the longest address is refused", PAGE, "size <= MAX", "size < MAX"),
    ("an address is measured before it is written out", PAGE, "it.text.encodeToByteArray().size <=", "address.encodeToByteArray().size <="),
    ("the address stays as it was given", PAGE, "SharedPage(share, web.text,", "SharedPage(share, address,"),
    ("a title keeps its spaces", PAGE, "title?.swiftTrimmed()?.ifEmpty", "title?.ifEmpty"),
    ("an empty title is one", PAGE, "?.ifEmpty { null }", ""),
    ("the time is finer than a database's", PAGE, "Instant.fromEpochMilliseconds(at.toEpochMilliseconds())", "at"),
    ("a share that comes back is a new one", PAGE, "SharedPage(share, web.text", "SharedPage(UUID.randomUUID().toString(), web.text"),
]
STORE = [
    ("a stored page is stored again", SAVES, "if (place !in stored(page.share)) {", "run {"),
    ("nothing is noted", SAVES, "            note(page.share, setOf(place))\n", ""),
    ("a page is noted before it is stored", SAVES, "        if (place !in stored(page.share)) {\n", "        if (place !in stored(page.share)) {\n            note(page.share, setOf(place))\n"),
    ("a page in one place is in both", SAVES, "if (place !in stored(page.share)) {", "if (stored(page.share).isEmpty()) {"),
    ("added is said too early", SAVES, "                database.makeDurable()\n", ""),
    ("an older note takes a newer one away", SAVES, "if (places.isNotEmpty()) stored.merge(share, places, Set<SharePlace>::plus)", "stored[share] = places"),
    ("a share that is over is kept", SAVES, "        val _ = stored.remove(share)\n", "        val _ = share\n"),
    ("a full disk is any failure", SAVES, "== ResultCode.FULL) ShareAnswer.DiskFull", "== ResultCode.FULL) ShareAnswer.Failed"),
    ("any failure is a full disk", SAVES, "ShareAnswer.DiskFull else ShareAnswer.Failed", "ShareAnswer.DiskFull else ShareAnswer.DiskFull"),
    ("two taps at once", SAVES, "turn.withLock {", "run {"),
    ("a closed screen cuts the save short", SAVES, "withContext(NonCancellable)", "withContext(kotlin.coroutines.EmptyCoroutineContext)"),
    ("the time is that of the tap", SAVES, "page.title, page.at)", "page.title, kotlin.time.Clock.System.now())"),
    ("the title is lost", SAVES, "database.addFavorite(page.url, page.title)", "database.addFavorite(page.url, null)"),
    ("a stored list is stored again", SAVES, "if (!lists.containsKey(share)) ", ""),
    ("a list that is over is kept", SAVES, "        val _ = lists.remove(share)\n", ""),
    ("a list that comes back is forgotten", SAVES, "        val _ = lists.putIfAbsent(share, stored)\n", "        val _ = stored\n"),
]

INPUTS = [
    ("spaces around an address make a text", INPUT, "val words = text.swiftTrimmed()", "val words = text"),
    ("a number before an address of a list stays", INPUT, "words.afterNumber() ?: words)", "words)"),
    ("a title that is the address is kept", INPUT, " && !sameText(it, url)", ""),
    ("an empty title is one", INPUT, "it.isNotEmpty() && ", ""),
    ("a title is not cut", INPUT, "?.firstCharacters(MAX_TITLE_CHARACTERS)", ""),
    ("one address of a list is a list", INPUT, "urls.size > 1", "urls.isNotEmpty()"),
    ("a text is not cut", INPUT, "if (text.length <= MAX_TEXT_POINTS) text else text.firstPoints(MAX_TEXT_POINTS)", "text"),
    ("a text is cut within a sign", INPUT, "substring(0, offsetByCodePoints(0, count))", "substring(0, count)"),
    ("a scheme of any case is a link", INPUT, '!text.startsWith("https:") && !text.startsWith("http:") || ', ""),
    ("an address with words after it is a link", INPUT, " || text.hasSwiftWhitespace()", ""),
    ("one address among words is a text", INPUT, "return onlyOneAmongWords(words)?.let(::named) ?: Text(", "return Text("),
    ("the first of two addresses is the link", INPUT, "ImportRules.favoriteKey(found)) return null", "ImportRules.favoriteKey(found)) return found"),
    ("one address twice is two", INPUT, "found != null && ImportRules.favoriteKey(url) != ImportRules.favoriteKey(found)", "found != null"),
    ("an address without a host is one", INPUT, "?.takeIf { HostDisplay.host(it) != null }", ""),
    ("the sentence's point is the address's", INPUT, "link(withoutWhatFollows(word.substring(start)))", "link(word.substring(start))"),
    ("a bracket of the address goes", INPUT, "')' -> round-- <= 0", "')' -> false"),
    ("a bracket of the sentence stays", INPUT, "')' -> round-- <= 0", "')' -> true"),
    ("an address is there twice", INPUT, "ImportRules.favoriteKey(url), url)", "\"${urls.size}\", url)"),
    ("an address without a path is another one", INPUT, "ImportRules.favoriteKey(url), url)", "url, url)"),
    ("any text before a point is a number", INPUT, "if (end > 0 && ", "if (end >= 0 && "),
    ("a host keeps its www", INPUT, '?.removePrefix("www.")', ""),
    ("the front page has a path", INPUT, "it.length > 1", "it.isNotEmpty()"),
]

if __name__ == "__main__":
    wanted = mutants.pick(INPUTS + PAGES + STORE)
    parts = [(INPUTS, INPUT, "SharedInputTests", "core/browser-core"), (PAGES, PAGE, "SharedPageTests", "core/browser-core"), (STORE, SAVES, "ShareSavesTests", "core/storage")]
    sys.exit(max(mutants.main("share-saves-mutants", breaks, {file: [tests]}, module=module, only=[f"*{tests}"]) for breaks, file, tests, module in parts if any(b in wanted for b in breaks)))
