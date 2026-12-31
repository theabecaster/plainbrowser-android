// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserImport
import BrowserCore
import Foundation
@testable import Storage
import Testing

/// contract/vectors/storage/import.json: made-up files of other browsers, and what the iPhone reads in them or why it refuses them.
@Suite struct PlainContractExportImport {
    /// Before the day of any run: the iPhone asks the real clock whether a date lies in the future.
    static let now = Date(timeIntervalSince1970: 1_790_000_000)

    private static func micros(_ date: Date) -> ContractValue { ContractValue(Int((date.timeIntervalSince1970 * 1_000_000).rounded())) }
    private static func micros(_ date: Date?) -> ContractValue { date.map { micros($0) } ?? .null }

    private static func value(_ contents: ImportContents) -> ContractValue {
        [
            "favorites": .array(contents.favorites.map { [.string($0.url.absoluteString), ContractValue($0.title)] }),
            "reading_list": .array(contents.readingList.map { [.string($0.url.absoluteString), ContractValue($0.title), micros($0.addedAt)] }),
            "history": .array(contents.historySources.map { source in
                ["name": ContractValue(source.name), "pages": .array(source.pages.map {
                    [.string($0.url.absoluteString), ContractValue($0.title), micros($0.date), $0.count.map { ContractValue($0) } ?? .null]
                })]
            }),
        ]
    }

    private static func bytes(_ data: Data) -> (String, ContractValue) {
        // Text where a person can read it; hex where the bytes are the point.
        if let text = String(data: data, encoding: .utf8), Data(text.utf8) == data, !text.unicodeScalars.contains(where: { $0.value == 0 }) { return ("text", .string(text)) }
        return ("hex", ContractValue(data))
    }

