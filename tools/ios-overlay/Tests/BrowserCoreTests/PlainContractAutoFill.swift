// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// contract/vectors/browser/autofill-rules.json: which field is what, what a fill writes, what a sent form keeps, and the numbers and dates of cards.
@Suite struct PlainContractExportAutoFill {
    typealias Field = AutoFillField

    static func field(_ i: Int, _ autocomplete: String = "", name: String = "", id: String = "", label: String = "", placeholder: String = "", aria: String = "", type: String = "text", tag: String = "input", max: Int? = nil, options: [String] = [],
                      visible: Bool = true, editable: Bool = true, empty: Bool = true, value: String? = nil) -> Field {
        Field(index: i, tag: tag, type: type, autocomplete: autocomplete, name: name, id: id, label: label, placeholder: placeholder, ariaLabel: aria, maxLength: max, options: options, optionCount: options.count, isVisible: visible, isEditable: editable, isEmpty: empty, value: value)
    }
    static func named(_ names: String...) -> [Field] { names.enumerated().map { field($0, name: $1) } }
    static func tokens(_ all: String...) -> [Field] { all.enumerated().map { field($0, $1) } }
    static func sent(_ all: (String, String)...) -> [Field] { all.enumerated().map { field($0, $1.0, empty: false, value: $1.1) } }

    static let months = (1...12).map { String(format: "%02d", $0) }
    static let checkout = tokens("email", "shipping given-name", "shipping family-name", "shipping address-line1", "shipping address-line2", "shipping address-level2", "shipping address-level1", "shipping postal-code", "shipping country", "billing given-name", "billing postal-code", "cc-number", "cc-exp", "cc-csc", "cc-name")

