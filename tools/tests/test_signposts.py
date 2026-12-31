"""tools/parity/signposts.py: the iOS signpost names, and the Kotlin set against them."""
import json
import unittest

from parity_case import ROOT, ParityCase

FILE = "Packages/PlainKit/Sources/PerfSignposts/Signposts.swift"
SWIFT = '''import os
/// Text with a "quote" and static let no: StaticString = "comment"
public enum Signposts {
    public static let subsystem = "dev.example"
    public static let category = "perf"
    public static let signposter = OSSignposter(subsystem: subsystem, category: category)
    public static let launch: StaticString = "launch" // static let x: StaticString = "tail"
    /* static let y: StaticString = "block" /* nested */ */
    public static let visualSettle: Double = 0.5
    public static func name(_ name: StaticString) -> String { name.description }
    static func timed<Value>(_ kind: String, _ body: () -> Value) -> Value { body() }
    #if DEBUG
    public static let proofOpen: StaticString = "proof.open"
    #endif
}
'''
MORE = '''extension Signposts {
    static let more:
        StaticString = "more.open"
}
'''


class Signposts(ParityCase):
    tool, output = "signposts.py", "signposts.json"

    def setUp(self):
        super().setUp()
        self.put(self.ios, FILE, SWIFT)

    def with_line(self, line):
        self.put(self.ios, FILE, SWIFT.replace("    #if DEBUG", line + "\n    #if DEBUG"))

    def test_every_name_wherever_its_extension_is(self):
        self.put(self.ios, "Packages/PlainKit/Sources/WebEngine/Anything.swift", MORE)
        made = self.write()
        self.assertEqual(sorted(made["names"]), ["launch", "more.open", "proof.open"])
        self.assertEqual(made["count"], 3)
        self.assertEqual(made["names"]["proof.open"], {"constant": "proofOpen", "file": "PerfSignposts/Signposts.swift", "only in": "DEBUG"})

    def test_a_name_outside_signposts_is_listed_apart(self):
        self.put(self.ios, "Packages/PlainKit/Sources/Storage/M.swift", 'func a() { let s = Signposts.signposter.beginInterval(\n "storage.compact") }\nenum Other { static let event: StaticString = "db.failed" }')
        made = self.write()
        self.assertEqual(made["names written at the call"], {"storage.compact": {"file": "Storage/M.swift"}})
        self.assertEqual(made["names"]["db.failed"], {"constant": "event", "file": "Storage/M.swift"})
        self.assertEqual(made["count"], 3)

    def test_unknown_forms_stop_it(self):
        for line in ('    public static let broken: StaticString = prefix + "x"',
                     '    public static let broken: StaticString = "a.\\(kind)"',
                     '    public static let broken = "untyped"',
                     '    public static let broken: String = "typed as text"',
                     '    public static var broken: StaticString { "computed" }',
                     '    public static let a: StaticString = "a", broken: StaticString = "b"',
                     '    public static let broken: StaticString = """\n    many\n    """',
                     '    public static let (broken, b): (StaticString, StaticString) = ("a", "b")',
                     '    @Wrapped public static let broken: StaticString = "a"',
                     '    public enum Broken { static let x: StaticString = "x" }',
                     '    #if DEBUG\n    #else\n    static let broken: StaticString = "x"\n    #endif',
                     '    makeNames("broken")'):
            with self.subTest(line):
                self.with_line(line)
                self.refuses("Signposts.swift:1")

    def test_a_name_twice_an_open_string_and_an_open_brace_stop_it(self):
        self.with_line('    public static let again: StaticString = "launch"')
        self.refuses("launch")
        self.with_line('    public static let open: StaticString = "launch')
        self.refuses()
        self.put(self.ios, FILE, SWIFT.rstrip()[:-1])
        self.refuses()

    def test_no_names_at_all_stop_it(self):
        self.put(self.ios, FILE, "enum Signposts {}\n")
        self.refuses()

    KOTLIN = 'package x\nobject Signposts {\n    /** One. */\n    val launch get() = Signpost("launch")\n    val proofOpen: Signpost get() = Signpost("proof.open")\n}\n'
    PLACE = "core/signposts/src/main/kotlin/Signposts.kt"

    def test_the_kotlin_set_must_be_the_same(self):
        self.write()
        self.passes("F5.1")
        self.put(self.root, self.PLACE, self.KOTLIN)
        self.passes("2 names")
        self.put(self.root, self.PLACE, self.KOTLIN.replace('"launch"', '"launched"'))
        self.fails("launch: ", "launched: ")
        self.put(self.root, self.PLACE, self.KOTLIN.replace('    val launch get() = Signpost("launch")\n', ""))
        self.fails("launch: ")

    def test_an_unknown_kotlin_form_stops_it(self):
        self.write()
        for line in ('const val X = "a"', 'val x = Signpost("a")', 'val x get() = "a"', 'val x get() = Signpost("a" + "b")', 'val x get() = Signpost("a$b")',
                     'val x get() = Signpost("a", "b")', 'val x get() = Signpost(text = "a")', 'val x get() = Other("a")', 'val X: String get() { return "a" }', 'init { }'):
            with self.subTest(line):
                self.put(self.root, self.PLACE, self.KOTLIN.replace("    /** One. */", "    " + line))
                self.fails("Signposts.kt:3")

    def test_a_declaration_is_found_whatever_stands_between_its_words(self):
        self.write()
        for head in ("object /* section */ Signposts {", "object // note\nSignposts {", "object /* { */ Signposts\n{", "object `Signposts` {"):
            with self.subTest(head):
                self.put(self.root, self.PLACE, head + ' val foo get() = Signpost("wrong") }\n')
                self.fails("wrong: ")

    def test_another_declaration_of_the_object_stops_it(self):
        self.write()
        for text in ('object Signposts : Base() { const val A = "a" }', 'data object Signposts { }', 'class Signposts { }', 'interface Signposts',
                     'class Outer { object Signposts { } }', 'class Outer { companion object Signposts { } }', 'typealias S =\n    Signposts', 'typealias Signposts = Other',
                     'import a.b.Signposts as S', 'object Signposts', 'val <T> Signposts.a: String get() = "a"', 'val a.b.Signposts.a get() = "a"',
                     'class Outer { val Signposts.a get() = "a" }', 'enum class Signposts { A }', 'val Signposts.Inner.a get() = "a"'):
            with self.subTest(text):
                self.put(self.root, self.PLACE, "package x\n" + text + "\n")
                self.fails("Signposts.kt:")

    def test_an_extension_with_a_comment_in_its_head_is_found(self):
        self.put(self.ios, "Packages/PlainKit/Sources/WebEngine/A.swift", 'extension /* {} */ Signposts { static let a: StaticString = "more" }')
        self.assertIn("more", self.write()["names"])
        # Without its type only the extension itself leads to it: the search for StaticString does not.
        self.put(self.ios, "Packages/PlainKit/Sources/WebEngine/A.swift", 'extension /* {} */ Signposts { static let a = "more" }')
        self.refuses("A.swift:1")
        self.put(self.ios, "Packages/PlainKit/Sources/WebEngine/A.swift", 'typealias S =\n    Signposts\n')
        self.refuses("A.swift:")

    def test_the_pin_has_627(self):
        made = json.loads((ROOT / "contract/generated/signposts.json").read_text())
        self.assertEqual((made["count"], len(made["names"])), (627, 627))
        for name in ("launch", "nearby.toggle", "wallet.show", "messages.banNotice"):
            self.assertIn(name, made["names"])


if __name__ == "__main__":
    unittest.main()
