"""Reads Swift and Kotlin source as tokens, for the three tools beside this file.

It knows comments, strings and numbers well enough that a name inside a comment or a string is never taken for code. Anything it
or a tool on top of it does not know is a Fault with the file and the line. Nothing is skipped in silence.
"""
import re

SKIP = re.compile(r"[ \t\r\f]+")
NAME = re.compile(r"[^\W\d]\w*|`[^`\n]+`")
NUMBER = re.compile(r"0[xX][0-9a-fA-F_]+|0[bB][01_]+|0o[0-7_]+|\d[\d_]*(?:\.\d[\d_]*)?(?:[eE][+-]?\d+)?")
KOTLIN_SUFFIX = re.compile(r"[fFL]|[uU]L?")
LONG = ("...", "..<", "->")                 # before the rest: < > and . are otherwise tokens of their own
JOINED = re.compile(r"[/=\-+!*%&|^~?]+")
# A statement goes on over the end of a line after one of the first, and before one of the second.
ASKS_FOR_MORE, GOES_ON = ("=", ".", ",", "<", "&", "->", ":", "("), ("=", ".", ",", ">", "&", "->", ":", ")")
OPEN = {"(": ")", "[": "]", "{": "}"}
ESCAPES = {"n": "\n", "t": "\t", "r": "\r", "b": "\b", "0": "\0", "\\": "\\", '"': '"', "'": "'", "$": "$"}


class Fault(Exception):
    def __init__(self, path, line, text):
        super().__init__("%s:%s: %s" % (path, line, text))


class Token:
    """kind: name, number, string, char, op or end. value: what a string or char says, None when it has code or lines in it.
    code: where the ${..} of a Kotlin string stand in the source: [(start, end, line)], without the brackets."""
    __slots__ = ("kind", "text", "line", "first", "start", "value", "code")

    def __init__(self, kind, text, line, first, start, value=None, code=()):
        self.kind, self.text, self.line, self.first, self.start, self.value = kind, text, line, first, start, value
        self.code = code

    def __repr__(self):
        return "end of file" if self.kind == "end" else self.text


class Lexer:
    def __init__(self, text, path, kotlin=False):
        self.text, self.path, self.kotlin = text, path, kotlin
        self.at, self.line, self.inside = 0, 1, []

    def fault(self, text, line=None):
        raise Fault(self.path, line or self.line, text)

    def tokens(self):
        found, first, text = [], True, self.text
        while self.at < len(text):
            start, line, here = self.at, self.line, text[self.at]
            if here == "\n":
                self.at, self.line, first = start + 1, line + 1, True
                continue
            blank = SKIP.match(text, start)
            if blank:
                self.at = blank.end()
                continue
            if text.startswith("//", start):
                end = text.find("\n", start)
                self.at = len(text) if end < 0 else end
                continue
            if text.startswith("/*", start):
                self.comment()
                continue
            kind, value = "op", None
            quote = re.compile(r'#*"').match(text, start) if not self.kotlin else re.compile('"').match(text, start)
            name = NAME.match(text, start)
            if quote:
                self.inside = []
                kind, value = "string", self.string(len(quote[0]) - 1)
            elif self.kotlin and here == "'":
                kind, value = "char", self.char()
            elif name:
                kind, self.at = "name", name.end()
            elif here.isdigit():
                kind, self.at = "number", NUMBER.match(text, start).end()
                suffix = KOTLIN_SUFFIX.match(text, self.at) if self.kotlin else None
                if suffix:
                    self.at = suffix.end()
                if self.at < len(text) and (text[self.at].isalnum() or text[self.at] == "_"):
                    self.fault("a number in a form this script does not know")
            else:
                joined = JOINED.match(text, start)
                long = [one for one in LONG if text.startswith(one, start)]
                if long:
                    self.at += len(long[0])
                elif joined:
                    end = joined.end()
                    for mark in ("//", "/*"):       # a comment right after an operator
                        inside = text.find(mark, start, end)
                        end = inside if inside > 0 else end
                    self.at = end
                elif here in "()[]{}<>.,:;@#$\\":
                    self.at += 1
                else:
                    self.fault("the character %r is not known here" % here)
            found.append(Token(kind, text[start:self.at], line, first, start, value, tuple(self.inside) if kind == "string" else ()))
            first = False
        found.append(Token("end", "", self.line, True, self.at))
        return found

    def comment(self):
        depth, line = 0, self.line
        for mark in re.finditer(r"/\*|\*/|\n", self.text[self.at:]):
            if mark[0] == "\n":
                self.line += 1
                continue
            depth += 1 if mark[0] == "/*" else -1
            if not depth:
                self.at += mark.end()
                return
        self.fault("a comment that never ends", line)

    def string(self, hashes):
        """Steps over one string, with the code inside it. Returns its text when it is one line without code."""
        text, line = self.text, self.line
        self.at += hashes
        many = text.startswith('"""', self.at)
        self.at += 3 if many else 1
        close = ('"""' if many else '"') + "#" * hashes
        escape = "\\" + "#" * hashes
        raw = self.kotlin and many
        parts, plain = [], not many
        while True:
            if self.at >= len(text):
                self.fault("a string that never ends", line)
            here = text[self.at]
            if text.startswith(close, self.at):
                self.at += len(close)
                while raw and text.startswith('"', self.at):       # Kotlin: more quotes belong to the text
                    self.at += 1
                return "".join(parts) if plain else None
            if here == "\n":
                if not many:
                    self.fault("a string that never ends", line)
                self.line += 1
                self.at += 1
            elif self.kotlin and here == "$" and re.compile(r"\$[{\w`]").match(text, self.at):
                plain = False
                self.at += 1
                if text[self.at] == "{":
                    begins, on = self.at + 1, self.line
                    self.code("{")
                    # What a string inside this code holds is found again when somebody reads the code.
                    self.inside = [one for one in self.inside if one[0] < begins] + [(begins, self.at - 1, on)]
            elif not raw and text.startswith(escape, self.at):
                self.at += len(escape)
                mark = text[self.at:self.at + 1]
                if mark == "(" and not self.kotlin:
                    plain = False
                    self.code("(")
                    continue
                number = re.compile(r"u\{([0-9a-fA-F]+)\}" if not self.kotlin else r"u([0-9a-fA-F]{4})").match(text, self.at)
                if number:
                    parts.append(chr(int(number[1], 16)))
                    self.at = number.end()
                elif mark in ESCAPES and mark:
                    parts.append(ESCAPES[mark])
                    self.at += 1
                elif many and re.compile(r"[ \t]*\n").match(text, self.at):
                    pass                                            # a line that goes on: the loop counts the end of line
                else:
                    self.fault("an escape in a string that this script does not know")
            else:
                parts.append(here)
                self.at += 1

    def code(self, opener):
        """Steps over the code inside a string, from its bracket to the one that closes it."""
        line, depth = self.line, 0
        while self.at < len(self.text):
            here = self.text[self.at]
            quote = re.compile(r'#*"').match(self.text, self.at)
            if quote:
                self.string(len(quote[0]) - 1)
                continue
            if self.text.startswith("/*", self.at):
                self.comment()
                continue
            depth += (here == opener) - (here == OPEN[opener])
            self.line += here == "\n"
            self.at += 1
            if not depth:
                return
        self.fault("code in a string that never ends", line)

    def char(self):
        found = re.compile(r"'(?:\\u([0-9a-fA-F]{4})|\\(.)|([^'\\\n]{1,2}))'").match(self.text, self.at)
        if not found or (found[2] and found[2] not in ESCAPES):
            self.fault("a character in a form this script does not know")
        self.at = found.end()
        return chr(int(found[1], 16)) if found[1] else ESCAPES[found[2]] if found[2] else found[3]


