// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
@testable import MessagesCore
import Testing

/// contract/vectors/messages/text-rules.json (docs/plan/05, group M1): the text rules of MessagesCore.
@Suite struct PlainContractExportTextRules {
    /// Texts go in as code points, so that no editor, JSON writer or git filter changes one unseen.
    static func points(_ s: String) -> ContractValue { .string(s.unicodeScalars.map { String(format: "%04X", $0.value) }.joined(separator: " ")) }
    static func points(_ s: String?) -> ContractValue { s.map { points($0) } ?? .null }

    static let family = "\u{1F468}\u{200D}\u{1F469}\u{200D}\u{1F467}\u{200D}\u{1F466}"

    @Test func write() throws {
        let person = ID16(Contract.testID("text person"))!, other = ID16(Contract.testID("text other"))!
        // Both ends of every range that is taken away, and its neighbours, which stay.
        let edges: [UInt32] = [0x00, 0x08, 0x09, 0x0A, 0x0B, 0x0D, 0x1F, 0x20, 0x7E, 0x7F, 0x80, 0x85, 0x9F, 0xA0, 0x061B, 0x061C, 0x061D, 0x200B, 0x200C, 0x200D, 0x200E, 0x200F, 0x2010, 0x2028, 0x2029, 0x202A, 0x202E, 0x202F, 0x2065, 0x2066, 0x2069, 0x206A, 0xFEFF, 0xFFFD]
        let around = edges.map { "a" + String(Unicode.Scalar($0)!) + "b" }
        let texts = around + ["", "e\u{301}", "\u{E9}", "\u{1100}\u{1161}\u{11A8}", "\u{212B}", "\u{FB01}", "\u{2126}", "a\u{323}\u{307}", "a\u{307}\u{323}", "\u{958}", "e\u{200E}\u{301}", "\r\n", "  a  ", Self.family, "\u{1F1E8}\u{1F1FA}"]
        let mentions: [(String, String)] = [
            ("ana", "@ana"), ("ana", "@ana hi"), ("ana", "hi @ana"), ("ana", "hi @ANA"), ("ANA", "hi @ana"), ("ana", "a@ana"), ("ana", ".@ana"), ("ana", "_@ana"), ("ana", "1@ana"), ("ana", "(@ana)"), ("ana", "@ana."), ("ana", "@ana.dev"), ("ana", "@ana_"), ("ana", "@anabel"), ("ana", "@ana1"),
            ("ana", "@anabel @ana"), ("ana", "@@ana"), ("ana", "\u{E9}@ana"), ("ana", "@ana\u{E9}"), ("ana", "ana"), ("ana", "@an"), ("ana", ""), ("", "@"), ("", "@ hi"), ("ana.b", "@ana.b"), ("ana.b", "@anaxb"), ("ana", "hi\n@ana"), ("ana", "@ana, @ana"), ("ana", "-@ana-"),
        ]
        func reportNote(_ note: String) -> String {
            do {
                _ = try ReportManifest(reportID: Identifiers.clientID(timestampMs: 1_798_365_471_000, randomA: 1, randomB: 1), reporterAccount: person, reporterDevice: person, conversationID: person, category: 1, note: note,
                                       reportedAccounts: [other], items: [.init(role: .chosen, itemHash: Bytes32(Contract.testKey("item"))!)], createdAt: 1)
                return "accepted"
            } catch { return "\(error)" }
        }
        let notes = ["", " a ", "\u{A0}a\u{2003}", "\n a \t", "a\nb", "a\u{202E}b", "\u{FEFF}a", "e\u{301}", "\u{200E} a", "\u{200B}a", "a\u{7F}", "\u{3000}a\u{3000}"]
        let lengths: [(String, String, Int)] = [("280 letters", "a", 280), ("281 letters", "a", 281), ("280 of four bytes", "\u{1F600}", 280), ("281 of four bytes", "\u{1F600}", 281)]
        let names: [(String?, String)] = [("Ana", "ana"), (nil, "ana"), ("", "ana"), (" ", "ana"), (" \t\r\n", "ana"), (" Ana \n", "ana"), ("\u{A0}", "ana"), ("\u{A0}Ana", "ana"), (nil, "plain.dev"), (nil, "PLAIN.dev"), (nil, "plain."), (nil, "plain"), (nil, "plainer"), (nil, "plain.plain.a"), (nil, "a.plain.b"), (nil, ""),
                                         ("plain.dev", "ana")]
        let emoji = ["\u{2764}\u{FE0F}", "\u{2764}", "\u{1F44D}", "\u{1F44D}\u{1F3FD}", "\u{1F600}\u{1F3FD}", "\u{1F3FD}", Self.family, "\u{1F469}\u{1F3FD}\u{200D}\u{1F4BB}", "\u{1F1E8}\u{1F1FA}", "\u{1F1E8}", "\u{1F1E8}\u{1F1FA}\u{1F1EA}\u{1F1F8}", "1\u{FE0F}\u{20E3}", "1\u{20E3}", "#\u{FE0F}\u{20E3}", "*\u{20E3}",
                     "a\u{20E3}", "1", "1\u{FE0F}", "a", "", " ", "\u{1F44D} ", "\u{200E}\u{1F44D}", "\u{1F44D}\u{1F44D}", "\u{1F3F4}\u{E0067}\u{E0062}\u{E0065}\u{E006E}\u{E0067}\u{E007F}", "\u{1F3F4}\u{E0067}\u{E0062}", "\u{1F3F3}\u{FE0F}\u{200D}\u{1F308}", "\u{1F44D}\u{200D}", "\u{23F3}", "\u{203C}\u{FE0F}", "\u{2753}", "\u{A9}\u{FE0F}",
                     "\u{1F469}\u{1F3FD}\u{200D}\u{2764}\u{FE0F}\u{200D}\u{1F48B}\u{200D}\u{1F468}\u{1F3FD}", "\u{1F468}\u{1F3FD}\u{200D}\u{1F469}\u{1F3FD}\u{200D}\u{1F467}\u{1F3FD}\u{200D}\u{1F466}\u{1F3FD}", "\u{1F44D}\u{301}"]
        let words: [(String, String?, String?)] = [("Ana", "Ana", "ana"), ("ana", "Ana", "x"), ("@ana", "Ana", "ana"), ("@ANA", nil, "ana"), ("@dev", nil, "plain.dev"), ("dev", nil, "plain.dev"), ("Bob", "Ana", "ana"), ("e\u{301}va", "\u{C9}va", nil), ("", "Ana", "ana"), ("Ana ", "Ana", "ana"),
                                                   ("STRASSE", "Stra\u{DF}e", nil), ("stra\u{DF}e", "STRASSE", nil), ("\u{1E9E}a", "\u{DF}a", nil), ("\u{130}pek", "ipek", nil), ("I\u{15F}\u{131}k", "I\u{15E}IK", nil), ("i", "\u{131}", nil), ("\u{3A3}\u{391}\u{3A3}", "\u{3C3}\u{3B1}\u{3C2}", nil),
                                                   ("\u{FB01}n", "fin", nil), ("\u{FF21}na", "Ana", nil), ("\u{416}\u{430}\u{43D}", "\u{436}\u{410}\u{41D}", nil), ("\u{10428}", "\u{10400}", nil), ("\u{1C5}", "\u{1C6}", nil), ("\u{1C4}", "\u{1C6}", nil), ("\u{E5}", "\u{212B}", nil), ("k", "\u{212A}", nil), ("\u{17F}", "s", nil), ("\u{B5}", "\u{3BC}", nil),
                                                   ("Ana", "Ana ", "x"), ("Ana Ruiz", "Ana\nRuiz", nil), ("Ana  Ruiz", "Ana Ruiz", nil), ("Ana", "", "ana"), ("ana", " \u{200B}", "ana"), ("@plain.dev", nil, "plain.dev"), ("plain.dev", nil, "plain.dev"), ("@", nil, ""), ("\u{13A0}", "\u{AB70}", nil), ("\u{1E9}", "\u{1E8}", nil), ("\u{390}", "\u{1FD3}", nil), ("\u{345}a", "\u{3B9}a", nil), ("a\u{200D}b", "ab", nil), ("\u{E9}", "e", nil),
                                                   // Marks that become one with a letter or not, in either order, and small letters that newer versions of Unicode have.
                                                   ("\u{390}", "\u{3AA}\u{301}", nil), ("\u{3B0}", "\u{3AB}\u{301}", nil), ("\u{1FD2}", "\u{3AA}\u{300}", nil), ("\u{390}", "\u{399}\u{301}\u{308}", nil),
                                                   ("\u{1FB4}", "\u{391}\u{301}\u{399}", nil), ("\u{1FB4}", "\u{3B1}\u{345}\u{301}", nil), ("\u{1FB3}", "\u{391}\u{399}", nil), ("\u{1F0}", "J\u{30C}", nil), ("\u{149}a", "\u{2BC}Na", nil),
                                                   ("\u{1C80}", "\u{432}", nil), ("\u{1C88}", "\u{A64B}", nil), ("\u{1E943}", "\u{1E921}", nil), ("\u{10C80}", "\u{10CC0}", nil), ("Rene\u{301}", "REN\u{C9}", nil), ("a\u{327}\u{301}", "A\u{301}\u{327}", nil)]
        try Contract.write("messages/text-rules.json", [
            "_note": """
                The text rules of the pinned MessagesCore. Every text is its code points in hex, with spaces between, since these files are about characters that do not show. \
                sanitized: what a text becomes. mentions: whether the text holds @handle. report_notes: a note of a report as it is hashed. note_limits: the same \
                text so many times. text_limits: the text of a message, 'of' so many times and 'then' after it; 'scalars' as given, 'sanitized_scalars' as counted, 'is' what \
                Body.parse makes of it; 'body_length' is the body with the sanitized text as a phone sends it, and 'sealed' false says that Envelope.seal refuses it for its bytes: \
                a text can keep to 4,000 and be too large all the same. 'server_accepts' stands only where the server's check of a reported text decides otherwise (it counts \
                before NFC, and leaves out U+007F and U+FEFF). shown_names: the name shown for a name and a handle. reactions: the one emoji a text is, null when it is none. links: where the addresses \
                with a scheme are (start and length in UTF-16), as the system of the pin finds them. handle_ranges: where @handle stands in \
                a text. unseen: the characters (first-last) that alone are no name, since nobody would see anything. No case hangs on a Unicode version.
                """,
            "sanitized": .array(texts.map { let s = MessageText.sanitized($0); return ["text": Self.points($0), "is": Self.points(s), "scalars": ContractValue(s.unicodeScalars.count)] }),
            "mentions": .array(mentions.map { ["handle": Self.points($0.0), "text": Self.points($0.1), "is": .bool(MessageText.mentions(handle: $0.0, in: $0.1))] }),
            "report_notes": .array(notes.map { ["note": Self.points($0), "is": Self.points(ReportManifest.normalizedNote($0))] }),
            "note_limits": .array(lengths.map { ["name": .string($0.0), "of": Self.points($0.1), "count": ContractValue($0.2), "is": .string(reportNote(String(repeating: $0.1, count: $0.2)))] }),
            "text_limits": .array(try textLimits()),
            "shown_names": .array(names.map { ["name": Self.points($0.0), "handle": Self.points($0.1), "is": Self.points(ShownName.of(name: $0.0, handle: $0.1)), "given": Self.points(ShownName.given($0.0))] }),
            "reactions": .array(emoji.map { ["text": Self.points($0), "is": Self.points(ReactionEmoji.single($0))] }),
            "mention_ranges": .array(ranges(person, other)),
            "handle_ranges": .array([
                ("sam", "@sam"), ("sam", "@SAM hi @sam"), ("sam", "@\u{17F}am"), ("ken", "@\u{212A}en"), ("sam", "x@sam"), ("sam", "\u{E9}@sam"), ("sam", "@sam\u{E9}"), ("sam", "@sam\u{301}"), ("sam", "@sam."), ("sam", "@sam.x"), ("sam", "@sam._"), ("sam", "@sam.\u{E9}"),
                ("sam", "https://a.com/@sam @sam"), ("sam", "a.com/@sam"), ("sam", "@@sam"), ("sam", "@sam@sam"), ("sam", "hi\n@sam"), ("", "@"), ("plain.dev", "@plain.dev, @dev"), ("sam", "@s\u{200D}am"), ("ss", "@\u{DF}"), ("ss", "@\u{1E9E}"), ("sss", "@s\u{DF}"), ("ss", "@s\u{17F}"),
                ("fi", "@\u{FB01}"), ("ffi", "@\u{FB03}"), ("st", "@\u{FB06}"), ("i", "@\u{130}"), ("i", "@\u{131}"), ("sam", "@SAM\u{DF}"), ("sam", "@\u{FF53}am"), ("gross", "@gro\u{DF}"), ("strasse", "hi @stra\u{DF}e!"),
                ("stra\u{DF}e", "@STRASSE"), ("gro\u{DF}", "@gross hi"), ("s", "@\u{DF}"), ("f", "@\u{FB01}"), ("fi", "@\u{FB01}x"), ("fi", "@\u{FB01}\u{E9}"), ("sam", "\u{DF}@sam"), ("ss", "@\u{DF}.x"), ("ss", "@\u{DF} @ss"),
            ].map { (handle: String, text: String) in
                ["handle": Self.points(handle), "text": Self.points(text), "is": ContractValue(MessageMentions.handleRanges(in: text, handles: [(person, handle)]).map { "\($0.start) \($0.length)" })]
            }),
            "unseen": ContractValue(Self.spans { MentionDisplay.mentionName(String($0)) == nil }),
            "links": .array(links.map { text in
                ["text": Self.points(text), "is": ContractValue(MessageMentions.links(in: text).filter(\.explicit).map { "\($0.range.location) \($0.range.length)" })]
            }),
            "mention_words": .array(words
                .map { (words: String, name: String?, handle: String?) in
                    ["words": Self.points(words), "name": Self.points(name), "handle": Self.points(handle), "is": .bool(MessageMentions.wordsName(words, name: name, handle: handle))]
                }),
        ])
    }

