"""Looks for words in our own sources: `Localized("…")`, the string resources that code names, and text that is written by hand.

A person sees only what comes from :platform:strings. A literal that reads as words and that nobody sees (a file name, a form field, a
name that is the same in every language) stands in tools/strings/not-shown.txt with its reason.
"""
import os
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "parity"))
import source  # noqa: E402
from kotlin import SKIPPED  # noqa: E402

NOT_SHOWN = "tools/strings/not-shown.txt"
# What never reaches a person: test code, and the builds' own tools.
APART = {"testing", "uitests", "benchmark", "baselineprofile", "build-logic", "tools", "contract", "contract-android", "docs", "debug"}
NAME = re.compile(r"\bs(?:_[a-z0-9]+)*_[0-9a-f]{8}(?:_\w+)?\b")
# A call whose text is for us, not for the person: failures, logs, traces, patterns.
FOR_US = re.compile(r"error|TODO|Regex|loadLibrary|trace|traceAsync|beginSection|beginAsyncSection|\w*(?:Exception|Error)")
LOGS = {"v", "d", "i", "w", "e", "wtf"}
FOR_US_BLOCK = {"require", "check", "requireNotNull", "checkNotNull"}
# A call, and an argument or property, whose text a person reads or hears: there one short word is a text too.
SHOWN_CALL = re.compile(r"(?:Basic|Clickable)?Text|AnnotatedString|makeText|toast|showToast|showSnackbar|announceForAccessibility|"
                        r"set(?:Text|Title|Subtitle|Message|Hint|ContentDescription|ContentTitle|ContentText|SubText|Ticker|BigContentTitle|"
                        r"SummaryText|TooltipText|StateDescription|ShortLabel|LongLabel|(?:Positive|Negative|Neutral)Button)|"
                        # Plain's own parts (P3-05).
                        r"Sheet(?:Header|HeaderButton|Back|SearchRow)|TimedRowLabel|GlyphRow|ValueLabel|ChoiceRow|PaperEmptyState|ReadFailed|"
                        r"QuietDestructiveButton|Choice|MenuSection|PlainSheet")
VISIBLE = {"text", "title", "subtitle", "hint", "label", "placeholder", "summary", "contentDescription", "stateDescription", "paneTitle",
           "tooltipText", "onClickLabel"}
ANIMATION = re.compile(r"animate\w*|\w*Transition|AnimatedContent|AnimatedVisibility|Crossfade")        # its label is for the inspector
COMPARE = {"==", "!=", "===", "!=="}
SHOWN_NAMES = "text|hint|label|contentDescription|title|summary|tooltipText|shortcutShortLabel|shortcutLongLabel|description"
SHOWN = re.compile(r"(?<!tools:)\bandroid:(%s)\s*=\s*(?:\"([^\"]*)\"|'([^']*)')" % SHOWN_NAMES)
SHOWN_ITEM = re.compile(r"<item\b[^>]*\bname\s*=\s*[\"']android:(%s)[\"'][^>]*>()([^<]*)" % SHOWN_NAMES)
OWN_STRING = re.compile(r"<(?:string|plurals|string-array)\b|<item\b[^>]*\btype\s*=\s*[\"']string[\"']")
GRADLE_STRING = re.compile(r"\bresValue\s*\(")
SQL = re.compile(r"\b(?:SELECT|INSERT|UPDATE|DELETE FROM|CREATE|WHERE|PRAGMA|VALUES|ORDER BY|JOIN|ALTER TABLE|DROP)\b")
CODE = re.compile(r"const |let |var |function|=>|document\.|window\.|===|[{}]|^\w[\w+.-]*:(?=\S)|Mozilla/|AppleWebKit")


def literal(text):
    """A text as a Kotlin literal."""
    out = "".join("\\" + here if here in '"\\$' else "\\n" if here == "\n" else here for here in text)
    return '"%s"' % out


def files(root, ends, skipped=frozenset()):
    for base, folders, names in os.walk(root):
        top = Path(base) == Path(root)
        folders[:] = sorted(name for name in folders if name not in SKIPPED and not (top and name in APART) and name != "debug")
        for name in sorted(names):
            path = Path(base, name).relative_to(root).as_posix()
            if name.endswith(ends) and path not in skipped:
                yield path, Path(base, name).read_text(encoding="utf-8")