def holds(text, *words):
    """Whether one of these names can be in the source at all. A name always stands in the text as it is, so a file without
    it needs no reading; whether it is declared there is decided on tokens only."""
    return any(word in text for word in words)


class Cursor:
    """Walks over tokens."""

    def __init__(self, tokens, path):
        self.tokens, self.path, self.at = tokens, path, 0

    @property
    def now(self):
        return self.tokens[self.at]

    def ahead(self, count=1):
        return self.tokens[min(self.at + count, len(self.tokens) - 1)]

    def fault(self, text, token=None):
        raise Fault(self.path, (token or self.now).line, text)

    def take(self):
        token = self.now
        if token.kind == "end":
            self.fault("the file ends too early")
        self.at += 1
        return token

    def here(self, *texts):
        return self.now.kind in ("op", "name") and self.now.text in texts

    def skip(self, text):
        if self.here(text):
            return self.take()
        return None

    def expect(self, text):
        return self.skip(text) or self.fault("expected %s, found %r" % (text, self.now))

    def name(self):
        if self.now.kind != "name":
            self.fault("expected a name, found %r" % self.now)
        return self.take().text.strip("`")

    def block(self):
        """Steps over a bracket and all in it. Returns the tokens between the two brackets."""
        first = self.take()
        start, waiting = self.at, [OPEN[first.text]]
        while waiting:
            if self.now.kind == "end":
                self.fault("the %s is never closed" % first.text, first)
            token = self.take()
            if token.kind != "op":
                continue
            if token.text in OPEN:
                waiting.append(OPEN[token.text])
            elif token.text in ")]}" and token.text != waiting.pop():
                self.fault("%r closes a bracket of another kind" % token, token)
        return self.tokens[start:self.at - 1]

    def statement(self):
        """The tokens up to the next line that does not go on with this one, for a short declaration without brackets."""
        start = self.at
        while self.now.kind != "end" and (self.at == start or not self.now.first or self.here(*GOES_ON)
                                          or self.tokens[self.at - 1].text in ASKS_FOR_MORE):
            if self.here(";", "{", "}"):
                break
            self.take()
        return self.tokens[start:self.at]

    def until_block(self):
        """The tokens up to the { at this depth, which is not taken."""
        start = self.at
        while not self.here("{"):
            if self.now.kind == "end" or self.here("}"):
                self.fault("expected {, found %r" % self.now)
            if self.here("(", "["):
                self.block()
            else:
                self.take()
        return self.tokens[start:self.at]


def swift(text, path):
    return Cursor(Lexer(text, path).tokens(), path)


def code_inside(token, text, path):
    """The tokens of each ${..} of a Kotlin string, with the lines they have in the file."""
    found = []
    for start, end, line in token.code:
        lexer = Lexer(text[:end], path, kotlin=True)
        lexer.at, lexer.line = start, line
        found.append(lexer.tokens())
    return found


def kotlin(text, path):
    return Cursor(Lexer(text, path, kotlin=True).tokens(), path)