    /// The characters that `holds` is true for, as "first-last" in hex. The planes with nothing in them but ideographs and private use are
    /// left out, for the time.
    static func spans(_ holds: (Unicode.Scalar) -> Bool) -> [String] {
        var all: [(UInt32, UInt32)] = []
        for n in Array(UInt32(0)...0x1FFFF) + Array(UInt32(0xE0000)...0xE1FFF) {
            guard let scalar = Unicode.Scalar(n), holds(scalar) else { continue }
            if let last = all.last, last.1 + 1 == n { all[all.count - 1].1 = n } else { all.append((n, n)) }
        }
        return all.map { String(format: "%04X-%04X", $0.0, $0.1) }
    }

    /// Addresses in words. Only those that spell their scheme refuse a mention over them.
    private var links: [String] {
        let ends: [String] = [".", ",", "!", "?", ":", ";", ")", "]", "}", ">", "\"", "'", "\u{2019}", "\u{201D}", "\u{BB}", "\u{2026}", "*", "_", "~", "-", "/", "&", "=", "#", "@", "|", "\\", "^", "`", "%", "+", "$", "...", ").", "'s", "\u{200B}", "\u{3001}", "\u{3002}", "\u{1F600}", "\u{E9}", "\u{A0}", "\n", "\t", "\u{2028}"]
        let bodies: [String] = ["https://a.com", "https://a.com/b", "https://a.com/b?c=d", "https://a.com/b#c"]
        var all: [String] = []
        for b in bodies { for e in ends { all += ["\(b)\(e)", "\(b)\(e)ana", "\(b)\(e) ana"] } }
        all += ["(https://a.com)", "<https://a.com>", "[https://a.com]", "\"https://a.com\"", "'https://a.com'", "{https://a.com}", "(https://a.com/b(c))", "(https://a.com/b(c)", "https://a.com/b(c)d", "https://a.com/(b", "https://a.com/b)c",
            "xhttps://a.com", "1https://a.com", "\u{E9}https://a.com", "_https://a.com", ".https://a.com", "-https://a.com", "/https://a.com", "@https://a.com", "x https://a.com", "x:https://a.com", "https://https://a.com", "https://a.comhttps://b.com", "https://a.com,https://b.com", "https://a.com https://b.com",
            "HTTPS://A.COM/b", "Http://a.com", "http://a.com", "ftp://a.com", "foo://a.com", "file:///a", "https://", "https:// a", "https:///a", "https:/a.com", "https:a.com", "https://a", "https://localhost/ana", "https://a.b", "https://a.zzzz/ana", "https://1.2.3.4/ana", "https://999.999.1.1/ana", "https://[::1]/ana", "https://a_b.com/ana", "https://-a.com/ana", "https://a..com/ana", "https://.com/ana",
            "https://a.com:80/ana", "https://a.com:/ana", "https://a.com:99999/ana", "https://a.com:x/ana", "https://u@a.com/ana", "https://u:p@a.com/ana", "https://@ana", "https://ana", "https://b\u{FC}cher.de/ana", "https://\u{5341}.jp/ana", "https://a.com/\u{FC}/ana", "https://a.com/\u{5341}ana", "https://a.com/%zz/ana", "https://a.com/a%20b/ana", "https://a.com/\u{1F600}/ana", "https://a.com?ana", "https://a.com#ana", "https://a.com/\u{0627}ana",
            "a.com/https://b.com/ana", "a.com?u=https://b.com", "a.com?u=foo://b", "robin.dev/x://y", "a@b.com https://c.com", "mailto:a@b.com?x=http://c", "https://a.com/b\nc", "https://a.com/\nhttps://b.com", "\u{1F600}https://a.com/ana\u{1F600}", "see https://a.com/@ana.", "https://a.com/a,b,ana", "https://a.com/a;ana", "https://a.com/a'ana'", "https://a.com/a\"ana", "https://a.com/a<ana>", "https://a.com/a|ana", "https://a.com/a{ana}", "https://a.com/a[ana]", "https://a.com/a^ana", "https://a.com/a`ana", "https://a.com/a\\ana",
            "https://x@y", "http://1"]
        // A mark on the last slash, and what asks for much work.
        all += ["https://\u{301}a.com/ana", "https://\u{301}ana", "https://\u{200D}a.com/ana", "https://a.com/\u{301}ana", "https://\u{903}a.com/a", "https://\u{20DD}a.com/a", "https://\u{200C}a.com/a", "https://\u{AD}a.com/a", "https://\u{2060}a.com/a", "https://\u{FE0F}a.com/a", "https://\u{E9}a.com/a", "https://a\u{301}.com/a", "https://a\u{200D}b.com/a", "https://a.\u{301}com/a", "https://\u{301}", "https://\u{301}/a", "https://u@\u{301}a.com/a", "https://\u{1F469}\u{200D}a.com/a", "https://\u{E01EF}a.com/a", "http:/\u{301}/a.com", String(repeating: "https://%/", count: 100) + String(repeating: "(", count: 2999) + ")",
            String(repeating: "https://%/", count: 3), "https://%/ https://a.com/(((b)", "https://%/ https://a.com/b", "https://a.com/(((b)", "https://a.com/((b)", "https://a.com/((b)c", "x https://a.com/((b) y", "https://a.com/{(b)", "https://a.com/({b)", "https://a.com/(b)(c", "https://a.com/(b)((c)", "https://%/ https://a.com/(b)", "https://% https://a.com/b", "https://^/ https://a.com/b", "https://a.b/%/ https://a.com/b", "https://c.d https://%/ https://a.com/b", "https://%/x https://a.com/b", "https://%/\nhttps://a.com/b", "https://%/ hi https://a.com/b", "https://x@", "https://x@/a", "https://a.com\u{2026}/x", "https://a.com\u{201D}/x", "https://a.com./x", "https://a.com!/x", "a/https://b.com", "ana/https://b.com/c", "a.b/c/https://b.com", "https://a.com/x https://b.com/ana", "https://a.com/(((b)))", "https://a.com/(b{c)d}", "https://a.com/(b{c}d)", "https://a.com/<b(c>d)", "https://a.com/((b)c)d)e"]
        all.append("https://a.com/" + String(repeating: "a", count: 3000))
        return all
    }