def streams(text, path):
    """The tokens of a Kotlin file, then those of each piece of code inside a string, however deep."""
    waiting = [source.kotlin(text, path).tokens]
    while waiting:
        tokens = waiting.pop()
        yield tokens
        for token in tokens:
            if token.code:
                waiting += source.code_inside(token, text, path)


def localized(root, lookup):
    """Every Localized("…") and Localized("…", argument, …): its word, how many arguments it gives, its file and line."""
    found = []
    for path, text in files(root, ".kt", {lookup}):
        if "Localized" not in text or "data class Localized " in text:       # the class itself makes one of any text
            continue
        for tokens in streams(text, path):
            for at, token in enumerate(tokens[:-2]):
                if token.kind != "name" or token.text != "Localized" or tokens[at + 1].text != "(" or at and tokens[at - 1].text == "class":
                    continue
                word = tokens[at + 2]
                if word.kind != "string" or word.value is None or tokens[at + 3].text not in (")", ","):
                    raise source.Fault(path, token.line, "Localized takes one written text, so that its string can be found")
                found.append((word.value, given(tokens[at + 3:]), "%s:%d" % (path, token.line)))
    return found


def given(tokens):
    """How many arguments come before the bracket that ends the call. `null` is none."""
    count, depth, words = 0, 0, []
    for token in tokens:
        ends = token.kind == "op" and depth == 0 and token.text in (")", ",")
        if ends:
            count += bool(words) and words != ["null"]
            words = []
            if token.text == ")":
                return count
            continue
        if token.kind == "op":
            depth += (token.text in ("(", "[", "{")) - (token.text in (")", "]", "}"))
        words.append(token.text)
    return count


def names(root, generated):
    """Every string resource of ours that Kotlin or XML names."""
    found = set()
    for path, text in files(root, (".kt", ".xml"), generated):
        if not NAME.search(text):
            continue
        if path.endswith(".kt"):
            found |= {token.text for tokens in streams(text, path) for token in tokens if token.kind == "name" and NAME.fullmatch(token.text)}
        else:
            found |= set(NAME.findall(re.sub(r"<!--.*?-->", "", text, flags=re.S)))
    return found


def said(token):
    """The words of a string as a person would read them, with code in it left out."""
    if token.value is not None:
        return token.value
    text = token.text
    for start, end, _ in reversed(token.code):
        text = text[:start - 2 - token.start] + text[end + 1 - token.start:]
    return re.sub(r"\\n", "\n", re.sub(r"\$\w+", "", text.strip('"')))


def words(text):
    """Whether a text reads as words for a person: it has a space between words, a capital word alone, or ends as a sentence."""
    text = text.strip()
    if not re.search(r"[^\W\d_]{2}", text) or SQL.search(text) or CODE.search(text) or text[0] in "/<([.#$%\\-":
        return False
    if re.fullmatch(r"\S+", text):
        return bool(re.fullmatch(r"[^\W\d_][^\W\d_A-Z]+[.…!?]?", text) and text[0].isupper())
    return True


class Bracket:
    """What stands around a string. ours: its text is for us. shown: a person reads it. now: the same for the statement or the
    argument that is being read, None while it says nothing of its own."""

    def __init__(self, opener, ours, shown, name="", when=False):
        self.opener, self.ours, self.base, self.name, self.when = opener, ours, shown, name, when
        self.now = None
        self.next()

    def next(self):
        self.now = False if self.when else None         # the left side of a branch is compared, not shown

    @property
    def shown(self):
        return self.base if self.now is None else self.now is True


def literals(path, text):
    """(line, text) of every string that a person reads or that reads as words, and that is not plainly for us."""
    found = []
    scan(source.kotlin(text, path).tokens, text, path, Bracket("", False, False), found)
    return sorted(found)


