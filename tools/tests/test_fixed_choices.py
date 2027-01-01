"""tools/parity/fixed-choices.py: the values Plain decides, read from the Swift and compared with the Kotlin."""
import json
import unittest

from parity_case import ROOT, ParityCase

BASE = "Packages/PlainKit/Sources/BrowserCore/"
FILE = BASE + "FixedChoices.swift"
SWIFT = '''import Foundation
/// The choices.
public enum FixedChoices {
    /// A reason. public static let no = 1
    public static let engine = SearchEngine.google
    public static let after: TimeInterval = 4 * 3600
    public static let fade: Duration = .milliseconds(350)
    public static let hold = Duration.seconds(2)
    public static let third = 1.0 / 3
    public static let whole: Double = 16
    public static let halved = 7 / 2
    public static let bytes = 3 << 20 + 1
    public static let same: Double = third
    public static let ink: (light: CGFloat, dark: CGFloat) = (0.62, 0.78)
    public static let columns = (narrow: 2, wide: 4)
    public static let range: ClosedRange<Double> = (1.0 / 4)...0.6
    public static let names: Set<String> = [
        "b", "a", // two
    ]
    public static let kinds: Set<Article.Kind> = [.fix, .problem]
    public static let rates: [Double: Float] = [0.75: 0.43, 1: 0.5]
    public static let steps: [(side: Int, least: Int)] = [(1280, 2_400_000), (960, 1)]
    public static let none: Look? = nil
    public static let word = String(localized: "Settings")
    public static let isOn = true
    public static let below: Double = -8
    static let hidden: Character = "@"
    public static func url(host: String) -> URL { URL(string: "https://\\(host)/")! }
    public static var language: String? { nil }
    public enum Server: String { case dev, prod
        static let inside = 3 }
    #if DEBUG
    public static let debugOnly = 5
    #endif
}
'''
OTHER = '''struct SearchEngine { static let limit = 3 }
extension SearchEngine { static let google = SearchEngine(name: "g") }
enum Article { enum Kind { case fix(Int), problem } }
public struct VideoFit { static let mine = 1 }
public extension FixedChoices {
    static let elsewhere = 0.92
}
'''