    static var forms: [(String, [Field])] {
        var selects = checkout
        selects[6].tag = "select"; selects[8].tag = "select"; selects[1].isVisible = false; selects[3].isEmpty = false; selects[5].isEditable = false; selects[14].isEmpty = false
        return [
            ("tokens", tokens("section-a shipping given-name", "billing cc-number", "home tel", "CC-EXP", "address-level1", "section-b section-c billing\temail", "off", "nope name", "name email")),
            ("every token", tokens("name", "given-name", "additional-name", "family-name", "organization", "email", "tel", "tel-national", "street-address", "address-line1", "address-line2", "address-line3", "address-level2", "address-level1", "postal-code", "country", "country-name",
                                   "cc-name", "cc-given-name", "cc-family-name", "cc-number", "cc-exp", "cc-exp-month", "cc-exp-year", "cc-csc", "cc-type")),
            ("tokens of other things", ["honorific-prefix", "nickname", "username", "new-password", "current-password", "one-time-code", "organization-title", "address-level3", "cc-additional-name", "transaction-amount", "language", "bday", "sex", "url", "photo", "tel-country-code", "tel-area-code", "tel-local", "tel-extension", "impp", "webauthn"].enumerated().map { field($0, $1, name: "email") }),
            ("off is still offered", [field(0, "off", name: "cardnumber"), field(1, "off", name: "exp-date"), field(2, "nope", name: "cvc")]),
            ("names in brackets", ["first_name", "last_name", "address1", "address2", "city", "province", "zip", "country", "phone"].enumerated().map { field($0, name: "checkout[shipping_address][\($1)]", tag: ["province", "country"].contains($1) ? "select" : "input") }),
            ("one name alone", named("name")), ("two contact fields", named("city", "state")), ("three contact fields", named("city", "state", "zip")), ("names count once", named("first_name", "last_name", "city")), ("lines count once", named("address1", "address2", "city")),
            ("an email alone", [field(0, name: "newsletter", type: "email")]), ("a token alone", tokens("postal-code")), ("an expiry in a small form", [field(0, name: "expiration", placeholder: "MM / YY")]), ("three fields", named("cvv", "a", "b")), ("four fields", named("cvv", "a", "b", "c")),
            ("four fields, one hidden", [field(0, name: "cvv"), field(1), field(2), field(3, type: "hidden")]), ("no card number", named("first", "last", "street", "zip", "expiry_date", "security_code")), ("a zip beside a card", named("cardnumber", "exp", "cvc", "zip", "city")),
            ("types that are skipped", ["hidden", "password", "submit", "button", "reset", "image", "file", "checkbox", "radio", "range", "color", "search", "date", "datetime-local", "time", "week", "url", "text", "tel", "number", "email", "month"].enumerated().map { field($0, "cc-number", type: $1) }),
            ("tags", ["input", "select", "textarea", "button"].enumerated().map { field($0, "email", tag: $1) }),
            ("a name beside a number", named("name", "cardnumber", "exp", "cvc")), ("a name after an address", named("full_name", "address", "city", "zip", "card_number", "name", "expiry", "cvv")), ("a name between an address and a card", named("address", "city", "zip", "name", "card_number", "exp")),
            ("a number in four", (0..<4).map { field($0, name: "cardnumber\($0 + 1)", max: 4) } + [field(4, name: "exp")]), ("a number in six", (0..<6).map { field($0, name: "cardnumber\($0 + 1)", max: 4) }), ("a number in two uneven parts", [field(0, "cc-number", max: 7), field(1, "cc-number", max: 6), field(2, "cc-number", max: 8)]),
            ("lists of a date", [field(0, name: "ccnum"), field(1, label: "Expiration date", tag: "select", options: months), field(2, label: "Expiration date", tag: "select", options: (2026...2040).map(String.init)), field(3, name: "exp_year", tag: "select", options: (26...40).map(String.init)), field(4, name: "exp_year", tag: "select"), field(5, name: "exp", tag: "select", options: ["2026", "2027", "x"]), field(6, name: "first_name", tag: "select")]),
            ("years by their field", [field(0, "cc-exp-year", max: 2), field(1, "cc-exp-year", max: 4), field(2, "cc-exp-year", placeholder: "YY"), field(3, "cc-exp-year", placeholder: "YYYY"), field(4, "cc-exp-year", label: "Year (YY)"), field(5, "cc-exp-year")]),
            ("a text area", [field(0, name: "address", tag: "textarea"), field(1, name: "city"), field(2, name: "zip"), field(3, name: "email", tag: "textarea")]),
            ("numbers for names", ["name", "first_name", "last_name", "city", "email", "zip", "phone"].enumerated().map { field($0, name: $1, type: "number") }), ("emails for names", [field(0, name: "address1", type: "email"), field(1, name: "zip", type: "email"), field(2, name: "email_address", type: "email")]),
            ("by the placeholder", ["MM/YY", "mm / yyyy", "MM-YY", "MM/AA", "0000 0000 0000 0000", "\u{2022}\u{2022}\u{2022}\u{2022} \u{2022}\u{2022}\u{2022}\u{2022} \u{2022}\u{2022}\u{2022}\u{2022} 1234", "1234 5678 9012 34", "x"].enumerated().map { field($0, placeholder: $1) }),
            ("which words come first", [field(0, "cc-number"), field(1, name: "city", id: "zip", label: "Country"), field(2, id: "zip", label: "City"), field(3, name: "x", label: "City", placeholder: "Zip"), field(4, placeholder: "City", aria: "Zip"), field(5, name: "username", label: "First name")]),
            ("a code with a wrong token", [field(0, "cc-given-name", label: "Security code"), field(1, "postal-code", placeholder: "CVC"), field(2, "postal-code", label: "Security code (not postal code)"), field(3, "cc-csc", name: "zip")]),
            ("sections", tokens("section-a name", "section-b name", "section-a email", "section-b email", "name", "email", "name", "email")), ("checkout", checkout), ("checkout with fields that are not free", selects),
            ("two addresses, no sections", named("first_name", "last_name", "address1", "city", "zip", "first_name", "last_name", "address1", "city", "zip")),
            ("short fields", [field(0, "tel", max: 10), field(1, "given-name", max: 2), field(2, "family-name", max: 8), field(3, "postal-code", max: 5), field(4, "address-level1", max: 2)]), ("a short phone", [field(0, "tel", max: 7)]), ("a shorter phone", [field(0, "tel", max: 6)]),
        ]
    }