def scan(tokens, text, path, around, found):
    around, closed = [around], Bracket("", False, False)        # closed: the bracket that ended last
    for at, token in enumerate(tokens):
        here, before = around[-1], tokens[at - 1] if at else None
        name = before.text if before and before.kind == "name" else ""
        if token.first and here.opener in ("{", "") and not goes_on(token, before):
            here.next()
        if token.kind == "string":
            after = tokens[at + 1].text if at + 1 < len(tokens) else ""
            compared = after in COMPARE or before and before.text in COMPARE
            ours = here.ours or here.now == "for us"
            shown = here.shown and not compared
            if not ours and (shown and re.search(r"[^\W\d_]", said(token)) or words(said(token))):
                found.append((token.line, said(token)))
            for inside in source.code_inside(token, text, path):
                scan(inside, text, path, Bracket("(", ours, shown), found)
        elif token.kind != "op":
            continue
        elif token.text in (",", ";"):
            here.next()
        elif token.text == "->" and here.when:
            here.now = None
        elif token.text in ("=", "+="):
            declared = at > 1 and tokens[at - 2].text in ("val", "var")
            here.now = "for us" if name == "label" and ANIMATION.fullmatch(here.name) else name in VISIBLE and not declared
        elif token.text == "(":
            ahead = tokens[at - 2].text if at > 1 else ""
            log = name in LOGS and at > 2 and tokens[at - 3].text == "Log"
            ours = bool(FOR_US.fullmatch(name)) or log or ahead == "@" or name == "Localized"
            grouped = not (name and name not in ("else", "return") or before and before.text in (")", "]", "}", ">"))
            around.append(Bracket("(", ours or here.opener != "{" and here.ours, bool(SHOWN_CALL.fullmatch(name)) or grouped and here.shown, name))
        elif token.text == "[":
            around.append(Bracket("[", here.opener != "{" and here.ours, False))
        elif token.text == "{":
            condition = closed.name if before and before.text == ")" else ""
            ours = condition in FOR_US_BLOCK or name in FOR_US_BLOCK
            block = condition in ("if", "when", "catch") or name in ("else", "when", "try") or before is not None and before.text == "->"
            around.append(Bracket("{", ours, block and here.shown, when="when" in (condition, name)))
        elif token.text in (")", "]", "}") and len(around) > 1:
            closed = around.pop()


def goes_on(token, before):
    """Whether a line goes on with the statement of the line before."""
    return (token.text == "else" or token.kind == "op" and token.text not in ("(", "[", "{", "@")
            or before is not None and (before.text in source.ASKS_FOR_MORE or before.text == "else" or before.text in ("+", "?")))


def not_shown(root):
    """{(file, text or *): line} of tools/strings/not-shown.txt."""
    path, found = root / NOT_SHOWN, {}
    if not path.is_file():
        return found
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line or line.startswith("#"):
            continue
        cells = line.split("\t")
        if len(cells) != 3 or not all(cell.strip() for cell in cells):
            raise source.Fault(NOT_SHOWN, number, "a line is the file, the text (or *) and the reason, with a tab between them")
        found[(cells[0], cells[1])] = number
    return found


def lint(root, generated):
    faults, allowed, needed = [], not_shown(root), set()
    for path, text in files(root, (".kt", ".xml", ".gradle.kts"), generated):
        if path.endswith(".gradle.kts"):
            faults += ["%s:%d: a string resource made by the build: words come from :platform:strings" % (path, number)
                       for number, line in enumerate(text.splitlines(), 1) if GRADLE_STRING.search(line)]
        elif path.endswith(".kt"):
            for line, found in literals(path, text):
                shown = found.replace("\n", "\\n")
                entry = next((one for one in ((path, shown), (path, "*")) if one in allowed), None)
                if entry:
                    needed.add(entry)
                else:
                    faults.append("%s:%d: %r is written by hand. Take the string of :platform:strings (contract/generated/strings.json finds it "
                                  "by its iOS text); if nobody ever sees it, say why in %s" % (path, line, found, NOT_SHOWN))
        else:
            bare = re.sub(r"<!--.*?-->", lambda one: re.sub(r"[^\n]", "", one[0]), text, flags=re.S)
            for one in OWN_STRING.finditer(bare):
                faults.append("%s:%d: a string resource outside :platform:strings" % (path, bare.count("\n", 0, one.start()) + 1))
            for one in [*SHOWN.finditer(bare), *SHOWN_ITEM.finditer(bare)]:
                value = (one[2] or one[3] or "").strip()
                if value and not value.startswith(("@", "?", "${")) and re.search(r"[^\W\d_]", value):
                    faults.append("%s:%d: android:%s is written by hand: name a string of :platform:strings"
                                  % (path, bare.count("\n", 0, one.start()) + 1, one[1]))
    faults += ["%s:%d: nothing in %s needs this line any more" % (NOT_SHOWN, number, path)
               for (path, text), number in allowed.items() if (path, text) not in needed]
    return faults
