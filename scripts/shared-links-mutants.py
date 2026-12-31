#!/usr/bin/env python3
"""Breaks the rules of Plain's links and rows one by one, in a copy, and checks that the tests of :core:shared notice each.

scripts/shared-links-mutants.py [part of a name ...]

Runs in the job queue. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (link, text, row), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

LINK, TEXT, ROW = "PlainLink.kt", "LinkText.kt", "PlainRow.kt"

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("link: any scheme is the build's", LINK, "?.takeIf { it.startsWith(DEFAULT_SCHEME) }", ""),
    ("link: the build's scheme keeps its case", LINK, "flavorScheme?.lowercase()?", "flavorScheme?"),
    ("link: another flavor's link is taken", LINK, "if (!parts.scheme.equals(scheme, ignoreCase = true)) return null", "if (!parts.scheme.startsWith(DEFAULT_SCHEME, ignoreCase = true)) return null"),
    ("link: the scheme's case counts", LINK, "parts.scheme.equals(scheme, ignoreCase = true)", "parts.scheme.equals(scheme)"),
    ("link: the host's case counts", LINK, "parts.host?.lowercase()", "parts.host"),
    ("link: a web page comes from Plain", LINK, "PlainCommand.Open(parts.text, LinkOrigin.OtherApp)", "PlainCommand.Open(parts.text, LinkOrigin.System)"),
    ("link: a countdown is written as a chat", LINK, "if (command.countdownKey != null) null else buildString", "buildString"),
    ("link: no words is a search", LINK, "if (words.isEmpty()) PlainCommand.FocusSearch else ", ""),
    ("link: words are not trimmed", LINK, ".trim(::isTrimmed)", ""),
    ("link: the space without a width stays", LINK, "c == '\\u200B' || ", ""),
    ("link: the next-line character stays", LINK, "c == '\\u0085' || ", ""),
    ("link: any scheme opens", LINK, "if (!page.isWebPage) return null", ""),
    ("link: the tests' mark counts everywhere", LINK, "isDebugBuild && ", ""),
    ("link: the tests' mark never counts", LINK, "isDebugBuild && parts.value(\"from\") == \"app\"", "false"),
    ("link: any text names a chat", LINK, "parts.value(\"c\")?.takeIf(::isID)", "parts.value(\"c\")"),
    ("link: a damaged tag refuses the chat", LINK, "!isTag(tag)) return PlainCommand.OpenMessages", "!isTag(tag)) return null"),
    ("link: a damaged tag is taken", LINK, " || tag != null && !isTag(tag)", ""),
    ("link: a tag that cannot be read is none", LINK, "parts.isUnreadable(\"a\") || ", ""),
    ("link: a message without a value is none", LINK, "if (!parts.has(\"m\"))", "if (parts.value(\"m\") == null)"),
    ("link: any text names a message", LINK, "parts.value(\"m\")?.takeIf(::isID)", "parts.value(\"m\")"),
    ("link: a tag one longer", LINK, "if (++count > PlainRow.TAG_LENGTH)", "if (count++ > PlainRow.TAG_LENGTH)"),
    ("link: an empty tag is one", LINK, "return count > 0", "return true"),
    ("link: a tag has no digit of other scripts", LINK, "Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true", ""),
    ("link: a dash with an accent is a dash", LINK, "characters.group() != \"-\"", "!characters.group().startsWith(\"-\")"),
    ("text: a command stands in brackets", TEXT, "if (literal.isEmpty()) \"\" else \"[$literal]\"", "literal"),
    ("text: empty brackets are a host", TEXT, "if (literal.isEmpty()) \"\" else \"[$literal]\"", "\"[$literal]\""),
    ("text: the raw address leaves", TEXT, "host, query, out.toString())", "host, query, text)"),
    ("text: any text is a scheme", TEXT, " || !isScheme(text, colon)", ""),
    ("text: half a character passes", TEXT, " || hasHalfCharacter(text)) return null", ") return null"),
    ("text: a web page needs no host", TEXT, " && !host.isNullOrEmpty()", ""),
    ("text: ftp is a web page", TEXT, "(scheme.equals(\"http\", ignoreCase = true) ||", "(scheme.equals(\"ftp\", ignoreCase = true) || scheme.equals(\"http\", ignoreCase = true) ||"),
    ("text: names in a query stay encoded", TEXT, "if (decoded(if (equals < 0) part else part.substring(0, equals)) != name) continue", "if ((if (equals < 0) part else part.substring(0, equals)) != name) continue"),
    ("text: a part without = has a value", TEXT, "Item(equals >= 0, if (equals < 0) null else", "Item(equals >= 0, if (equals < 0) \"\" else"),
    ("text: ? in a fragment begins the query", TEXT, "if (it < 0 || it > fragmentStart) fragmentStart else it", "if (it < 0) fragmentStart else it"),
    ("text: / in a query begins the path", TEXT, "if (it < 0 || it > queryStart) queryStart else it", "if (it < 0) queryStart else it"),
    ("text: the host ends at the first @", TEXT, "val at = text.lastIndexOf('@')", "val at = text.indexOf('@')"),
    ("text: a password keeps its colon", TEXT, "append(repaired(text.substring(colon + 1, at), IN_NAME))", "append(repaired(text.substring(colon + 1, at), IN_PATH))"),
    ("text: letters after ] pass", TEXT, "(rest[end] != ':' || (end + 1 until rest.length).any { rest[it] !in '0'..'9' })", "(end + 1 until rest.length).any { rest[it] !in '0'..'9' }"),
    ("text: a port of letters passes", TEXT, " || (end + 1 until rest.length).any { rest[it] !in '0'..'9' }", ""),
    ("text: a host is not checked", TEXT, "if (!isValid(host, IN_NAME)) return null", ""),
    ("text: an IP address is not checked", TEXT, "if ((0 until zone).any { text[it] != ':' && !isIn(text[it], IN_NAME) }) return null", ""),
    ("text: a network's name stays as written", TEXT, "return text.substring(0, zone) + \"%25\" + encoded(name.removePrefix(if (name.startsWith(\"%25\")) \"%25\" else \"%\"), IN_ZONE)", "return text"),
    ("text: the port stays as written", TEXT, "if (port < portEnd && !out.contentEquals(text))", "if (false)"),
    ("text: the port is always a number", TEXT, "if (port < portEnd && !out.contentEquals(text))", "if (port < portEnd)"),
    ("text: good escapes stay in a repaired part", TEXT, "if (isIn(c, allowed)) out.append(c)", "if (isIn(c, allowed) || c == '%') out.append(c)"),
    ("text: broken escapes pass", TEXT, "if (escapedByte(text, at) < 0) return false", ""),
    ("text: damaged UTF-8 is replaced", TEXT, "Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString()", "String(bytes.toByteArray())"),
    ("text: the byte order mark stays", TEXT, ".removePrefix(\"\\uFEFF\")", ""),
    ("text: & stays in a value", TEXT, "allowed(\"-._~!$'()*+,;:@/?\")", "allowed(\"-._~!$&'()*+,;:@/?\")"),
    ("text: ? is encoded in a value", TEXT, "allowed(\"-._~!$'()*+,;:@/?\")", "allowed(\"-._~!$'()*+,;:@/\")"),
    ("row: a damaged row is no command", ROW, "return command(address) ?: PlainCommand.OpenMessages", "return command(address)"),
    ("row: the scheme's case counts", ROW, "if (!address.startsWith(\"$SCHEME:\", ignoreCase = true)) return null", "if (!address.startsWith(\"$SCHEME:\")) return null"),
    ("row: more parts are let through", ROW, "if (parts.size != PARTS) return null", "if (parts.size < PARTS) return null"),
    ("row: any length of tag", ROW, "tag.length > TAG_LENGTH || ", ""),
    ("row: any tag", ROW, " || !isBase64URL(tag)) return null", ") return null"),
    ("row: any generation", ROW, "!isGeneration(generation) || ", ""),
    ("row: a generation with zeros in front", ROW, "text.toULongOrNull()?.toString() == text", "text.toULongOrNull() != null"),
    ("row: any operation", ROW, " || operation != OPEN", ""),
    ("row: any message", ROW, "if (second.isEmpty() || isID(second)) chat(", "if (true) chat("),
    ("row: any countdown", ROW, "\"countdown\" -> if (isShortID(second))", "\"countdown\" -> if (true)"),
    ("row: any request", ROW, "if (isShortID(first) && second.isEmpty()) PlainCommand.OpenRequests", "if (second.isEmpty()) PlainCommand.OpenRequests"),
    ("row: notices with fields", ROW, "if (first.isEmpty() && second.isEmpty()) PlainCommand.OpenNotices", "if (true) PlainCommand.OpenNotices"),
    ("row: any site", ROW, "if (isHostKey(first) && second.isEmpty())", "if (second.isEmpty())"),
    ("row: any thread's message", ROW, "if (isID(first) && isID(second)) PlainCommand.OpenCommentThread", "if (isID(first)) PlainCommand.OpenCommentThread"),
    ("row: any shortcut", ROW, "if (isID(first) && second.isEmpty()) PlainCommand.OpenChat", "if (second.isEmpty()) PlainCommand.OpenChat"),
    ("row: a short id of any length", ROW, "text.length == 22 && isBase64URL(text)", "isBase64URL(text)"),
    ("row: a site of one word", ROW, "labels.size >= 2 && ", ""),
    ("row: a site's name of any length", ROW, "if (text.length > 253) return false", ""),
    ("row: a label of any length", ROW, "label.length in 1..63", "label.isNotEmpty()"),
]

LINKS = ["PlainLinkTests", "HostileLinkTests", "ContractPlainLinksTests"]
# Which classes test the rules of a file.
TESTS = {LINK: LINKS + ["PlainRowTests"], TEXT: LINKS, ROW: ["PlainRowTests"]}

if __name__ == "__main__":
    sys.exit(mutants.main("shared-links-mutants", BREAKS, TESTS, "core/shared"))