    /// Both sides of the 4,000 scalars of a message's text, and of the 15,000 bytes that four-byte characters reach first.
    private func textLimits() throws -> [ContractValue] {
        let smile = "\u{1F600}", accent = "e\u{301}"
        let cases: [(name: String, of: String, count: Int, then: String, server: Bool?)] = [
            ("4,000 letters", "a", 4000, "", nil), ("4,001 letters", "a", 4001, "", nil),
            ("4,000 of four bytes", smile, 4000, "", nil), ("4,001 of four bytes", smile, 4001, "", nil), ("3,744 of four bytes", smile, 3744, "", nil), ("3,745 of four bytes", smile, 3745, "", nil),
            ("4,000 families", Self.family, 4000, "", nil), ("4,001 families", Self.family, 4001, "", nil), ("571 families", Self.family, 571, "", nil), ("572 families", Self.family, 572, "", nil),
            ("571 families and 3 letters", Self.family, 571, "aaa", nil), ("571 families and 4 letters", Self.family, 571, "aaaa", nil),
            ("4,000 letters with an accent in two scalars", accent, 4000, "", false), ("4,001 letters with an accent in two scalars", accent, 4001, "", nil), ("2,000 letters with an accent in two scalars", accent, 2000, "", nil),
            ("2,000 letters with an accent that never becomes one", "q\u{301}", 2000, "", nil), ("2,001 letters with an accent that never becomes one", "q\u{301}", 2001, "", nil),
            ("4,000 letters and a mark that is taken away", "a", 4000, "\u{200E}", nil), ("4,000 letters and U+007F", "a", 4000, "\u{7F}", true), ("4,000 letters and U+FEFF", "a", 4000, "\u{FEFF}", true),
        ]
        let seal = try PlainContractExportSeal()
        func body(_ text: String) throws -> Data { try JSONSerialization.data(withJSONObject: ["t": "text", "text": text], options: [.sortedKeys, .withoutEscapingSlashes]) }
        return try cases.map { c in
            let text = String(repeating: c.of, count: c.count) + c.then, clean = MessageText.sanitized(text)
            let verdict: String
            do {
                guard case .text(let read, _) = try Body.parse(body(text)) else { throw Contract.Failure("\(c.name): not a text") }
                try Contract.require(read.unicodeScalars.elementsEqual(clean.unicodeScalars), "\(c.name): read as another text")
                verdict = "accepted"
            } catch BodyError.malformed { verdict = "malformed" }
            let sent = try body(clean)
            var sealed = true
            do { _ = try Envelope.seal(header: seal.header(sent, "text limit"), body: sent, deviceKey: seal.deviceKey, recipientPrekey: seal.prekey.publicKey) } catch SealError.bodyLength { sealed = false }
            var out: [(String, ContractValue)] = [
                ("name", .string(c.name)), ("of", Self.points(c.of)), ("count", ContractValue(c.count)), ("then", Self.points(c.then)), ("scalars", ContractValue(text.unicodeScalars.count)),
                ("sanitized_scalars", ContractValue(clean.unicodeScalars.count)), ("is", .string(verdict)), ("body_length", ContractValue(sent.count)), ("sealed", .bool(sealed)),
            ]
            if let accepts = c.server { out.append(("server_accepts", .bool(accepts))) }
            return .object(out)
        }
    }

