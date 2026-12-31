// Android's (tools/ios-overlay/). Copied into a private copy of the pinned iOS tree, never into the iOS repo.
import Foundation
import PlainShared
import Testing

/// `browser/plain-links.json`: every plainbrowser: link and the command it is, both ways, by the pinned PlainLink.
@Suite struct PlainContractExportPlainLinks {
    private func value(_ c: PlainCommand?) -> ContractValue {
        switch c {
        case nil: .null
        case .focusSearch?: ["do": "focus_search"]
        case .search(let words)?: ["do": "search", "words": .string(words)]
        case .open(let url, let from)?: ["do": "open", "url": .string(url.absoluteString), "from": .string(from == .otherApp ? "other_app" : "system")]
        case .newTab?: ["do": "new_tab"]
        case .newPrivateTab?: ["do": "new_private_tab"]
        case .showTabs?: ["do": "show_tabs"]
        case .openChat(let c, let m, let a)?: ["do": "open_chat", "conversation": .string(c), "message": ContractValue(m), "account_tag": ContractValue(a)]
        case .openMessages?: ["do": "open_messages"]
        }
    }

    @Test func write() throws {
        try Contract.require(PlainLink.scheme == "plainbrowser", "another scheme: \(PlainLink.scheme)")
        let c = "11111111-2222-4333-8444-555555555555", m = "66666666-7777-4888-9999-AAAAAAAAAAAA", page = URL(string: "https://example.com/a?b=c&d=%26#e")!
        let commands: [PlainCommand] = [
            .focusSearch, .search("plain browser"), .search("a&b=c+d #\u{E9}\u{1F600}%"), .open(page), .open(page, from: .otherApp), .newTab, .newPrivateTab, .showTabs,
            .openChat(conversationID: c, messageID: nil), .openChat(conversationID: c, messageID: m), .openChat(conversationID: c, messageID: m, accountTag: "Ab_-9"), .openMessages,
        ]
        let s = "plainbrowser://", links = [
            "https://example.com/", "HTTP://Example.com", "https:///x", "https://", "ftp://example.com/", "PLAINBROWSER://Search?q=x", s + "search", s + "search?q=", s + "search?q=%20%0A", s + "search?q=%20a%20", s + "search?q=a+b", s + "search?Q=a", s + "search?q=a&q=b",
            s + "open", s + "open?url=", s + "open?url=https%3A%2F%2Fexample.com%2F", s + "open?url=https://example.com/", s + "open?url=HTTPS://example.com/", s + "open?url=example.com", s + "open?url=https:///x", s + "open?url=javascript:alert(1)", s + "open?url=file:///etc/hosts", s + "open?url=plainbrowser://tabs", s + "open/x?url=https://example.com/",
            s + "new-tab", s + "NEW-TAB", s + "new-tab?x=1", s + "private-tab", s + "tabs", s + "tabs/", "plainbrowser:tabs", "plainbrowser:/tabs", "plainbrowser-dev://tabs", "other://tabs", s, s + "unknown", s + "messages",
            s + "chat", s + "chat?c=1", s + "chat?c=\(c)", s + "chat?c=\(c.lowercased())&m=\(m.lowercased())", s + "chat?c=\(c)&m=", s + "chat?c=\(c)&m", s + "chat?c=\(c)&m=x", s + "chat?c=\(c)&a=", s + "chat?c=\(c)&a", s + "chat?c=\(c)&a=a.b", s + "chat?c=\(c)&a=\(String(repeating: "a", count: 64))", s + "chat?c=\(c)&a=\(String(repeating: "a", count: 65))", s + "chat?c=\(c)&a=%C3%A9", s + "chat?c=\(c)&m=x&a=a.b",
        ]
        try Contract.write("browser/plain-links.json", [
            "_note": "Plain's own links. written: the link the app makes for a command, and what it reads back. read: a link from outside and its command, null for none. A debug build of iOS also takes from=app on open, for its UI tests; that is not the product's and is left out here.",
            "written": .array(commands.map { let url = PlainLink.url(for: $0); return ["command": value($0), "link": .string(url.absoluteString), "reads_back": value(PlainLink.command(from: url))] }),
            "read": .array(links.map { link in
                guard let url = URL(string: link) else { return ["link": .string(link), "is_url": .bool(false)] }
                return ["link": .string(link), "is_url": .bool(true), "command": value(PlainLink.command(from: url))]
            }),
        ])
    }
}