    static let kept: [(String, [Field])] = [
        ("a card", sent(("cc-name", "Ada Lovelace"), ("cc-number", "4242 4242 4242 4242"), ("cc-exp", "03 / 29"), ("cc-csc", "123"))), ("a card in two names", sent(("cc-given-name", "Ada"), ("cc-family-name", "Lovelace"), ("cc-number", "4242424242424242"), ("cc-exp-month", "March"), ("cc-exp-year", "29"))),
        ("a name of digits", sent(("cc-given-name", "123"), ("cc-family-name", "Lovelace"), ("cc-number", "4242424242424242"), ("cc-exp", "0329"))), ("only digits for a name", sent(("cc-name", "4242"), ("cc-number", "4242424242424242"), ("cc-exp", "2029-03"))), ("a bad check digit", sent(("cc-number", "4242424242424241"), ("cc-exp", "03/29"))),
        ("a bad month", sent(("cc-number", "4242424242424242"), ("cc-exp", "13/29"))), ("no date", sent(("cc-number", "4242424242424242"))), ("only zeros", sent(("cc-number", "0000000000000000"), ("cc-exp", "03/29"))), ("month words", sent(("cc-number", "4242424242424242"), ("cc-exp-month", "sept."), ("cc-exp-year", "2031"))), ("month with its name", sent(("cc-number", "4242424242424242"), ("cc-exp-month", "03 - March"), ("cc-exp-year", "2031"))),
        ("only an email", sent(("email", "ada@example.com"))), ("no street", sent(("name", "Ada Lovelace"), ("address-level2", "London"))), ("a street and a city", sent(("address-line1", " 1 Loop "), ("address-level2", "London"))), ("a street alone", sent(("address-line1", "1 Loop"), ("email", "ada@example.com"))),
        ("an address", sent(("name", "Ada King Lovelace"), ("address-line1", "12 St James's Square"), ("address-level2", "London"), ("postal-code", "SW1Y 4JH"), ("country-name", "United Kingdom"), ("tel", "+44 20 7946 0000"), ("organization", "Plain"), ("address-level1", "x"))),
        ("one name", sent(("name", "Ada"), ("street-address", "1 Loop\nFlat 3\n Floor 2"), ("postal-code", "95014"), ("country", "Narnia"))), ("a card number in an address", sent(("name", "4242 4242 4242 4242"), ("address-line1", "1 Loop"), ("postal-code", "95014"), ("tel", "4242424242424242"))),
        ("both", sent(("name", "Ada Lovelace"), ("address-line1", "1 Loop"), ("postal-code", "95014"), ("cc-number", "378282246310005"), ("cc-exp", "12/2030"))), ("a field out of sight", { var f = sent(("address-line1", "1 Loop"), ("postal-code", "95014"), ("address-level2", "Cupertino")); f[1].isVisible = false; return f }()),
        ("a number in four", (0..<4).map { field($0, "cc-number", max: 4, value: "4242") } + [field(4, "cc-exp", value: "03/29")]),
    ]

