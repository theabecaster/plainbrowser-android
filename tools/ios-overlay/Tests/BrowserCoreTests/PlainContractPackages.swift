// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
@testable import BrowserCore
import Foundation
import Testing

/// contract/vectors/browser/packages.json: the codes of packages in a text, in the field and in the address of a carrier's page.
@Suite struct PlainContractExportPackages {
    static let codes = [
        "1Z999AA10123456784", "1Z5R89390357567127", "9400111201080805483016", "9205590164917312751089", "RB123456785US", "EE123456785ES", "CP123456785MX", "RR123456785GB", "RR123456785DE", "RR123456785FR", "RR123456785AR",
        "RR123456785CA", "TBA123456789012", "TBC123456789012", "TBD123456789012", "PQ4F6P0703673180128001A", "PQAAAAAAAAA3180128001AB", "986578788855", "449044304137821", "3318810025", "1234567891", "8055241380ABCDEF123456", "LX123456785CN",
        "1Z999AA10123456785", "1Z999AA1012345678G", "9400111201080805483017", "RB123456784US", "RB123456785JP", "986578788856", "449044304137822", "3318810026", "C11031500001879", "LP00123456789012",
    ]

    @Test func write() throws {
        func value(_ c: PackageCode) -> ContractValue {
            ["at": ContractValue(c.range.location), "length": ContractValue(c.range.length), "written": .string(c.written), "key": .string(c.key), "carrier": .string(c.carrier.rawValue), "strong": .bool(c.isStrong)]
        }
        func one(_ c: PackageCode?) -> ContractValue { c.map(value) ?? .null }
        let c = Self.codes
        var texts = c.flatMap { [$0, "Here it is: \($0) thanks", "Tracking: \($0)"] }
        texts += [
            "", "hello 12345", "ups: 1z 999 aa1 01 2345 6784.", "9400 1112 0108 0805 4830 16", "1Z-999-AA1-01-2345-6784", "x1Z999AA10123456784", "1Z999AA10123456784x", "\u{F1}1Z999AA10123456784\u{F1}", "1Z\u{A0}999AA10123456784", "Call 986578788855", "DHL tracking 3318810025",
            "gu\u{ED}a 986578788855", "GU\u{CD}A: 986578788855", "tracked 986578788855", "\u{1F4E6} 1Z999AA10123456784", "1Z999AA10123456784 RR123456785GB", "RR123456785GB, 1Z999AA10123456784 y seguimiento 986578788855", "  1Z999AA10123456784\n", "https://www.ups.com/track?tracknum=1Z999AA10123456784",
            "Call me at +34 612 345 678 or 612345678", "My number is (415) 555-0132, order #1123456789", "IBAN ES91 2100 0418 4502 0005 1332", "Card 4111 1111 1111 1111 exp 12/29", "See you 2026-12-18 at 10:30", "Pedido 4024007198964", "Tracking order 1234567890123456", "\u{661}\u{662}\u{663}\u{664}\u{665}\u{666}\u{667}\u{668}\u{669}\u{660}",
        ]
        let carriers = ["UPS", "USPS", "US Postal Service", "FedEx", "DHL", "Amazon", "Estafeta", "Canada Post", "Correos de M\u{E9}xico", "Correos", "Nobody"]
        let read: [ContractValue] = texts.map { text in
            let found = PackageCodes.recognize(text), weak = PackageCodes.indexable(text)
            // As the phone's own reader would say it: each weak code, by a carrier that fits and by one that does not.
            let apple = (weak.isEmpty ? [] : ["FedEx", "DHL", "UPS"]).map { name in (name, PackageCodes.recognize(text, apple: weak.map { PackageAppleMatch(range: $0.range, carrier: name, number: $0.written) })) }
            let without = found.first.map { PackageCodes.recognize(text, excluding: [NSRange(location: $0.range.location, length: 1)]) }
            return ["text": .string(text), "might_contain": .bool(PackageCodes.mightContain(text)), "has_cue_word": .bool(PackageCodes.hasCueWord(text)), "needs_agreement": .bool(PackageCodes.needsAgreement(text)), "recognized": .array(found.map(value)),
                    "with_the_reader_saying": .array(apple.map { ["carrier": .string($0.0), "recognized": .array($0.1.map(value))] }), "without_the_first": without.map { .array($0.map(value)) } ?? .null,
                    "indexable": .array(weak.map(value)), "code_only": one(PackageCodes.codeOnly(text, codes: found))]
        }
        let inputs = texts + [
            "   ", "Call me 986578788855", "ABCDEFGHIJK", "1Z99", "see https://example.com/123456789", "Pedido: 4024 0071 9896 4 llega ma\u{F1}ana", "Please call 9865 7878 8855", "9865 7878 8855", "1LS7 2345 6789 0123", "rr123456785gb", "Your UPS package 1Z5R89390357567127 is on its way",
            "ABC1234", "ABCD1234", "ABCDE123", String(repeating: "A1", count: 20), String(repeating: "A1", count: 20) + "A", "ABCD 1234 5678", "ABC 1234 5678", "12345678\u{F1}", String(repeating: " ", count: 3000) + "RR123456785GB", "RR123456785GB " + String(repeating: "x", count: 1986), "RR123456785GB " + String(repeating: "x", count: 1987),
        ]
        let templates = ["ups", "usps", "fedex", "dhl", "amazon", "correos", "correosMX", "estafeta", "canadaPost", "post(GB)", "post(DE)", "post(FR)", "post(AR)", "post(JP)", "other", "nobody"].map { PackageCarrier(rawValue: $0) }
        let address = Self.addresses + templates.flatMap { t in c.prefix(4).compactMap { t.trackingURL(for: $0)?.absoluteString } }
        try Contract.write("browser/packages.json", [
            "_note": """
                PackageCodes, PackageCarrier and PackagePages of iOS. Places and lengths are UTF-16 units. A strong code stands by its own check digit; a weak one needs a cue word and the phone's own reader of \
                tracking numbers to agree: with_the_reader_saying is what is recognized when it names every weak code and that carrier. without_the_first leaves out the first letter of the first code found. \
                Names of carriers are the English ones.
                """,
            "texts": .array(read),
            "typed": .array(inputs.map { ["text": .string($0), "code": one(PackageCodes.typed($0))] }),
            "pages": .array(address.map { ["address": .string($0), "code": one(PackagePages.code(in: URL(string: $0)))] }),
            "carriers": .array(templates.map { t in
                ["carrier": .string(t.rawValue), "name": t == .other || t.rawValue == "post(JP)" ? .null : .string(t.name), "known": .bool(t.isKnown), "page": ContractValue(t.trackingPage?.absoluteString),
                 "address_of_AB123": ContractValue(t.trackingURL(for: "AB123")?.absoluteString), "address_of_a_bad_code": ContractValue(t.trackingURL(for: "1Z&x=1")?.absoluteString)]
            }),
            "names_of_the_reader": .array(carriers.map { ["name": .string($0), "carrier": ContractValue(PackageCarrier.fromApple($0)?.rawValue)] }),
            "shortened": .array((c + ["TBA12345", "123456789012", "1234567890123"]).map { ["key": .string($0), "short": .string(PackageCode.shortened($0))] }),
        ])
        let named = Set(read.count == texts.count ? c.compactMap { PackageCodes.typed($0)?.carrier.rawValue } : [])
        try Contract.require(named.isSuperset(of: ["ups", "usps", "fedex", "dhl", "amazon", "correos", "correosMX", "canadaPost", "estafeta", "post(GB)", "post(DE)", "post(FR)", "post(AR)", "other"]), "a carrier has no code: \(named.sorted())")
    }