class FixedChoices(ParityCase):
    tool, output = "fixed-choices.py", "fixed-choices.json"

    def setUp(self):
        super().setUp()
        self.put(self.ios, FILE, SWIFT)
        self.put(self.ios, BASE + "VideoFit.swift", OTHER)

    def with_line(self, line):
        self.put(self.ios, FILE, SWIFT.replace("    #if DEBUG", line + "\n    #if DEBUG"))

    def test_the_values(self):
        made = self.write()
        values = {name: entry["value"] for name, entry in made["values"].items()}
        self.assertEqual(values, {
            "engine": {"case": "google"}, "after": 14400.0, "fade": {"seconds": 0.35}, "hold": {"seconds": 2.0},
            "third": 1.0 / 3, "whole": 16.0, "halved": 3, "bytes": 3145729, "same": 1.0 / 3,
            "ink": {"tuple": [["light", 0.62], ["dark", 0.78]]}, "columns": {"tuple": [["narrow", 2], ["wide", 4]]},
            "range": {"from": 0.25, "through": 0.6}, "names": {"set": ["b", "a"]}, "kinds": {"set": [{"case": "fix"}, {"case": "problem"}]},
            "rates": {"map": [[0.75, 0.43], [1.0, 0.5]]},
            "steps": [{"tuple": [["side", 1280], ["least", 2400000]]}, {"tuple": [["side", 960], ["least", 1]]}],
            "none": None, "word": {"localized": "Settings"}, "isOn": True, "below": -8.0, "hidden": "@", "debugOnly": 5, "elsewhere": 0.92,
        })
        self.assertEqual(made["values"]["elsewhere"]["file"], "BrowserCore/VideoFit.swift")
        self.assertEqual(made["values"]["debugOnly"]["only in"], "DEBUG")
        self.assertEqual({name: made["values"][name]["type"] for name in ("after", "third", "halved", "columns", "engine", "hold", "same")},
                         {"after": "TimeInterval", "third": "Double", "halved": "Int", "columns": "(narrow: Int, wide: Int)",
                          "engine": "SearchEngine", "hold": "Duration", "same": "Double"})
        self.assertEqual({name: entry["kind"] for name, entry in made["code"].items()}, {"url(host:)": "func", "language": "var", "Server": "enum"})
        self.assertEqual(made["files"], ["BrowserCore/FixedChoices.swift", "BrowserCore/VideoFit.swift"])

    def test_code_that_changes_is_seen_and_a_comment_is_not(self):
        before = self.write()
        self.put(self.ios, FILE, SWIFT.replace("https", "http"))
        self.assertNotEqual(self.write()["code"]["url(host:)"], before["code"]["url(host:)"])
        self.put(self.ios, FILE, SWIFT.replace("/// A reason.", "/// Another\n\n    ///"))
        self.assertEqual(self.write(), before)

    def test_unknown_forms_stop_it(self):
        for line in ("static let broken = compute(3)", "static let broken = 5 % 3", "static let broken = isOn ? 1 : 2",
                     "static let broken = [1, 2].count", "static let broken = names.union([\"x\"])", "static let broken = missing",
                     "static let broken: Weird = 3", "static let broken = 0..<4", "static let broken = \"a\\(isOn)\"",
                     "static let a = 1, broken = 2", "static var broken = 3", "static let broken: Int = 1.5",
                     "static let broken = { 3 }()", "static let broken = 1 / 0", "static let broken: Set<String> = \"a\"",
                     "static let (a, broken) = (1, 2)", "let broken = 3", "static let broken: Int", "typealias Broken = Int",
                     "@Flag static let broken = 1", "static let broken = 3 as Double", "static let broken: Double = halved",
                     "static let broken = [1, \"a\"]", "static let broken = whole2", "static let broken = broken",
                     "static let after = 3", "static let broken = 0x1p3", "static let broken = Duration.hours(3)",
                     "#if os(macOS)\n#elseif DEBUG\nstatic let broken = 1\n#endif", "static let broken: (a: Int, b: Int) = (b: 1, a: 2)",
                     "static let broken = FixedChoices.halved", "static let broken = Self.halved", "static let broken = BrowserCore.FixedChoices.halved",
                     "static let broken: Double = Self.whole", "static let broken = OtherRules.limit", "static let broken = SearchEngine.limit", "static let broken: Set<Article.Kind> = [.gone]", "static let broken: Int32 = 4 << 30",
                     "static let broken = 4 << 62", "static let broken = 1 << 64", "static let broken = 0 << 64", "static let broken: UInt8 = 256", "static let broken: Float = 0.1 * 3"):
            with self.subTest(line):
                self.with_line("    " + line)
                self.refuses("FixedChoices.swift:")

    def test_ways_to_hide_an_extension_stop_it(self):
        for text in ("typealias Choices = FixedChoices\nextension Choices { static let a1 = 1 }\n", "extension FixedChoices.Server { static let a1 = 1 }\n",
                     "extension FixedChoices: Sendable { static let a1 = 1 }\n", "struct FixedChoices { }\n", "enum FixedChoices { static let a1 = 1 }\n"):
            with self.subTest(text):
                self.put(self.ios, "Packages/PlainKit/Sources/Messages/Hidden.swift", text)
                self.refuses("Hidden.swift:")

    def test_an_extension_with_a_comment_in_its_head_is_found(self):
        self.put(self.ios, BASE + "B.swift", "extension /* {} */ FixedChoices { static let commented = 2 }\nextension\n// {\nFixedChoices { static let split = 3 }\n")
        values = self.write()["values"]
        self.assertEqual((values["commented"]["value"], values["split"]["value"]), (2, 3))

    KOTLIN = '''package dev.x
object FixedChoices {
    /** A reason, with val no = 1. */
    val engine = SearchEngine.GOOGLE
    val after: Duration = 4.hours
    val fade = 350.milliseconds
    val hold: Duration = 2.seconds
    const val third = 1.0 / 3
    const val whole = 16.0
    const val halved: Int = 7 / 2
    const val bytes = (3 shl 20) + 1
    const val same = third
    val ink = LightDark(light = 0.62f, dark = 0.78f)
    val columns = Columns(2, 4)
    val range = (1.0 / 4)..0.6
    val names = setOf("a", "b")
    val kinds: Set<Article.Kind> = setOf(Article.Kind.FIX, Article.Kind.PROBLEM)
    val rates = mapOf(0.75 to 0.43f, 1.0 to 0.5f)
    val steps = listOf(Step(1280, 2_400_000), Step(side = 960, least = 1))
    val none: Look? = null
    val word = Localized("Settings")
    const val isOn = true
    const val below = -8.0
    internal const val hidden = '@'
    fun url(host: String): String = "https://$host/"
    enum class Server { DEV, PROD }
    const val debugOnly = 5
}
val FixedChoices.elsewhere: Double get() = 0.92
val FixedChoices.language: String?
    get() = null
'''
    OVERRIDES = {"different": {}, "not on Android": {}, "time": {}, "Android only": {}}
    PLACE = "core/browser-core/src/main/kotlin/FixedChoices.kt"

    def android(self, kotlin=None, **overrides):
        self.put(self.root, self.PLACE, kotlin or self.KOTLIN)
        self.put(self.root, "parity/fixed-choices-overrides.json", json.dumps({**self.OVERRIDES, **{k.replace("_", " "): v for k, v in overrides.items()}}))

    def test_the_same_values_pass(self):
        self.write()
        self.passes("C1.1")
        self.android()
        self.passes("23 values")

    def test_every_changed_kotlin_value_fails(self):
        self.write()
        for name, old, new in (("engine", "GOOGLE", "BING"), ("after", "4.hours", "4.minutes"), ("fade", "350", "351"), ("third", "1.0 / 3", "0.3333"),
                               ("bytes", "3 shl 20", "3 shl 21"), ("bytes", "(3 shl 20) + 1", "3 shl 20 + 1"), ("ink", "dark = 0.78f", "dark = 0.79f"), ("ink", "light = 0.62f, dark = 0.78f", "dark = 0.62f, light = 0.78f"),
                               ("range", "..0.6", "..0.7"), ("names", '"a", "b"', '"a"'), ("rates", "0.43f", "0.44f"), ("steps", "2_400_000", "2_400_001"),
                               ("none", "? = null", "? = Look.DARK"), ("isOn", "true", "false"), ("below", "-8.0", "8.0"), ("hidden", "'@'", "'#'"),
                               ("elsewhere", "0.92", "0.93"), ("after", "Duration = 4.hours", "Double = 14400.0")):
            with self.subTest(name + new):
                self.assertIn(old, self.KOTLIN)
                self.android(self.KOTLIN.replace(old, new, 1))
                self.fails(name + ": ")

    def test_a_translated_word_is_marked_as_one(self):
        self.write()
        self.android()
        self.passes("23 values")
        for text in ('"Settings"', 'Localized("Setting")', 'Other("Settings")', 'Localized("Settings", "more")'):
            with self.subTest(text):
                self.android(self.KOTLIN.replace('Localized("Settings")', text))
                self.fails("word: ")

    def with_big(self, swift_text, kotlin_text, **overrides):
        self.with_line("    public static let big: %s" % swift_text)
        self.write()
        self.android(self.KOTLIN.replace("    /** A", "    const val big = %s\n    /** A" % kotlin_text), **overrides)

    def test_integers_are_kotlins_and_compare_exactly(self):
        big = "Int64 = 4 << 30"
        for text in ("4L shl 30", "4_294_967_296", "4L * 1024 * 1024 * 1024", "2147483648L + 2147483648L"):
            with self.subTest(text):
                self.with_big(big, text)
                self.passes()
        for text in ("4 shl 30", "4 * 1024 * 1024 * 1024", "2147483647 + 2147483649 - 2147483647 + 1 shl 70", "1 shl 32", "4294967296.0", "4294967297",
                     "4_294_967_296.seconds", "9223372036854775808"):
            with self.subTest(text):
                self.with_big(big, text)
                self.fails("big: ")
        exact = "UInt64 = 1_805_068_800_000"
        self.with_big(exact, "1_805_068_800_000L")
        self.passes()
        for text in ("1_805_068_800_001L", "1805068800001.0", "1805068800000.0", "1_805_068_800_000.seconds", "1_805_068_800_000.milliseconds"):
            with self.subTest(text):
                self.with_big(exact, text)
                self.fails("big: ")

    def test_a_plain_number_is_time_only_when_it_is_marked(self):
        seconds = {"big": {"unit": "seconds", "reason": "The name says seconds."}}
        self.with_big("Double = 0.35", "350.milliseconds")
        self.fails("big: ")
        self.with_big("Double = 0.35", "350.milliseconds", time=seconds)
        self.passes()
        self.with_big("Double = 0.35", "0.35", time=seconds)
        self.fails("big: ")
        self.with_big("[Int] = [300, 1_500]", "listOf(300.milliseconds, 1.5.seconds)", time={"big": {"unit": "milliseconds", "reason": "Ms."}})
        self.passes()
        self.with_big("[Int] = [300, 1_500]", "listOf(300.milliseconds, 1501.milliseconds)", time={"big": {"unit": "milliseconds", "reason": "Ms."}})
        self.fails("big: ")
        for wrong in ({"big": {"unit": "weeks", "reason": "x"}}, {"big": {"unit": "seconds", "reason": ""}}, {"big": {"unit": "seconds"}},
                      {"nothing": {"unit": "seconds", "reason": "x"}}, {"names": {"unit": "seconds", "reason": "x"}}, {"after": {"unit": "seconds", "reason": "x"}}):
            with self.subTest(str(wrong)):
                self.with_big("Double = 0.35", "0.35", time=wrong)
                self.fails([*wrong][0])

    def test_a_length_between_two_nanoseconds_stops_it(self):
        self.write()
        for text in ("2.5.nanoseconds * 125_000_000", "0.5.nanoseconds", "0.0025.microseconds", "350.milliseconds * 0.3333333333", "1.nanoseconds * 1.5",
                     "1.0.nanoseconds / 2.0", "(1.0 / 3).seconds", "-2.5.nanoseconds"):
            with self.subTest(text):
                self.with_big("Duration = .milliseconds(250)", text)
                self.fails("big: ", "nanosecond")
        for text in ("0.25.seconds", "250.0.milliseconds", "2.5.microseconds * 100_000", "0.5.seconds * 0.5", "1.seconds / 4", "0.5.seconds / 2.0"):
            with self.subTest(text):
                self.with_big("Duration = .milliseconds(250)", text)
                self.passes()

    def test_kotlin_float_arithmetic_and_shifts_past_the_width_stop_it(self):
        self.write()
        for line in ("val broken = 0.1f * 3", "val broken = 0 shl 32", "val broken = 0L shl 64", "val broken = 0 shl -1", "val broken = 0 shl 1L", "val broken = 1 shl -1", "val broken = FixedChoices.whole",
                     "val broken = this.whole", "val broken = 3u", "val broken = 0xFFUL", "val broken = -2147483648 - 1L - 9223372036854775807L - 9L"):
            with self.subTest(line):
                self.android(self.KOTLIN.replace("    /** A", "    " + line + "\n    /** A"), Android_only={"broken": "x"})
                self.fails("FixedChoices.kt:")

    def test_a_changed_swift_value_fails(self):
        self.put(self.ios, FILE, SWIFT.replace(".milliseconds(350)", ".milliseconds(300)"))
        self.write()
        self.android()
        self.fails("fade: ")

    def test_missing_and_extra_names_fail(self):
        self.write()
        self.android(self.KOTLIN.replace("    val fade = 350.milliseconds\n", ""))
        self.fails("fade: ")
        self.android(self.KOTLIN.replace("    fun url(host: String): String = \"https://$host/\"\n", ""))
        self.fails("url(host:): ")
        self.android(self.KOTLIN + "val FixedChoices.mine: Int get() = 1\n")
        self.fails("mine: ")
        self.android(self.KOTLIN + "val FixedChoices.mine: Int get() = 1\n", Android_only={"mine": "Android asks for it."})
        self.passes()

    def test_a_value_and_a_function_of_one_name_are_both_asked_for(self):
        both, one = "Int = 1\n    public static func big(bytes: Int) -> Int { bytes }", "Int = 1"
        self.with_big(both, "1\n    fun big(bytes: Int): Int = bytes")
        self.passes()
        self.with_big(both, "1")
        self.fails("big(bytes:): missing")
        self.with_big(one, "1\n    fun big(bytes: Int): Int = bytes")
        self.fails("big(: ")

    def test_a_difference_needs_both_values_and_a_reason(self):
        self.write()
        other = self.KOTLIN.replace("350", "400")
        good = {"iOS": {"seconds": 0.35}, "Android": {"seconds": 0.4}, "reason": "Why."}
        self.android(other, different={"fade": good})
        self.passes()
        for wrong in ({**good, "iOS": {"seconds": 0.3}}, {**good, "Android": {"seconds": 0.5}}, {**good, "reason": " "}, {"reason": "Why."}):
            with self.subTest(str(wrong)):
                self.android(other, different={"fade": wrong})
                self.fails("fade")
        self.android(different={"fade": good})
        self.fails("fade")
        self.android(different={"nothing": good})
        self.fails("nothing")

    ONCE = "val FixedChoices.speeds get() = speedsValue\nprivate val speedsValue = listOf(0.75, 1.0)\n"

    def once(self, kotlin):
        self.with_line("    public static let speeds: [Double] = [0.75, 1]\n    public static let half = 0.5")
        self.write()
        self.android(self.KOTLIN + "val FixedChoices.half get() = 0.5\n" + kotlin)

    def test_an_object_is_built_once_in_a_private_val_behind_its_property(self):
        for text in (self.ONCE, self.ONCE.replace("speeds get", "speeds: List<Double> get").replace("speedsValue =", "speedsValue: List<Double> ="),
                     self.ONCE.replace("private", "/** Why. */\nprivate"), self.ONCE.replace("1.0)", "FixedChoices.half + FixedChoices.half)"),
                     self.ONCE + "private fun help(a: Int): Int { val b = a; return b }\nprivate class Help(private val a: Int)\n"):
            with self.subTest(text):
                self.once(text)
                self.passes()

    def test_the_private_val_is_strict(self):
        for text, fault in ((self.ONCE.replace("0.75", "0.8"), "speeds: "),
                            (self.ONCE + "private val speedsValue2 = listOf(1.0)\n", "FixedChoices.kt:"),
                            (self.ONCE + "private val other = 3\n", "FixedChoices.kt:"),
                            ("private val other = 3\n" + self.ONCE, "FixedChoices.kt:"),
                            (self.ONCE + "val other = 3\n", "FixedChoices.kt:"),
                            (self.ONCE.replace("speedsValue", "ratesValue"), "FixedChoices.kt:"),
                            (self.ONCE.replace("private val speedsValue", "private val speedValue"), "speeds: "),
                            (self.ONCE.replace("private val speedsValue", "private val FixedChoices.speedsValue"), "speeds: "),
                            (self.ONCE.replace("private ", ""), "speeds: "), (self.ONCE.replace("private ", "internal "), "speeds: "),
                            (self.ONCE.replace("private val", "private var"), "speeds: "), (self.ONCE.replace(" = listOf(0.75, 1.0)", " by lazy { 3 }"), "FixedChoices.kt:"),
                            (self.ONCE.replace("= listOf(0.75, 1.0)", "get() = listOf(0.75, 1.0)"), "FixedChoices.kt:"),
                            (self.ONCE.replace("\nprivate", "\nfun helper() = 1\nprivate"), "speeds: "), (self.ONCE.split("private")[0], "speeds: "),
                            ("private val speedsValue = listOf(0.75, 1.0)\nval FixedChoices.speeds get() = speedsValue\n", "FixedChoices.kt:"),
                            (self.ONCE.replace("1.0)", "half + half)"), "speeds: "), (self.ONCE.replace("1.0)", "1.0 + helper)"), "speeds: ")):
            with self.subTest(text):
                self.once(text)
                self.fails(fault)

    def test_a_private_val_does_not_ask_for_one_that_may_not_be_there_yet(self):
        self.with_line("    public static let speeds: [Double] = [0.75, 1]\n    public static let two: [[Double]] = [[0.75, 1]]")
        self.write()
        self.android(self.KOTLIN + "val FixedChoices.two get() = twoValue\nprivate val twoValue = listOf(FixedChoices.speeds)\n" + self.ONCE)
        self.fails("two: ")

    def test_an_object_built_on_each_read_stops_it(self):
        for text in ("listOf(0.75, 1.0)", "setOf(0.75)", "0.75..1.0", "Two(0.75, 1.0)", 'Localized("a")', '"a" to "b"', "emptyList()"):
            with self.subTest(text):
                self.once("val FixedChoices.speeds get() = %s\n" % text)
                self.fails("speeds: ", "each read")
                self.android(self.KOTLIN.replace("    /** A", "    val broken get() = %s\n    /** A" % text, 1))
                self.fails("broken: ", "each read")

    def test_unknown_kotlin_stops_it(self):
        self.write()
        for line in ("val broken = compute()", "val broken by lazy { 3 }", "var broken = 3", "val broken = 5 % 3", 'val broken = "a$x"',
                     "val broken = if (isOn) 1 else 2", "init { }", "val broken = 3.weeks", "lateinit val broken: Int", "@Flag val broken = 1"):
            with self.subTest(line):
                self.android(self.KOTLIN.replace("    /** A", "    " + line + "\n    /** A"))
                self.fails("FixedChoices.kt:")

    def test_the_pin_has_42_files_and_the_four_values_of_video_fit(self):
        made = json.loads((ROOT / "contract/generated/fixed-choices.json").read_text())
        self.assertEqual(len(made["files"]), 42)
        self.assertEqual(sum("FixedChoices" in name for name in made["files"]), 41)
        video = {name: entry["value"] for name, entry in made["values"].items() if entry["file"] == "BrowserCore/VideoFit.swift"}
        step = lambda side, least, most: {"tuple": [["longSide", side], ["least", least], ["most", most]]}
        self.assertEqual(video, {
            "messagesVideoSteps": [step(1280, 2400000, 8000000), step(960, 1400000, 5000000), step(640, 850000, 2500000)],
            "messagesVideoSoundBitrate": 96000, "messagesVideoFill": 0.92, "messagesSealingRoom": 25600})


if __name__ == "__main__":
    unittest.main()