    @Test func write() throws {
        func value(_ f: Field) -> ContractValue {
            var m: [(String, ContractValue)] = [("index", ContractValue(f.index)), ("tag", .string(f.tag)), ("type", .string(f.type))]
            for (k, v) in [("autocomplete", f.autocomplete), ("name", f.name), ("id", f.id), ("label", f.label), ("placeholder", f.placeholder), ("aria_label", f.ariaLabel)] where !v.isEmpty { m.append((k, .string(v))) }
            if let max = f.maxLength { m.append(("max_length", ContractValue(max))) }
            if !f.options.isEmpty { m.append(("options", ContractValue(f.options))) }
            for (k, v) in [("visible", f.isVisible), ("editable", f.isEditable), ("empty", f.isEmpty)] where !v { m.append((k, .bool(v))) }
            if let v = f.value { m.append(("value", .string(v))) }
            return .object(m)
        }
        func value(_ i: Int, _ m: AutoFillMatch) -> ContractValue {
            var all: [(String, ContractValue)] = [("index", ContractValue(i)), ("kind", .string(m.kind.rawValue)), ("declared", .bool(m.isDeclared))]
            if !m.section.isEmpty { all.append(("section", .string(m.section))) }
            if let f = m.expiryFormat { all.append(("expiry_format", .string(f.rawValue))) }
            if m.twoDigitYear { all.append(("two_digit_year", true)) }
            if let p = m.numberPart { all.append(("number_part", ["index": ContractValue(p.index), "length": ContractValue(p.length)])) }
            return .object(all)
        }
        func value(_ a: AutoFillAddress) -> ContractValue {
            ["given_name": .string(a.givenName), "family_name": .string(a.familyName), "organization": .string(a.organization), "line1": .string(a.line1), "line2": .string(a.line2), "city": .string(a.city), "state": .string(a.state), "postal_code": .string(a.postalCode), "country": .string(a.country), "phone": .string(a.phone), "email": .string(a.email)]
        }
        func value(_ c: PaymentCard) -> ContractValue { ["number": .string(c.number), "month": ContractValue(c.expiryMonth), "year": ContractValue(c.expiryYear), "holder": .string(c.holderName)] }
        let address = AutoFillAddress(givenName: "Ada", familyName: "Lovelace", organization: "Plain", line1: "12 St James's Square", line2: "Flat 3", city: "London", state: "ca", postalCode: "94016", country: "US", phone: "+1 415 555 0100", email: "ada@example.com")
        let card = PaymentCard(number: "4242 4242 4242 4242", expiryMonth: 3, expiryYear: 29, holderName: "Ada King Lovelace")

        let forms: [ContractValue] = Self.forms.map { name, fields in
            let form = AutoFillForm(fields: fields)
            func plan(_ s: AutoFillSource, _ i: Int) -> ContractValue { .array(AutoFillPlan.instructions(for: s, in: form, focused: i).map { ["field": ContractValue($0.field), "values": ContractValue($0.values)] }) }
            return ["name": .string(name), "fields": .array(fields.map(value)), "matches": .array(form.matches.sorted { $0.key < $1.key }.map { value($0.key, $0.value) }),
                    "focused": .array(fields.filter { form.matches[$0.index] != nil }.map { f in
                        ["index": ContractValue(f.index), "group": ContractValue(form.group(at: f.index)?.rawValue), "block": .array(form.block(around: f.index).map { ContractValue($0) }), "security_code_field": form.securityCodeField(near: f.index).map { ContractValue($0) } ?? .null,
                         "with_the_address": plan(.address(address), f.index), "with_the_card": plan(.card(card), f.index)]
                    })]
        }
        // Each word of each rule alone in a form that backs any guess, then with each word that forbids it.
        let backing = Self.tokens("cc-number", "name", "address-line1", "postal-code")
        func guess(_ text: String, tag: String = "input") -> String? { AutoFillClassifier.classify(backing + [Self.field(9, label: text, tag: tag)])[9]?.kind.rawValue }
        let words: [ContractValue] = Self.words.map { w in ["text": .string(w), "input": ContractValue(guess(w)), "select": ContractValue(guess(w, tag: "select")), "textarea": ContractValue(guess(w, tag: "textarea"))] }
        let expiries: [ContractValue] = [("", nil), ("MM/YY", nil), ("MM / YY", nil), ("MM/YYYY", nil), ("MM/AAAA", nil), ("MM.JJJJ", nil), ("MMYY", nil), ("MMYYYY", nil), ("YYYY", nil), ("", 4), ("", 5), ("", 6), ("", 7), ("MM/YY", 6), ("MM/YY", 7), ("MM/YYYY", 7), ("MM/YYYY", 6), ("MMYYYY", 9), ("MM-YY", 9)].map { p, max in
            ["placeholder": .string(p), "max_length": max.map { ContractValue($0) } ?? .null, "format": .string(AutoFillClassifier.expiryFormat(of: Self.field(0, placeholder: p, max: max)).rawValue)]
        }

        let captured: [ContractValue] = Self.kept.map { name, fields in
            ["name": .string(name), "fields": .array(fields.map(value)), "kept": .array(AutoFillCapture.captures(from: AutoFillForm(fields: fields)).map { c in
                switch c { case .address(let a): ["address": value(a), "key": .string(AutoFillRules.key(c))]; case .card(let p): ["card": value(p), "key": .string(AutoFillRules.key(c))] }
            })]
        }

        // Saving: ids are the places in the list, so 'replaces' is one of them.
        let good = PaymentCard(number: "4242424242424242", expiryMonth: 3, expiryYear: 2099), old = PaymentCard(number: "4242424242424242", expiryMonth: 3, expiryYear: 2026), other = PaymentCard(number: "5555555555554444", expiryMonth: 3, expiryYear: 2099)
        let past = PaymentCard(number: "4242424242424242", expiryMonth: 3, expiryYear: 2020), broken = PaymentCard(number: "4242424242424241", expiryMonth: 3, expiryYear: 2099)
        func save(_ name: String, _ c: AutoFillCapture, cards: [PaymentCard] = [], addresses: [AutoFillAddress] = [], canKeep: Bool = true, passed: Int = 0, asked: Set<String> = []) -> ContractValue {
            let said = AutoFillRules.saveDecision(for: c, addresses: addresses, cards: cards.map(\.summary), canKeepCards: canKeep, passed: passed, asked: asked)
            let decision = switch said { case .none: "no"; case .offer(nil): "offer"; case .offer(let id?): "offer in place of \(cards.firstIndex { $0.id == id }!)" }
            let what: ContractValue = switch c { case .card(let p): ["card": value(p)]; case .address(let a): ["address": value(a)] }
            return ["name": .string(name), "sent": what, "cards": .array(cards.map(value)), "addresses": .array(addresses.map(value)), "can_keep_cards": .bool(canKeep), "passed": ContractValue(passed), "asked": ContractValue(asked.sorted()), "decision": .string(decision)]
        }
        let saves: [ContractValue] = [
            save("new", .card(good)), save("asked already", .card(good), asked: [AutoFillRules.key(.card(good))]), save("another was asked", .card(good), asked: [AutoFillRules.key(.card(old))]), save("saved", .card(good), cards: [good]), save("saved and an old one", .card(good), cards: [old, good]), save("renewed", .card(good), cards: [other, old]),
            save("renewed when full", .card(good), cards: [old] + Array(repeating: other, count: 9)), save("nine", .card(good), cards: Array(repeating: other, count: 9)), save("ten", .card(good), cards: Array(repeating: other, count: 10)), save("no passcode", .card(good), canKeep: false), save("expired", .card(past)), save("broken", .card(broken)),
            save("two passed", .card(good), passed: 2), save("three passed", .card(good), passed: 3), save("an address", .address(address)), save("an address without a passcode", .address(address), canKeep: false), save("a saved address", .address(address), addresses: [address]), save("an empty address", .address(AutoFillAddress(country: "US"))),
            save("nine addresses", .address(address), addresses: Array(repeating: AutoFillAddress(line1: "Elsewhere"), count: 9)), save("ten addresses", .address(address), addresses: Array(repeating: AutoFillAddress(line1: "Elsewhere"), count: 10)), save("three passed, an address", .address(address), passed: 3),
        ]
        var variants: [(String, AutoFillAddress)] = [("the same", address), ("nothing", AutoFillAddress())]
        func vary(_ name: String, _ change: (inout AutoFillAddress) -> Void) { var a = address; change(&a); variants.append((name, a)) }
        vary("other case and marks") { $0.givenName = "ADA"; $0.line1 = "12 St. James's square"; $0.postalCode = "940-16" }
        vary("no email") { $0.email = "" }; vary("another email") { $0.email = "x@example.com" }; vary("another line 2") { $0.line2 = "Flat 4" }; vary("another state") { $0.state = "NY" }; vary("another country") { $0.country = "GB" }; vary("another company") { $0.organization = "x" }
        vary("a phone without its country") { $0.phone = "415 555 0100" }; vary("the last seven") { $0.phone = "5550100" }; vary("another phone") { $0.phone = "4155550101" }; vary("another area") { $0.phone = "2125550100" }

        let numbers = ["4242424242424242", "4242424242424243", "424242424242", "424242424242424", "4222222222222", "4242 4242 4242 4242", "", "9", "0000000000000000", "5555555555554444", "2221000000000009", "2220990000000000", "2720990000000007", "2721000000000004", "5000000000000611", "378282246310005", "343434343434343", "37828224631000", "6011111111111117",
                       "6500000000000002", "6440000000000005", "6221260000000000", "6229250000000000", "6229260000000000", "3528000000000007", "3589000000000003", "3527000000000000", "3056930009020004", "36227206271667", "3800000000000006", "6200000000000005", "6759649826438453", "5612345678901234", "7000000000000005"]
        let dates = ["03/29", "3 / 2029", "0329", "032029", "2029-03", "13/29", "00/29", "soon", "3", "329", "03/29/30", "03/1999", "03/2099", "03/2100", "99/03", "03 29", ""]
        let calendar = Calendar(identifier: .gregorian), now = calendar.date(from: DateComponents(year: 2026, month: 12, day: 7))!
        let scans: [[String]] = [
            ["PLAIN BANK", "4242 4242 4242 4242", "VALID THRU 03/29", "ADA LOVELACE", "VISA"], ["5555", "5555", "5555", "4444", "11/30"], ["4242 4Z42 4242 4242"], ["6O11 1111 1l11 1117"], ["6O1I IIIl 1l11 1117"], ["O4242 4242 4242 4242"], ["PLAIN BANK", "4242 4242 4242 4241", "03/29"], ["Customer service 1 800 555 0100", "ADA LOVELACE"], [],
            ["3782 822463 10005", "MEMBER SINCE 05/19", "VALID THRU 08/2028"], ["4242 4242 4242 4242", "01/22"], ["4242 4242 4242 4242", "GOOD THRU 12 / 26"], ["4242 4242 4242 4242", "11/26"], ["4242 4242 4242 4242", "13/29"], ["4242 4242 4242 4242", "12/46"], ["4242 4242 4242 4242", "01/47"], ["4242 4242 4242 4242", "12/29 03/30 5/31"],
            ["4242 4242 4242 4242 03/29"], ["3782 822463 10005 08/28"], ["4242-4242-4242-4242"], ["4242.4242.4242.4242"], ["5555555555554444", "4242424242424242"],
        ]
        let countries = ["US", "us", "  us  ", "usa", "U.S.", "America", "UK", "england", "espana", "ESPA\u{D1}A", "Spain", "osterreich", "mexico", "united kingdom", "Deutschland", "Korea", "XX", "Narnia", "  ", "__", "Cote d'Ivoire", "T\u{FC}rkiye"]
        try Contract.write("browser/autofill-rules.json", [
            "_note": """
                AutoFillClassifier, AutoFillPlan, AutoFillCapture, AutoFillRules, CardNumber, CardBrand, Regions and CardScan of iOS. A field shows only what differs from: seen, free to edit, empty, no words. The numbers are test numbers of the card makers. \
                'words' puts each text in the label of one more field in a form with a card number and an address. A country's words and the months of a list hold the names of the phone's language too; here that is English.
                """,
            "address": value(address), "card": value(card), "forms": .array(forms), "words": .array(words), "expiry_formats": .array(expiries), "sent_forms": .array(captured), "saves": .array(saves),
            "same_address": .array(variants.map { ["name": .string($0.0), "sent": value($0.1), "same": .bool(address.matches($0.1)), "title": .string($0.1.title), "summary": .string($0.1.summary), "empty": .bool($0.1.isEmpty)] }),
            "card_values": .array(AutoFillKind.allCases.filter(\.isCard).map { ["kind": .string($0.rawValue), "values": ContractValue(card.values(for: AutoFillMatch(kind: $0, isDeclared: true)))] }),
            "brands": .array(CardBrand.allCases.map { b in ["brand": .string(b.rawValue), "spellings": ContractValue(b.spellings), "lengths": .array(b.lengths.sorted().map { ContractValue($0) }), "grouping": .array(b.grouping.map { ContractValue($0) })] }),
            "numbers": .array(numbers.map { ["number": .string($0), "brand": .string(CardBrand(number: $0).rawValue), "luhn": .bool(CardNumber.passesLuhn($0)), "valid": .bool(CardNumber.isValid($0)), "grouped": .string(CardNumber.grouped($0))] }),
            "dates": .array(dates.map { d in ["text": .string(d), "date": CardNumber.expiry(from: d).map { ["month": ContractValue($0.month), "year": ContractValue($0.year)] } ?? .null] }),
            "scans_at": "2026-12-07", "scans": .array(scans.map { lines in
                let r = CardScan.read(lines, now: now, calendar: calendar)
                return ["lines": ContractValue(lines), "number": ContractValue(r?.number), "month": r?.expiryMonth.map { ContractValue($0) } ?? .null, "year": r?.expiryYear.map { ContractValue($0) } ?? .null]
            }),
            "states": .array(["california", "CA", " ny ", "Bavaria", "", "Quebec"].map { ["state": .string($0), "spellings": ContractValue(Regions.spellings(ofState: $0))] }),
            "countries": .array(countries.map { ["country": .string($0), "code": ContractValue(Regions.countryCode(for: $0)), "spellings": ContractValue(Regions.spellings(ofCountry: $0))] }),
        ])
        try Contract.require(Set(forms.isEmpty ? [] : Self.words.compactMap { guess($0) }).count >= 18, "few words are known")
    }

