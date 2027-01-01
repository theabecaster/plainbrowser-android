#!/usr/bin/env python3
"""Breaks the rules of Messages' bytes, JSON, ids and texts one by one, in a copy, and checks that the tests of :core:messages-core notice each.

scripts/messages-bytes-mutants.py [part of a name ...]

Runs in the job queue. It takes about seven seconds for each rule. Exit 1: a broken rule that no test noticed, or a rule whose line is gone.
The names begin with the part they belong to (bytes, base64, id, json, value, text, emoji), to run one alone.
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent / "lib"))
import mutants  # noqa: E402

BYTES, BASE64, IDS, JSON, VALUE, TEXT, EMOJI, RULES = (
    "Bytes.kt", "Base64.kt", "Identifiers.kt", "StrictJSON.kt", "JSONValue.kt", "MessageText.kt", "ReactionEmoji.kt", "MessagesRules.kt")

# Name, file, the line as it is, the line broken.
BREAKS = [
    ("bytes: ids are ordered by their first half with a sign", BYTES, "if (hi != other.hi) hi.compareTo(other.hi)", "if (hi != other.hi) hi.toLong().compareTo(other.hi.toLong())"),
    ("bytes: ids are ordered by their second half with a sign", BYTES, "else lo.compareTo(other.lo)", "else lo.toLong().compareTo(other.lo.toLong())"),
    ("bytes: an id in capitals is read", BYTES, "c in '0'..'9' || c in 'a'..'f'\n", "c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'\n"),
    ("bytes: an id without its hyphens in place is read", BYTES, "if (at == 8 || at == 13 || at == 18 || at == 23) c == '-' else c in", "c == '-' || c in"),
    ("bytes: a key of another length", BYTES, "if (bytes.size == SIZE) Bytes32(bytes.clone())", "if (bytes.size >= SIZE) Bytes32(bytes.copyOf(SIZE))"),
    ("bytes: a key is the caller's array", BYTES, "Bytes32(bytes.clone())", "Bytes32(bytes)"),
    ("bytes: a key gives its own array away", BYTES, "val raw: ByteArray get() = value.clone()", "val raw: ByteArray get() = value"),
    ("bytes: a key prints itself", BYTES, 'override fun toString() = "Bytes32"', "override fun toString() = hex"),
    ("bytes: hex of an odd length", BYTES, "if (text.length % 2 != 0 || !text.all", "if (!text.all"),
    ("bytes: hex takes any digit", BYTES, "!text.all { nibble(it) >= 0 }", "!text.all { it.isLetterOrDigit() }"),
    ("bytes: the last bytes first", BYTES, "for (at in width - 1 downTo 0) out", "for (at in 0..<width) out"),
    ("bytes: a label of another length", BYTES, "!bytes(u8()).contentEquals(", "!bytes(u8()).copyOf(text.length).contentEquals("),
    ("bytes: bytes after the end", BYTES, "if (remaining != 0) throw", "if (remaining < 0) throw"),
    ("bytes: a read past the end", BYTES, "if (count < 0 || remaining < count) throw", "if (count < 0 || remaining < 0) throw"),
    ("bytes: a negative count", BYTES, "if (count < 0 || remaining < count) throw", "if (remaining < count) throw"),
    ("base64: url with several spellings", BASE64, "return if (held == 0) out else refused(out)", "return out"),
    ("base64: url of an impossible length", BASE64, "        if (text.length % 4 == 1) return null\n", ""),
    ("base64: url takes the other alphabet's signs", BASE64, "        '-' -> 62\n        '_' -> 63\n", "        '-', '+' -> 62\n        '_', '/' -> 63\n"),
    ("base64: url takes anything", BASE64, "if (six < 0) return refused(out)", "if (six < 0) continue"),
    ("base64: padded with several spellings", BASE64, "?.takeIf { encode(it) == text }", ""),
    ("id: a chat of two depends on who opens it", IDS, "id(minOf(a, b)); id(maxOf(a, b))", "id(a); id(b)"),
    ("id: a chat of two without its version", IDS, "hash.hi and 0xF000uL.inv() or 0x8000uL", "hash.hi"),
    ("id: a chat of two without its variant", IDS, "or 0x8000uL, hash.lo and LOW_62 or VARIANT)", "or 0x8000uL, hash.lo)"),
    ("id: a time of any version", IDS, "if (id.hi shr 12 and 0xFuL == 7uL && ", "if ("),
    ("id: a time of any variant", IDS, " && id.lo and LOW_62.inv() == VARIANT)", ")"),
    ("id: the random bits reach the version", IDS, "(randomA and 0xFFF).toULong()", "randomA.toUInt().toULong()"),
    ("json: 33 levels", JSON, "if (depth >= MAX_DEPTH)", "if (depth > MAX_DEPTH)"),
    ("json: a name twice", JSON, "if (!names.add(name) && isStrict) refuse(JSONError.DuplicateMember)", "names.add(name)"),
    ("json: something after the value", JSON, "if (at != bytes.size) refuse()\n            return value", "return value"),
    ("json: 2^53 is a whole number", JSON, "(1uL shl 53) - 1uL", "(1uL shl 53)"),
    ("json: 07 is a number", JSON, "if (bytes[whole] == ZERO && at - whole > 1) refuse()\n", ""),
    ("json: 1. is a number", JSON, "            if (at == start) refuse()\n", ""),
    ("json: 1.0 is whole", JSON, "start == whole && at == end && text.length", "start == whole && text.length"),
    ("json: -1 is whole", JSON, "if (start == whole && at == end && text.length <= 16) text.toULong()", "if (at == end && text.length <= 16) text.trimStart('-').toULong()"),
    ("json: a form feed is a space", JSON, "bytes[at] == LF || bytes[at] == CR)", "bytes[at] == LF || bytes[at] == CR || bytes[at] == 12.toByte())"),
    ("json: a control character in a text", JSON, "else -> if (c < ' ') refuse() else at++", "else -> at++"),
    ("json: an unknown escape", JSON, "                else -> refuse()\n            }\n        }\n\n        private fun hex4", "                else -> out.append(c)\n            }\n        }\n\n        private fun hex4"),
    ("json: a low half alone", JSON, "if (unit.isLowSurrogate()) refuse(JSONError.InvalidUTF8)\n", ""),
    ("json: a high half with another after it", JSON, "if (!low.isLowSurrogate()) refuse(JSONError.InvalidUTF8)\n", ""),
    ("json: noncharacters", JSON, "if (hasNoncharacter(text)) refuse(JSONError.InvalidUTF8)\n", ""),
    ("json: noncharacters above U+FFFF", JSON, "and 0xFFFE == 0xFFFE) return true", "and 0x1FFFE == 0xFFFE) return true"),
    ("json: noncharacters U+FDD0 to U+FDEF", JSON, "c in '\\uFDD0'..'\\uFDEF' || c >= '\\uFFFE'", "c >= '\\uFFFE'"),
    ("json: overlong UTF-8 of three bytes", JSON, "if (first == 0xE0) 0xA0 else if", "if"),
    ("json: overlong UTF-8 of four bytes", JSON, "if (first == 0xF0) 0x90 else 0x80", "0x80"),
    ("json: surrogates in UTF-8", JSON, "if (first == 0xED) 0x9F else if", "if"),
    ("json: UTF-8 above U+10FFFF", JSON, "if (first == 0xF4) 0x8F else 0xBF", "0xBF"),
    ("json: overlong UTF-8 of two bytes", JSON, "in 0xC2..0xDF -> 1", "in 0xC0..0xDF -> 1"),
    ("json: the rest of a character is anything", JSON, "for (rest in 2..more) if (at(i + rest) !in 0x80..0xBF) return false\n", ""),
    ("json: the wire has any number", JSON, "is JSONValue.OtherNumber -> value === exempt", "is JSONValue.OtherNumber -> true"),
    ("json: a score is any number", JSON, "score.text.toDouble() in 0.0..1.0", "true"),
    ("json: a score of 2", JSON, "is JSONValue.Whole -> score.number <= 1uL", "is JSONValue.Whole -> true"),
    ("json: a score anywhere", JSON, 'value.member("aps")?.member("relevance-score")', 'value.member("relevance-score")'),
    ("json: a score is always allowed", JSON, "val score = if (allowRelevanceScore) value", "val score = if (true) value"),
    ("value: members in the order they came", VALUE, ".sortedBy { it.name })", ")"),
    ("value: a quote is written as it is", VALUE, "c == '\"' || c == '\\\\' -> out", "c == '\\\\' -> out"),
    ("value: control characters are written as they are", VALUE, "            c < ' ' -> out.append(\"\\\\u00\").append(Hex.encode(byteArrayOf(c.code.toByte())))\n", ""),
    ("value: a number inside a list is not seen", VALUE, "is Array -> items.any { it.hasOtherNumber }", "is Array -> false"),
    ("value: values print themselves", VALUE, "    /** Final, so that no data class below makes one of its own. */\n    final override fun toString(): String = javaClass.simpleName\n", ""),
    ("value: a member that is missing with null", VALUE, "if (has(name)) optional(name, nullIsAbsent = true, read) else throw MemberException(name)", "optional(name, nullIsAbsent = true, read)"),
    ("value: a null is no member", VALUE, "if (nullIsAbsent && found == JSONValue.Null) null", "if (found == JSONValue.Null) null"),
    ("value: an id that is none is left out", VALUE, "array(name).map { idOf(it) ?: throw MemberException(name) }", "array(name).mapNotNull { idOf(it) }"),
    ("text: it may turn its line", TEXT, "in 0x202A..0x202E, in 0x2066..0x2069 -> true", "in 0x2066..0x2069 -> true"),
    ("text: isolates may turn its line", TEXT, "in 0x202A..0x202E, in 0x2066..0x2069 -> true", "in 0x202A..0x202E -> true"),
    ("text: the marks of a direction stay", TEXT, "0x061C, 0x200E, 0x200F, in", "0x061C, in"),
    ("text: C1 controls stay", TEXT, "in 0x00..0x1F, in 0x80..0x9F,", "in 0x00..0x1F,"),
    ("text: the line feed goes", TEXT, "{ it == '\\n'.code || !isStripped(it) }", "{ !isStripped(it) }"),
    ("text: other spellings stay", TEXT, "Normalizer.Form.NFC", "Normalizer.Form.NFD"),
    ("text: the short way takes too much", TEXT, "it in '\\u00A0'..'\\u02FF' })", "it in '\\u0080'..'\\u036F' })"),
    ("text: a mention in capitals", TEXT, "small(text[start + it]) == small(wanted[it])", "text[start + it] == wanted[it]"),
    ("text: a mention inside an address", TEXT, "(start == 0 || !isHandleSign(text[start - 1]) && text[start - 1] != '.') && ", ""),
    ("text: a mention of a longer handle", TEXT, " && (end == text.length || !isHandleSign(text[end]))", ""),
    ("text: a mention ends at a point", TEXT, "private fun isHandleSign(c: Char) = small(c) in 'a'..'z'", "private fun isHandleSign(c: Char) = c == '.' || small(c) in 'a'..'z'"),
    ("text: a note of 281", TEXT, "MAX_SCALARS = 280", "MAX_SCALARS = 281"),
    ("text: a note is counted in halves", TEXT, "text.codePointCount(0, text.length) > MAX_SCALARS", "text.length > MAX_SCALARS"),
    ("text: a note keeps U+FEFF", TEXT, " && it != 0xFEFF }", " }"),
    ("text: a note keeps its white space", TEXT, ".trim(MessageText::isWhiteSpace)", ""),
    ("text: a note has other white space", TEXT, "'\\u205F', '\\u3000' -> true", "'\\u205F', '\\u3000', '\\u200B' -> true"),
    ("text: a name of blanks is a name", TEXT, "?.takeIf { it.isNotEmpty() }", ""),
    ("text: Plain's own accounts show their namespace", TEXT, "return if (isPlains) handle.substring(NAMESPACE.length) else handle", "return handle"),
    ("text: a handle that is the namespace shows nothing", TEXT, "handle.length > NAMESPACE.length &&", "handle.length >= NAMESPACE.length &&"),
    ("text: half a pair stays", TEXT, "val scalar = if (point in 0xD800..0xDFFF) 0xFFFD else point", "val scalar = point"),
    ("text: half a pair is a question mark", TEXT, "(if (any { it.isSurrogate() }) keepingScalars { true } else this)", "this"),
    ("emoji: of any length", EMOJI, "MAX_BYTES = 32", "MAX_BYTES = 33"),
    ("emoji: any character with a cap", EMOJI, "s[0] == '#'.code || s[0] == '*'.code)", "s[0] >= '#'.code)"),
    ("emoji: a cap after anything", EMOJI, "(s.size == 3 && s[1] == EMOJI_STYLE)", "(s.size == 3)"),
    ("emoji: three regional indicators", EMOJI, "return s.size == 2 && isRegional(s[1])", "return isRegional(s[1])"),
    ("emoji: half a flag", EMOJI, "return s.size == 2 && isRegional(s[1])", "return s.size == 1 || isRegional(s[1])"),
    ("emoji: tags on any emoji", EMOJI, "return s[0] == BLACK_FLAG && s.last()", "return s.last()"),
    ("emoji: tags without an end", EMOJI, "s.last() == CANCEL_TAG && (1..", "(1.."),
    ("emoji: a letter among the tags", EMOJI, "all { isTag(s[it]) && s[it] != CANCEL_TAG }", "all { s[it] != CANCEL_TAG }"),
    ("emoji: two ends among the tags", EMOJI, "all { isTag(s[it]) && s[it] != CANCEL_TAG }", "all { isTag(s[it]) }"),
    ("emoji: a tone on anything", EMOJI, "if (!properties.isModifierBase(base) && !isFuture(base)) return false\n", ""),
    ("emoji: a tone on a new emoji is refused", EMOJI, "if (!properties.isModifierBase(base) && !isFuture(base)) return false", "if (!properties.isModifierBase(base)) return false"),
    ("emoji: two side by side", EMOJI, "if (s[i++] != JOINER) return false", "if (s[i] == JOINER) i++"),
    ("emoji: a joiner at the end", EMOJI, "if (i == s.size || !isBase(s[i])) return false", "if (i == s.size) return true\n            if (!isBase(s[i])) return false"),
    ("emoji: a digit", EMOJI, "s >= 0x80 && !isRegional(s)", "!isRegional(s)"),
    ("emoji: a tone alone", EMOJI, "!isTag(s) && !isTone(s) && (", "!isTag(s) && ("),
    ("emoji: new ones are refused", EMOJI, "= takesNew && s in", "= false && s in"),
    ("emoji: new ones are sent", EMOJI, "= takesNew && s in", "= s in"),
    ("emoji: anything not assigned", EMOJI, "s in 0x1F000..0x1FAFF && !properties", "s >= 0x80 && !properties"),
    ("emoji: of several, all count", EMOJI, "clean.substring(0, characters.end(clean, 0)).takeIf", "clean.takeIf"),
    ("json: read from the caller's array", JSON, "val own = bytes.clone()", "val own = bytes"),
    ("value: members can be changed", VALUE, "= java.util.List.copyOf(members)", "= members"),
    ("value: items can be changed", VALUE, "= java.util.List.copyOf(items)", "= items"),
    ("rules: 6 devices", RULES, "maxDevicesPerAccount = 5", "maxDevicesPerAccount = 6"),
]

# The tests of each file's rules: only their assertions count (scripts/lib/mutants.py).
TESTS = {
    BYTES: {"BytesTests", "WireTests", "RefusalTests"}, BASE64: {"BytesTests", "WireTests"}, IDS: {"IdentifiersTests"},
    JSON: {"FrozenValueTests", "StrictJSONTests", "StrictRulesTests", "RefusalTests"}, VALUE: {"FrozenValueTests", "WireTests", "StrictJSONTests", "RefusalTests"},
    TEXT: {"TextRulesTests", "ShownNameTests", "StrictJSONTests", "RefusalTests"}, EMOJI: {"ReactionEmojiTests", "TextRulesTests"}, RULES: {"MessagesRulesTests"},
}

if __name__ == "__main__":
    sys.exit(mutants.main("messages-bytes-mutants", BREAKS, TESTS, module="core/messages-core"))
