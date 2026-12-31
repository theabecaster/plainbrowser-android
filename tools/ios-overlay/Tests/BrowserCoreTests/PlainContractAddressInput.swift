// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import BrowserCore
import Foundation
import Testing

/// `browser/address-input.json`: what typed text means, a page or a search, by the pinned AddressBarInput.
@Suite struct PlainContractExportAddressInput {
    @Test func write() throws {
        let typed = [
            "example.com", "swift.org/documentation", "  Apple.com  ", "https://www.apple.com/iphone", "http://neverssl.com", "about:blank", "ABOUT:Blank", "localhost:8080", "192.168.1.1", "10.0.0.2:3000/admin",
            "hello world", "swift", "what is example.com", "3.14", "999.1.1.1", "foo.", "https://", "mailto:me@example.com", "", " \n\t", "HTTPS://Example.COM/A", "HTTP:example.com", "https:/example.com", "https:///x",
            "localhost", "LOCALHOST/a", "localhost.", "example.com:8080", "example.com:", "example.com:99999", "example.com:abc", "example.com?q=1", "example.com#part", "example.com/a b", "https://example.com/a b", "example.com\u{A0}x",
            "example..com", ".example.com", "example.com.", "example.c", "example.c0m", "example.co.uk", "example.123", "1.2.3", "1.2.3.4.5", "01.2.3.4", "0001.2.3.4", "1.2.3.256", "+1.2.3.4", "1.2.3.4/x?y#z", "[::1]", "http://[::1]:3000/", "[2001:db8::1]/a",
            "user@example.com", "user:pw@example.com", "https://user:pw@example.com/", "javascript:alert(1)", "data:text/html,hi", "file:///etc/hosts", "ftp://example.com/", "tel:5550100", "plainbrowser://open", "view-source:https://example.com",
            "b\u{FC}cher.example", "https://b\u{FC}cher.example/\u{FC}", "xn--bcher-kva.example", "example.\u{43C}\u{43E}\u{441}\u{43A}\u{432}\u{430}", "\u{4F8B}\u{3048}.\u{30C6}\u{30B9}\u{30C8}", "example\u{3002}com", "example.com/%zz", "example.com/%20", "a_b.example", "-a.example", "node.js", "C++", "what?", "a/b", "/path", "//example.com/a", "?q", "#tag", "100%", "\u{1F600}.example", "\u{200B}example.com", "\u{FEFF}example.com", "example.com\n",
        ]
        let rows: [ContractValue] = typed.map { text in
            switch AddressBarInput(text) {
            case nil: ["typed": .string(text), "is": "nothing"]
            case .search(let words)?: ["typed": .string(text), "is": "search", "words": .string(words)]
            case .url(let url)?: ["typed": .string(text), "is": "page", "url": .string(url.absoluteString)]
            }
        }
        try Contract.write("browser/address-input.json", ["_note": "What text typed into the address field means. url is the exact address iOS hands to the page.", "cases": .array(rows)])
    }
}