    static let addresses = [
        "https://www.ups.com/track?tracknum=1Z999AA10123456784",
        "https://www.ups.com/track?loc=en_US&tracknum=1Z5R89390357567127&requester=ST/trackdetails",
        "https://www.ups.com/WebTracking/track?track=yes&trackNums=1Z999AA10123456784",
        "https://wwwapps.ups.com/WebTracking/processInputRequest?InquiryNumber1=1Z999AA10123456784",
        "https://tools.usps.com/go/TrackConfirmAction?tLabels=9400111201080805483016",
        "https://tools.usps.com/go/TrackConfirmAction.action?tLabels=9205590164917312751089",
        "https://tools.usps.com/go/TrackConfirmAction?tLabels=9400111201080805483016%2C9205590164917312751089",
        "https://www.fedex.com/fedextrack/?trknbr=449044304137821",
        "https://www.fedex.com/wtrk/track/?trknbr=449044304137821",
        "https://www.fedex.com/apps/fedextrack/?tracknumbers=449044304137821",
        "https://www.dhl.com/global-en/home/tracking/tracking-express.html?submit=1&tracking-id=1234567891",
        "https://www.dhl.com/us-en/home/tracking/tracking-parcel.html?submit=1&tracking-id=JJD0099999999",
        "https://track.amazon.com/tracking/TBA123456789012",
        "https://www.correos.es/es/es/herramientas/localizador/envios/detalle?tracking-number=PQ4F6P0703673180128001A",
        "https://www.canadapost-postescanada.ca/track-reperage/en#/search?searchFor=7023210039414604",
        "https://www.royalmail.com/track-your-item#/tracking-results/RR123456785GB",
        "https://www.dhl.de/de/privatkunden/pakete-empfangen/verfolgen.html?piececode=00340434161094042557",
        "https://www.laposte.fr/outils/suivre-vos-envois?code=6A12345678901",
        "https://www.laposte.fr/outils/track-a-parcel?code=6A12345678901",
        "https://tools.usps.com/go/TrackConfirmAction?tLabels=LX123456785CN",
        "https://www.fedex.com/fedextrack/?trknbr=123456789012",
        "https://www.ups.com/track?tracknum=1z%20999%20aa1%2001%202345%206784",
        "https://www.ups.com/track?TRACKNUM=1Z999AA10123456784",
        "https://www.ups.com/",
        "https://www.ups.com/us/en/Home.page",
        "https://www.ups.com/track",
        "https://www.ups.com/track?loc=en_US",
        "https://www.ups.com/ship?tracknum=1Z999AA10123456784",
        "https://tools.usps.com/go/TrackConfirmAction",
        "https://www.usps.com/",
        "https://www.fedex.com/en-us/home.html",
        "https://www.fedex.com/fedextrack/",
        "https://www.dhl.com/global-en/home.html",
        "https://www.dhl.com/global-en/home/tracking.html",
        "https://track.amazon.com/",
        "https://track.amazon.com/tracking/",
        "https://www.amazon.com/gp/your-account/order-history",
        "https://www.correos.es/es/es/herramientas/localizador/envios",
        "https://www.canadapost-postescanada.ca/track-reperage/en",
        "https://www.canadapost-postescanada.ca/track-reperage/en#/search",
        "https://www.royalmail.com/track-your-item",
        "https://www.laposte.fr/outils/suivre-vos-envois",
        "https://www.estafeta.com/rastrear-envio",
        "https://www.ups.com/trackanything?tracknum=1Z999AA10123456784",
        "https://www.ups.com/us/en/track?tracknum=1Z999AA10123456784",
        "https://www.dhl.com/global-en/home/careers.html?tracking-id=1234567891",
        "https://www.correos.es/es/es/empresas?tracking-number=PQ4F6P0703673180128001A",
        "https://www.dhl.de/de/privatkunden.html?piececode=00340434161094042557",
        "https://www.fedex.com/en-us/shipping.html?trknbr=449044304137821",
        "https://track.amazon.com/tracking/TBA123456789012%2Fjunk",
        "https://track.amazon.com/tracking/TBA123456789012/more",
        "https://www.canadapost-postescanada.ca/track-reperage/en#/search?other=x%26searchFor=7023210039414604",
        "https://www.ups.com/track?other=x%26tracknum=1Z999AA10123456784",
        "https://example.com/track?tracknum=1Z999AA10123456784",
        "https://notups.com/track?tracknum=1Z999AA10123456784",
        "https://ups.com.example.net/track?tracknum=1Z999AA10123456784",
        "https://www.google.com/search?q=1Z999AA10123456784",
        "https://parcelsapp.com/en/tracking/1Z999AA10123456784",
        "https://amazon.com/tracking/TBA123456789012",
        "http://www.ups.com/track?tracknum=1Z999AA10123456784",
        "https://www.ups.com/track?tracknum=",
    ]
}