    private static func read(_ name: String, _ files: [(String, Data)]) async throws -> ContractValue {
        let folder = FileManager.default.temporaryDirectory.appending(path: "PlainContractImport-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        var urls: [URL] = []
        for (name, data) in files {
            let file = folder.appending(path: name)
            try data.write(to: file)
            urls.append(file)
        }
        let answer: ContractValue
        do {
            answer = value(try await ImportReader.read(urls, now: now))
        } catch let failure as ImportFailure {
            answer = ["refused": .string("\(failure)")]
        }
        return ["case": .string(name), "files": .array(files.map { .object([("name", .string($0.0)), bytes($0.1)]) }), "read": answer]
    }

    // MARK: History

    private static func ago(_ days: Double) -> Int64 { Int64((now.timeIntervalSince1970 - days * 86_400) * 1_000_000) }
    private static func safari(_ entries: String) -> Data { Data(#"{"metadata":{"browser_name":"Safari","data_type":"history","schema_version":1},"history":[\#(entries)]}"#.utf8) }
    private static func takeout(_ entries: String) -> Data { Data(#"{"Browser History":[\#(entries)]}"#.utf8) }

    private static let entries = """
        {"url":"https://maps.example/","time_usec":\(ago(1)),"visits_count":1,"destination_url":"https://www.maps.example/","destination_time_usec":\(ago(1) + 10)},
        {"url":"https://www.maps.example/","title":"Maps","time_usec":\(ago(1) + 10),"visits_count":6,"source_url":"https://maps.example/"},
        {"url":"https://broken.example/","time_usec":\(ago(2)),"visits_count":1,"latest_visit_was_load_failure":true},
        {"url":"https://once-broken.example/","time_usec":\(ago(2)),"visits_count":2,"latest_visit_was_load_failure":true},
        {"url":"https://old.example/","title":"Old","time_usec":\(ago(400)),"visits_count":3},
        {"url":"https://news.example/","title":"News &amp; <b>more</b>","time_usec":\(ago(3)),"visits_count":20}
        """

    /// One entry each, in its own file: what a field may be.
    private static let fields: [(String, String)] = [
        ("a count that is text", #""visits_count":"5""#), ("a count with a fraction", #""visits_count":2.9"#), ("a count below one", #""visits_count":-4"#),
        ("a count written with an exponent", #""visits_count":1.2e1"#), ("a count over the limit", #""visits_count":2000000"#), ("a count that is true", #""visits_count":true"#),
        ("a count that is null", #""visits_count":null"#), ("no count", #""x":1"#), ("a title that is a number", #""title":7"#), ("a title that is null", #""title":null"#),
        ("a title of spaces", #""title":" \n\t ""#), ("an escaped title", #""title":"\u0041\ud83d\ude80\n\"b\" \\ \/ c""#), ("a target that is null", #""destination_url":null"#),
        ("a target that is text", #""destination_url":"""#), ("a failure that is a number", #""latest_visit_was_load_failure":1"#), ("a failure that is text", #""latest_visit_was_load_failure":"true""#),
        ("a member twice", #""title":"first","title":"second""#), ("a nested member", #""more":{"title":"inner","list":[1,[2,{"a":[]}]]}"#),
        ("half a pair", #""title":"a\ud83db""#), ("a zero in a title", #""title":"a\u0000b""#), ("a long title", "\"title\":\"\(String(repeating: "\u{E9}", count: 1_200))\""),
        ("a tag in a title", #""title":"a <i>b</i> 1 < 2""#), ("letters of other scripts", "\"title\":\"\u{65E5}\u{672C} \u{A0}\u{2003} \u{1F469}\u{200D}\u{1F680}\""),
    ]
    private static var dates: [(String, String)] {
        [
            ("seconds", "1789900000"), ("milliseconds", "1789900000000"), ("microseconds with a fraction", "\(ago(5)).5"), ("an exponent", "1.7899e15"), ("text", "\"\(ago(5))\""),
            ("zero", "0"), ("before 1990", "600000000000000"), ("the year 2100", "4102444800000000"), ("a year ago to the second", "\(ago(365))"), ("a second more than a year ago", "\(ago(365) - 1_000_000)"),
            ("negative", "-5"), ("too large for a long", "99999999999999999999999"), ("true", "true"),
        ]
    }

    /// Whole files: what is JSON at all to the iPhone, with an entry that counts only when it is.
    private static var forms: [(String, Data)] {
        let entry = #"{"url":"https://form.example/","time_usec":\#(ago(5))}"#
        let whole = String(decoding: safari(entry), as: UTF8.self)
        func with(_ extra: String) -> Data { Data((String(whole.dropLast()) + "," + extra + "}").utf8) }
        let values = [
            "01", "1.", ".5", "-", "-0", "+1", "1e5", "1e", "1E+3", "1e400", "-1e400", "0x10", "NaN", "Infinity", "nul", "TRUE", "''", "\"a\tb\"", "\"a\nb\"", #""\x""#, #""\u12""#, #""\ud800""#, #""\udc00\ud800""#, "[1,]", "[,]", "[1 2]",
            "{\"a\":1,}", "{\"a\"}", "{a:1}", "{1:2}", "{\"a\" 1}", "[", "\"a", "/* no */1", "1//", "9223372036854775808", "-9223372036854775809", "123456789012345678901234567890", "\"\u{7F}\"", "\"\u{2028}\"", "\"\u{FEFF}\"", "\u{A0}1", "\u{0C}1", "0.1e-7", "-01", "1.5.2", "\"\\/\"", "\"\\'\"",
            String(repeating: "[", count: 60) + String(repeating: "]", count: 60),
        ]
        var forms = values.map { ("a member \($0.prefix(40))", with(#""extra":\#($0)"#)) }
        forms += [
            ("a mark before it", Data([0xEF, 0xBB, 0xBF]) + Data(whole.utf8)), ("spaces around it", Data((" \r\n\t" + whole + "\n \n").utf8)), ("something after it", Data((whole + "x").utf8)), ("a zero after it", Data(whole.utf8) + Data([0])),
            ("UTF-16 with a mark", Data([0xFF, 0xFE]) + whole.data(using: .utf16LittleEndian)!), ("UTF-16 without a mark", whole.data(using: .utf16LittleEndian)!), ("UTF-16, large end first", whole.data(using: .utf16BigEndian)!),
            ("UTF-32", whole.data(using: .utf32LittleEndian)!), ("Latin-1 letters", Data(whole.utf8).dropLast() + Data(#","t":""#.utf8) + Data([0xE9, 0x22, 0x7D])),
            ("a letter of UTF-8 cut off", Data(whole.utf8).dropLast() + Data(#","t":""#.utf8) + Data([0xE2, 0x82, 0x22, 0x7D])), ("an overlong letter", Data(whole.utf8).dropLast() + Data(#","t":""#.utf8) + Data([0xC0, 0x80, 0x22, 0x7D])),
            ("a list", Data("[\(whole)]".utf8)), ("a number", Data("5".utf8)), ("nothing", Data()), ("only spaces", Data("  ".utf8)), ("an empty object", Data("{}".utf8)), ("cut in the middle", Data(whole.utf8.prefix(whole.utf8.count - 30))),
            ("history before metadata", Data(#"{"history":[\#(entry)],"metadata":{"data_type":"history"}}"#.utf8)), ("history that is no list", Data(#"{"metadata":{"data_type":"history"},"history":{}}"#.utf8)),
            ("payment cards", Data(#"{"metadata":{"data_type":"payment_cards"},"payment_cards":[]}"#.utf8)), ("metadata alone", Data(#"{"metadata":null}"#.utf8)), ("an entry that is no object", safari("5,null,[],\"a\",\(entry)")),
            ("an escaped member name", Data(#"{"meta\u0064ata":{"data_type":"history"},"hist\u006fry":[\#(entry)]}"#.utf8)), ("both kinds", Data(#"{"metadata":{"data_type":"history"},"history":[],"Browser History":[\#(entry)]}"#.utf8)),
            ("both kinds, no metadata", Data(#"{"history":[\#(entry)],"Browser History":[\#(entry)]}"#.utf8)), ("Takeout that is no list", Data(#"{"Browser History":5}"#.utf8)), ("a list of nothing", takeout("")),
            ("history twice", Data(#"{"metadata":{"data_type":"history"},"history":[\#(entry)],"history":[]}"#.utf8)),
        ]
        return forms
    }

    // MARK: Zips

    private static var zips: [(String, Data)] {
        let bookmarks = Data(BrowserImportTests.safariBookmarks.utf8), history = safari(entries)
        let work = safari(#"{"url":"https://work.example/","title":"Work","time_usec":\#(ago(1)),"visits_count":2}"#)
        let export: [(name: String, data: Data, deflate: Bool)] = [
            ("Safari Export/Bookmarks.html", bookmarks, true), ("Safari Export/Passwords.csv", Data("Title,URL,Username,Password\n".utf8), false),
            ("Safari Export/PaymentCards.json", Data(#"{"metadata":{"data_type":"payment_cards"},"payment_cards":[]}"#.utf8), true), ("__MACOSX/._Bookmarks.html", Data("junk".utf8), false), ("Safari Export/History.json", history, true),
        ]
        let whole = ZipBuilder.zip(export), one = ZipBuilder.zip([("Bookmarks.html", bookmarks, true)])
        func changed(_ data: Data, _ change: (inout Data) -> Void) -> Data { var copy = data; change(&copy); return copy }
        return [
            ("Safari's export", whole),
            ("two profiles", ZipBuilder.zip(export + [("Safari Export/History - Work.json", work, false)])),
            ("three profiles", ZipBuilder.zip([("a/Historial (Casa).json", work, true), ("a/Historial.json", history, true), ("a/Other.json", work, true)])),
            ("no default profile's name", ZipBuilder.zip([("History - Home.json", work, true), ("History - Work.json", history, true)])),
            ("64-bit sizes", ZipBuilder.zip(export, zip64: true)), ("wrong sum", ZipBuilder.zip([("Bookmarks.html", bookmarks, true)], crc: { _ in 0x1234 })), ("encrypted", ZipBuilder.zip([("Bookmarks.html", bookmarks, false)], flags: 1)),
            ("encrypted passwords beside bookmarks", whole), ("passwords only", ZipBuilder.zip([("Passwords.csv", Data("Title,URL\n".utf8), true)])), ("no entry", ZipBuilder.zip([])),
            ("cut in the middle", whole.prefix(200)), ("cut before its end", whole.dropLast(10)), ("a comment after it", changed(whole) { $0[$0.count - 2] = 5; $0.append(Data("hello".utf8)) }), ("something after it", whole + Data("junk".utf8)),
            ("directory elsewhere", changed(whole) { $0[$0.count - 6] ^= 0xFF }), ("one entry too many", changed(whole) { $0[$0.count - 12] += 1 }), ("one entry too few", changed(whole) { $0[$0.count - 12] -= 1 }),
            ("a size that is too small", changed(one) { let at = $0.count - 22 - 46 - 14 + 24; $0[at] = 5; $0[at + 1] = 0 }), ("large sizes in a field that is too short for them", changed(ZipBuilder.zip([("Bookmarks.html....", bookmarks, true)])) { data in
                // The name's last four signs become a field that says 24 and has none: is what follows the directory read?
                let at = data.count - 22 - 46 - 18
                data[at + 28] = 14; data[at + 30] = 4
                data.replaceSubrange(at + 60..<at + 64, with: [1, 0, 24, 0] as [UInt8])
                for index in 20..<28 { data[at + index] = 0xFF }
            }), ("a method nobody knows", changed(one) { $0[$0.count - 22 - 46 - 14 + 10] = 12 }),
            ("a name that leads out", ZipBuilder.zip([("../../../Bookmarks.html", bookmarks, true), ("/etc/History.json", history, true)])), ("names in capitals", ZipBuilder.zip([("BOOKMARKS.HTML", bookmarks, true), ("a.HTM", bookmarks, false)])),
            ("hidden files and folders", ZipBuilder.zip([(".Bookmarks.html", bookmarks, true), ("x.html/", Data(), false), ("y/.z/b.html", bookmarks, true)])), ("a zip in it", ZipBuilder.zip([("inner.json", one, false), ("inner.zip", one, false)])),
            ("text that is no import", ZipBuilder.zip([("readme.html", Data("hello".utf8), true)])), ("damaged history beside bookmarks", ZipBuilder.zip([("b.html", bookmarks, true), ("History.json", history.dropLast(9), true)])),
            ("more files than are read", ZipBuilder.zip((0..<66).map { ("\($0).html", Data("<DL><DT><A HREF=\"https://n\($0).example/\">\($0)</A></DL>".utf8), false) })),
        ]
    }

    // MARK: Bookmark files

    private static let pieces = [
        "<DL><p>", "</DL><p>", "<DL>", "</DL>", "<dl>", "<DT>", "<p>", "<H3>Folder</H3>", "<DT><H3 PERSONAL_TOOLBAR_FOLDER=\"true\">Bar</H3>", "<DT><H3 personal_toolbar_folder='TRUE' ADD_DATE=1>Bar</h3>", "<DT><H3 id=\"com.apple.ReadingList\">Later</H3>",
        "<DT><H3 X=com.apple.ReadingList X=y>No</H3>", "<DT><H3 PERSONAL_TOOLBAR_FOLDER=\"tr&#117;e\">Bar", "<DT><A HREF=\"https://a.example/1\">One</A>", "<DT><A HREF='https://a.example/2' ADD_DATE='1700000000'>Two &amp; <b>half</b></A>", "<A HREF=https://a.example/3 ADD_DATE=1700000000123>Three</A>",
        "<DT><A HREF=\"https://a.example/4\">Four", "<DT><A HREF=\"https://a.example/5\" ICON=\"data:a>b\" ADD_DATE=\"abc\">Five</A>", "<DT><A TITLE=\"broken>Bad</A>", "<DT><A>No address</A>", "<DT><A HREF>Empty</A>", "<DT><A HREF=\"javascript:x\">Script</A>", "<a href = \"https://a.example/6\" >Six</a>",
        "<DT><A HREF=\"https://a.example/7\"/>Seven</A>", "<DT><A HREF\u{A0}=\u{A0}\"https://a.example/8\">Eight</A>", "<DT><A \u{E9}=1 HREF=https://a.example/9\u{2003}ADD_DATE=1700000001>Nine</A>", "<DT><A HREF=\"https://a.example/10\" ADD_DATE=\" 5\">\u{A0}Ten\u{2028}\u{85}x </A>", "<!-- <A HREF=\"https://a.example/11\">In a comment</A> -->",
        "<DT><A HREF=\"https://a.example/a b?q=\u{E9}#\u{1F680}\">Repaired</A>", "<DT><A HREF=\"https://B\u{FC}cher.example/&lt;x&gt;\">Host</A>", "<", ">", "\"", "'", "=", " text ", "\n\t", "<A", "<DT", "</A>", "</H3>", "<DD>Said about it", "<HR>", "<H1>Bookmarks</H1>", "<A\u{0B}HREF=\"https://a.example/12\">Tab</A>", "<A\u{0C}HREF=\"https://a.example/13\">Feed</A>",
        "<DT><A HREF=\"https://a.example/14\" ADD_DATE=\"1.7e9\">e</A>", "<DT><A HREF=\"https://a.example/15\" ADD_DATE=\"0x65000000\">x</A>", "<DT><A HREF=\"https://a.example/16\" ADD_DATE=\"inf\">i</A>", "<DT><A HREF=\"https://a.example/17\" ADD_DATE=\"+1700000000.25\">p</A>", "<DT><A HREF=\"https://a.example/18\" ADD_DATE=\"1700000000 \">s</A>",
    ]

    private static func links(_ data: Data) throws -> ContractValue {
        .object([bytes(data), ("links", .array(try NetscapeBookmarks(data).links.map { [.string($0.url.absoluteString), ContractValue($0.title), micros($0.added), ContractValue($0.inToolbar), ContractValue($0.inReadingList)] }))])
    }

    private static func soups() throws -> [ContractValue] {
        var state: UInt64 = 0x5EED
        func next(_ count: Int) -> Int {
            state = state &* 6_364_136_223_846_793_005 &+ 1_442_695_040_888_963_407
            return Int((state >> 33) % UInt64(count))
        }
        var files = pieces.map { Data($0.utf8) }
        for _ in 0..<700 { files.append(Data((0..<(3 + next(12))).map { _ in pieces[next(pieces.count)] }.joined().utf8)) }
        // The same with a byte that is no UTF-8, or cut anywhere.
        for _ in 0..<150 {
            var data = files[pieces.count + next(700)]
            if next(2) == 0 { data = data.prefix(1 + next(data.count)) } else { data.insert([0xFF, 0xE2, 0xC3, 0x80][next(4)], at: next(data.count)) }
            files.append(Data(data))
        }
        return try files.map(links)
    }

    // MARK: Rules for one value

    private static let addresses = [
        "https://a.example", "https://a.example/", "HTTPS://A.Example/B", "http://a.example:080/x", " \n https://a.example/x \t", "\u{A0}https://a.example/\u{A0}", "\u{200B}https://a.example/", "https://a.example/a b", "https://a.example/\u{E9}?\u{E9}#\u{E9}", "https://b\u{FC}cher.example/", "https://xn--bcher-kva.example/",
        "https://", "https:///a", "https://:80/", "https://user@/x", "https://user:pw@a.example/", "https://a.example/%zz", "https://a b.example/", "https://[::1]/x", "https://[::1", "https:a.example", "https:/a.example", "//a.example/x", "a.example", "", " ",
        "ftp://a.example/", "javascript:alert(1)", "place:sort=8", "about:blank", "chrome://settings", "file:///etc/passwd", "data:text/html,x", "blob:https://a.example/1", "view-source:https://a.example/", "intent://a.example/#Intent;scheme=https;end", "https://a.example/\u{0}x", "https://a.example/\nx",
        "https://a.example/" + String(repeating: "x", count: 8_174), "https://a.example/" + String(repeating: "x", count: 8_175), "https://a.example/" + String(repeating: "\u{E9}", count: 4_087), "https://a.example/" + String(repeating: "\u{E9}", count: 4_088), "https://a.example?x", "https://a.example#x", "https://a.example//", "https://1.2.3.4/", "https://%61.example/", "https://xn--a.example/",
    ]
    private static let titles = [
        "", " ", "a", "a  b\n\nc", "&amp;&lt;&gt;&quot;&apos;&nbsp;x", "&#39;&#x27;&#X27;&#0;&#55296;&#x110000;", "&#1114111;", "&amp", "&;", "&#;", "&#x;", "&#+39;", "&#x+27;", "&#-1;", "&AMP;", "&toolongname1;", "&abcdefghij;", "&a &amp;", "&&amp;", "&amp;lt;", "&lt;b&gt;x", "<b>x</b>", "a<b", "a>b", "<<b>>", "<\n>x", "<>x", "a < b > c",
        "\u{A0}x\u{A0}", "a\u{85}b\u{2028}c\u{2029}d\u{B}e\u{C}f", "a\u{200B}b", "a\u{FEFF}b", "a\u{1680}b\u{180E}c\u{3000}d", "a\u{1C}b\u{1D}c\u{1E}d\u{1F}e", "a\r\nb", " \u{301}x", "x \u{301}y", "e\u{301}", "&#x301;", "e&#x301;", "&#x1F469;&#x200D;&#x1F680;", String(repeating: "e\u{301}", count: 1_001), String(repeating: "\u{1F469}\u{200D}\u{1F680}", count: 1_001),
        String(repeating: "x", count: 999) + " yz", "a\u{0}b", "&\u{301}amp;", "&amp\u{301};", "<b\u{301}>x", "<\u{301}b>x", "&#x26;amp;", "\u{1F1EA}\u{1F1F8}\u{1F1EA}",
    ]
    private static let seconds: [Double] = [
        0, -1, 1, 631_152_000, 631_152_001, 1_700_000_000, 1_700_000_000.123456, 10_000_000_000, 10_000_000_001, 1_700_000_000_000, 1_700_000_000_123_456, 1_700_000_000_123_456_789, 1.7e21, 1.7e300, .infinity, -.infinity, .nan, 4_102_444_800, 999_999_999_999, 631_152_000_500,
    ]

    @Test func write() async throws {
        var cases: [ContractValue] = []
        let safariFile = Data(BrowserImportTests.safariBookmarks.utf8), chromeFile = Data(BrowserImportTests.chromeBookmarks.utf8), history = Self.safari(Self.entries)
        let firefox = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <!-- This is an automatically generated file.
                 It will be read and overwritten.
                 DO NOT EDIT! -->
            <META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">
            <meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'none'; img-src data: *; object-src 'none'"></meta>
            <TITLE>Bookmarks</TITLE>
            <H1>Bookmarks Menu</H1>
            <DL><p>
                <DT><A HREF="https://menu.example/a" ADD_DATE="1700000000" LAST_MODIFIED="1700000000" ICON_URI="https://menu.example/i.png" TAGS="x>y">A</A>
                <DT><H3 ADD_DATE="1700000000" PERSONAL_TOOLBAR_FOLDER="true">Bookmarks Toolbar</H3>
                <DL><p>
                    <DT><A HREF="https://tool.example/">Tool</A>
                </DL><p>
                <HR>
                <DT><A HREF="place:sort=8&maxResults=10">Recent Tags</A>
                <DT><H3 UNFILED_BOOKMARKS_FOLDER="true">Other Bookmarks</H3>
                <DL><p>
                    <DT><A HREF="https://other.example/">Other</A>
                </DL>
            </DL>
            """
        let visits = """
            {"title":"Docs","url":"https://docs.example/","time_usec":\(Self.ago(1)),"page_transition":"LINK"},{"title":"Docs","url":"https://docs.example/","time_usec":\(Self.ago(2)),"page_transition":"TYPED"},
            {"title":"Ancient","url":"https://old.example/","time_usec":\(Self.ago(500))},{"title":"Ext","url":"chrome-extension://abc/page.html","time_usec":\(Self.ago(1))},{"url":"https://older.example/","time_usec":\(Self.ago(3))}
            """
        let picked: [(String, [(String, Data)])] = [
            ("Safari's bookmarks", [("Bookmarks.html", safariFile)]), ("Chrome's bookmarks", [("bookmarks_12_3_26.html", chromeFile)]), ("Firefox's bookmarks", [("bookmarks.html", Data(firefox.utf8))]),
            ("Safari's history", [("History.json", history)]), ("Takeout's history", [("BrowserHistory.json", Self.takeout(visits))]), ("bookmarks and history", [("Bookmarks.html", chromeFile), ("History.json", history)]),
            ("a file that is none beside one that is", [("notes.txt", Data("hello".utf8)), ("Bookmarks.html", chromeFile)]), ("two files that are none", [("notes.txt", Data("hello".utf8)), ("b.txt", Data())]), ("a password file", [("Passwords.csv", Data("Title,URL,Username,Password\n".utf8))]),
            ("bookmarks of nothing", [("d.html", Data("<!DOCTYPE NETSCAPE-Bookmark-file-1><DL><DT><A HREF=\"javascript:x\">x</A></DL>".utf8))]), ("a page with a list and links", [("e.html", Data("<html><dl><dt><a href=\"https://a.example/\">A</a></dl></html>".utf8))]),
            ("a page without a list", [("e.html", Data("<html><a href=\"https://a.example/\">A</a></html>".utf8))]), ("a list that begins too late", [("e.html", Data((String(repeating: " ", count: 4_100) + "<dl><dt><a href=\"https://a.example/\">A</a></dl>").utf8))]),
            ("two history files, one name", [("History.json", history), ("History - Work.json", Self.safari(#"{"url":"https://work.example/","time_usec":\#(Self.ago(1))}"#))]), ("Safari and Takeout", [("History.json", history), ("BrowserHistory.json", Self.takeout(visits))]),
            ("bookmarks in UTF-16", [("b.html", Data([0xFF, 0xFE]) + BrowserImportTests.chromeBookmarks.data(using: .utf16LittleEndian)!)]), ("one address twice", [("History.json", Self.safari(#"{"url":"https://a.example/","title":"New","time_usec":\#(Self.ago(1)),"visits_count":2},{"url":"https://a.example/","title":"Old","time_usec":\#(Self.ago(2)),"visits_count":9}"#))]),
        ]
        for (name, files) in picked { cases.append(try await Self.read(name, files)) }
        for (name, field) in Self.fields { cases.append(try await Self.read("history with \(name)", [("History.json", Self.safari(#"{"url":"https://field.example/","time_usec":\#(Self.ago(5)),\#(field)}"#))])) }
        // Longer than what Android reads in one piece.
        let spaces = String(repeating: " ", count: 65_536)
        for (name, title) in [("spaces before a word", spaces + "word"), ("spaces between two words, and a sign that is no tag", "two\(spaces)< words"), ("tags before a word", String(repeating: "<b> </b>", count: 8_200) + "word")] {
            cases.append(try await Self.read("a bookmark's title with 65,536 \(name)", [("b.html", Data("<DL><DT><A HREF=\"https://title.example/\">\(title)</A></DL>".utf8))]))
            cases.append(try await Self.read("a page's title with 65,536 \(name)", [("History.json", Self.safari(#"{"url":"https://title.example/","title":"\#(title)","time_usec":\#(Self.ago(5))}"#))]))
        }
        let zeros = String(repeating: "0", count: 520)
        for (name, number) in [("a whole number of 521 digits", "1" + zeros), ("a small number with 520 zeros behind its point", "1." + zeros), ("a number with 510 zeros and a large exponent", "1." + String(repeating: "0", count: 510) + "e400")] {
            cases.append(try await Self.read("a member that is \(name)", [("History.json", Self.safari(#"{"url":"https://number.example/","time_usec":\#(Self.ago(5)),"x":\#(number)}"#))]))
        }
        cases.append(try await Self.read("a date with 520 zeros behind its point", [("History.json", Self.safari(#"{"url":"https://number.example/","time_usec":\#(Self.ago(5)).\#(zeros)}"#))]))
        func escaped(_ text: String) -> String { text.utf16.map { "\\u00" + (($0 < 16 ? "0" : "") + String($0, radix: 16)) }.joined() }
        cases.append(try await Self.read("every name in escapes", [("History.json", Data(#"{"\#(escaped("metadata"))":{"\#(escaped("data_type"))":"\#(escaped("history"))"},"\#(escaped("history"))":[{"\#(escaped("url"))":"https://escaped.example/","\#(escaped("time_usec"))":\#(Self.ago(5)),"\#(escaped("visits_count"))":3},{"url":"https://failed.example/","time_usec":\#(Self.ago(5)),"\#(escaped("latest_visit_was_load_failure"))":true},{"url":"https://on.example/","time_usec":\#(Self.ago(5)),"\#(escaped("destination_url"))":"x"}]}"#.utf8))]))
        cases.append(try await Self.read("Takeout's name in escapes", [("BrowserHistory.json", Data(#"{"\#(escaped("Browser History"))":[{"url":"https://escaped.example/","time_usec":\#(Self.ago(5))}]}"#.utf8))]))
        cases.append(try await Self.read("two names in two spellings", [("e\u{301}e\u{301}.json", history), ("\u{E9}\u{E9}x.json", history)]))
        for text in ["0x1.94p30", "0x65000000p0", "0x1.9p", "0x.8p31", "0x6500000.", "0X1P30", "-0x1p31", "0x1p5000"] {
            cases.append(try await Self.read("a bookmark's date, \(text)", [("b.html", Data("<DL><DT><A HREF=\"https://date.example/\" ADD_DATE=\"\(text)\" X=1>D</A><DT><H3 id=com.apple.ReadingList>L</H3><DL><DT><A HREF=\"https://later.example/\" ADD_DATE=\"\(text)\">D</A></DL></DL>".utf8))]))
        }
        cases.append(try await Self.read("a folder in the toolbar", [("b.html", Data("<DL><DT><A HREF=https://a.example/>A</A><DT><H3 PERSONAL_TOOLBAR_FOLDER=\"true\">Bar</H3><DL><DT><H3>In it</H3><DL><DT><A HREF=https://b.example/>B</A></DL></DL></DL>".utf8))]))
        for (name, date) in Self.dates {
            cases.append(try await Self.read("a date, \(name)", [("History.json", Self.safari(#"{"url":"https://date.example/","time_usec":\#(date)}"#))]))
            cases.append(try await Self.read("a visit's date, \(name)", [("BrowserHistory.json", Self.takeout(#"{"url":"https://date.example/","time_usec":\#(date)}"#))]))
        }
        for (name, data) in Self.forms { cases.append(try await Self.read(name, [("History.json", data)])) }
        for (name, data) in Self.zips { cases.append(try await Self.read("a zip, \(name)", [("export.zip", data)])) }

        let sources: [[String?]] = [[nil], [nil, "Work"], ["Home", "Work"], ["Home", nil, "wORK"], []]
        let chosen: [ContractValue] = sources.flatMap { names in
            ([nil, "work", "Personal", "\u{FF37}ork"] as [String?]).map { profile in
                let contents = ImportContents(historySources: names.enumerated().map { HistorySource(id: $0.offset, name: $0.element, pages: []) })
                return ["names": .array(names.map { ContractValue($0) }), "profile": ContractValue(profile), "source": contents.defaultHistorySource(profileName: profile).map { ContractValue($0) } ?? .null]
            }
        }
        try Contract.write("storage/import.json", [
            "_note": "Made-up files of other browsers and what the pinned iPhone reads in them at `now` (seconds). Dates are microseconds since 1970; a file is text, or hex where its bytes are no text. No person's data.",
            "now": ContractValue(Int(Self.now.timeIntervalSince1970)),
            "cases": .array(cases),
            "bookmark_files": .array(try Self.soups()),
            "addresses": .array(Self.addresses.map { ["text": .string($0), "page": ContractValue(ImportURL.page($0)?.absoluteString)] }),
            "titles": .array(Self.titles.map { ["text": .string($0), "title": ContractValue(ImportText.title($0))] }),
            "seconds": .array(Self.seconds.map { ["value": ContractValue($0), "date": Self.micros(ImportDates.seconds($0))] }),
            "favorite_keys": .array(Self.addresses.compactMap { ImportURL.page($0)?.absoluteString }.map { ["address": .string($0), "key": .string(AppDatabase.favoriteKey($0))] }),
            "default_sources": .array(chosen),
        ])
    }
}