    /// The ranges a body gives and those a reader keeps, as `start length` of UTF-16.
    private func ranges(_ a: ID16, _ b: ID16) -> [ContractValue] {
        typealias R = (ID16, Int, Int)
        let cases: [(String, String, [R])] = [
            ("one", "hi Ana", [(a, 3, 3)]), ("two, given backwards", "Ana Bob", [(b, 4, 3), (a, 0, 3)]), ("two that overlap", "Ana Bob", [(a, 0, 5), (b, 4, 3)]), ("two at one place, the shorter wins", "Ana Bob", [(a, 0, 7), (b, 0, 3)]), ("two that touch", "AnaBob", [(a, 0, 3), (b, 3, 3)]),
            ("past the end", "hi Ana", [(a, 3, 4)]), ("empty", "hi Ana", [(a, 3, 0)]), ("start at the end", "hi", [(a, 2, 1)]), ("inside a pair", "\u{1F600}a", [(a, 1, 2)]), ("inside a family", Self.family + "a", [(a, 0, 2)]), ("a whole family", Self.family + "a", [(a, 0, 11)]),
            ("between a letter and its accent", "q\u{301}a", [(a, 0, 1)]), ("only spaces", "a   b", [(a, 1, 3)]), ("only a zero-width space", "a\u{200B}b", [(a, 1, 1)]), ("a line break in it", "Ana\nBob", [(a, 0, 7)]), ("a line separator in it", "Ana\u{2028}Bob", [(a, 0, 7)]),
            ("in an address with its scheme", "see https://example.com/ana", [(a, 24, 3)]), ("on a bare address", "robin.dev is here", [(a, 0, 9)]), ("beside an address", "Ana https://example.com", [(a, 0, 3)]), ("256 units", String(repeating: "a", count: 300), [(a, 0, 256)]),
            ("257 units", String(repeating: "a", count: 300), [(a, 0, 257)]), ("a text that the rules change", "e\u{301} Ana", [(a, 3, 3)]), ("a text with a control character", "\u{200E}Ana", [(a, 1, 3)]), ("32", String(repeating: "ab ", count: 40), (0..<32).map { (a, $0 * 3, 2) }), ("33", String(repeating: "ab ", count: 40), (0..<33).map { (a, $0 * 3, 2) }),
        ]
        return cases.map { name, text, given in
            func list(_ all: [(ID16, Int, Int)]) -> ContractValue { ContractValue(all.map { "\($0.0 == a ? "a" : "b") \($0.1) \($0.2)" }) }
            let body: [String: Any] = ["t": "text", "text": text, "mention_ranges": given.map { ["a": $0.0.uuidString, "s": $0.1, "l": $0.2] as [String: Any] }]
            let kept = MessageMentions.ranges(inBody: try! JSONSerialization.data(withJSONObject: body))
            return ["name": .string(name), "text": Self.points(text), "ranges": list(given), "is": list(kept.map { ($0.account, $0.start, $0.length) })]
        }
    }
}