    static let words: [String] = [
        "cvc", "cvv", "csc", "cvn", "cid", "cv2", "security code", "securitycode", "card code", "cardcode", "verification code", "verification number", "verification value", "card verification", "sicherheitscode", "kartenprufnummer",
        "prufziffer", "prufnummer", "cryptogramme", "code de securite", "codigo de seguridad", "codice di sicurezza", "codigo de seguranca", "beveiligingscode", "postal cvc", "zip cvc", "sms cvc", "otp cvc", "promo cvc",
        "coupon cvc", "discount cvc", "voucher cvc", "gift cvc", "card number", "cardnumber", "card no", "cardno", "card num", "cardnum", "cc number", "ccnumber", "cc num", "ccnum", "cc no", "ccno", "credit card", "creditcard",
        "debit card", "debitcard", "pan", "card nr", "cardnr", "kartennummer", "kreditkartennummer", "kreditkarte", "numero de carte", "numero de la carte", "numero carte", "numero de tarjeta", "numero de la tarjeta", "numero tarjeta",
        "numero di carta", "numero della carta", "numero carta", "numero do cartao", "numero cartao", "kaartnummer", "kortnummer", "gift card number", "loyalty card number", "member card number", "reward card number", "store card card number",
        "library card number", "name card number", "holder card number", "expir card number", "type card number", "id card card number", "last 4 card number", "last four card number", "name on card", "nameoncard", "card name",
        "cardname", "cardholder", "card holder", "cc name", "ccname", "holder name", "holdername", "card owner", "name as it appears", "name on the card", "karteninhaber", "titulaire", "nom sur la carte", "titular", "nombre en la tarjeta",
        "nome sulla carta", "intestatario", "nome no cartao", "naam op kaart", "kaarthouder", "exp month", "expmonth", "expiry month", "expirymonth", "expiration month", "expirationmonth", "exp mm", "expmm", "exp mo", "expmo",
        "cc month", "ccmonth", "card month", "cardmonth", "expire month", "month of expir", "ablaufmonat", "gultig monat", "mois d expiration", "mes de vencimiento", "mes de caducidad", "mese di scadenza", "mes de validade",
        "vervalmaand", "exp year", "expyear", "expiry year", "expiryyear", "expiration year", "expirationyear", "exp yy", "expyy", "exp yr", "expyr", "cc year", "ccyear", "card year", "cardyear", "expire year", "year of expir",
        "ablaufjahr", "gultig jahr", "annee d expiration", "ano de vencimiento", "ano de caducidad", "anno di scadenza", "ano de validade", "vervaljaar", "expir", "exp date", "expdate", "cc exp", "ccexp", "card exp", "cardexp",
        "exp", "valid thru", "valid through", "valid until", "good thru", "mm yy", "mm aa", "mm jj", "mmyy", "ablaufdatum", "gultig bis", "date d expiration", "vencimiento", "caducidad", "scadenza", "validade", "vervaldatum",
        "geldig tot", "passport expir", "license expir", "licence expir", "visa expir expir", "id expir expir", "document expir", "birth expir", "geburt expir", "dob expir", "naissance expir", "nacimiento expir", "nascita expir",
        "card type", "cardtype", "cc type", "cctype", "card brand", "cardbrand", "kartentyp", "email", "e mail", "mail", "courriel", "correo", "posta elettronica", "phone", "tel", "mobile", "cell", "telefon", "telephone",
        "telefono", "telefone", "celular", "movil", "handy", "portable", "gsm", "contact number", "contactnumber", "mobiel", "cellulare", "country code phone", "countrycode phone", "area code phone", "areacode phone", "extension phone",
        "ext phone", "prefix phone", "zip", "zipcode", "zip code", "postal", "postcode", "post code", "plz", "postleitzahl", "code postal", "codigo postal", "cap", "cep", "postnummer", "pin code", "pincode", "eircode", "country",
        "land", "pays", "pais", "paese", "nazione", "nation", "country region", "countryregion", "code country", "phone country", "calling country", "dial country", "state", "province", "region", "county", "prefecture", "bundesland",
        "provincia", "estado", "departement", "provincie", "canton", "kanton", "administrative area", "administrativearea", "address level1", "addresslevel1", "united states state", "country state", "real estate state", "statement state",
        "city", "town", "suburb", "locality", "ort", "stadt", "ville", "ciudad", "localidad", "poblacion", "citta", "comune", "cidade", "localidade", "woonplaats", "plaats", "municipality", "address level2", "addresslevel2",
        "capacity city", "velocity city", "ethnicity city", "opacity city", "address line 2", "address line2", "addressline2", "address 2", "address2", "addr 2", "addr2", "line 2", "line2", "street 2", "street2", "apartment",
        "apt", "suite", "unit", "apt suite", "address complement", "complement", "adresszusatz", "zusatz", "complemento", "appartement", "toevoeging", "building", "floor", "address second", "second line", "address line 3",
        "address line3", "addressline3", "address 3", "address3", "line 3", "line3", "address line 1", "address line1", "addressline1", "address 1", "address1", "addr 1", "addr1", "line 1", "line1", "street 1", "street1",
        "street address", "streetaddress", "street", "strasse", "stra\u{DF}e", "straat", "calle", "rue", "via", "house number", "hausnummer", "email address line 1", "e mail address line 1", "mail address line 1", "ip address line 1",
        "web address line 1", "url address line 1", "mac address address line 1", "wallet address line 1", "company", "organization", "organisation", "business name", "businessname", "firma", "unternehmen", "societe", "entreprise",
        "empresa", "azienda", "bedrijf", "first name", "firstname", "fname", "given name", "givenname", "forename", "vorname", "prenom", "nombre", "nome", "primeiro nome", "voornaam", "first", "given", "last first name",
        "user first name", "apellido first name", "cognome first name", "last name", "lastname", "lname", "family name", "familyname", "surname", "nachname", "familienname", "nom de famille", "apellido", "cognome", "sobrenome",
        "ultimo nome", "achternaam", "last", "family", "user last name", "middle name", "middlename", "mname", "middle initial", "middleinitial", "mi", "additional name", "zweiter vorname", "segundo nombre", "full name",
        "fullname", "your name", "yourname", "recipient", "contact name", "contactname", "customer name", "customername", "name", "nom", "nombre completo", "nome completo", "naam", "vollstandiger name", "user full name",
        "login full name", "company full name", "business full name", "organization full name", "organisation full name", "nick full name", "display full name", "screen full name", "account full name", "file full name", "domain full name",
        "host full name", "project full name", "team full name", "pet full name", "school full name", "bank full name", "product full name", "item full name", "list full name", "group full name", "street full name", "city full name",
        "event full name", "gift message full name", "address full name", "shipping_address_first_name full name", "enterAddressCity full name", "address", "adresse", "direccion", "indirizzo", "endereco", "adres", "anschrift",
        "domicilio", "email address", "e mail address", "mail address", "ip address", "web address", "url address", "mac address address", "wallet address", "bitcoin address", "postal address", "promo address", "Security code (not postal code) address",
    ]
}
