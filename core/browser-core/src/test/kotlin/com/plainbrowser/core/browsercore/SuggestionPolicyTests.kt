package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** What typed text may go to the search engine (BrowserCoreTests/SuggestionPrivacyTests.swift, SuggestionPolicyTests). */
class SuggestionPolicyTests {
    @Test fun addressesStayLocal() {
        for (text in listOf(
            // Addresses, typed or on the way.
            "github.com", "github.com/apple/swift", "github.", "github.c", "www.", "www.goo", "nas.local", "printer.home", "en.wikipedia.org/wiki/Swift",
            // Pasted URLs, with or without words after them.
            "https://example.com/private?token=1", "http://intranet", "https://x.example/a look at this", "about:config", "file:///etc/hosts",
            "mailto:me@example.com",
            // Intranet and local names.
            "localhost", "localhost:3000", "intranet/", "intranet?q=1", "wiki/team", "nas:8080", "[::1]", "[fe80::1]:80",
            // IP addresses, whole or partial.
            "192.168.1.1", "192.168.", "10.0.0", "127.0.0.1:8080", "8.8.8.8", "::1", "fe80::1%en0",
            // An address with a path, port or local host, followed by words.
            "localhost/private note", "localhost login", "nas:8080 login", "10.0.0.1 router", "github.com/me/secret-repo issues", "::1 admin",
            "localhost?token=secret note", "example.com?token=secret note", "example.com#private note", "example.com?token=x",
            "intranet/private?token=secret note", "wiki/team notes",
        )) expect(!SuggestionPolicy.allowsRemote(text), text)
    }

    @Test fun searchesGoToTheEngine() {
        for (text in listOf(
            "swift", "swift ui", "weather tomorrow", "c++", "define:", "3.14", "v1.2", "how to use github.com", "U.S. election", "node js", "café",
            "what is 192 168", "github.com down", "c++ tips", "and/or examples", "ac/dc songs", "AC/DC", "24/7 pharmacy", "1/2 cup in grams",
            "tcp/ip", "w/o",
        )) expect(SuggestionPolicy.allowsRemote(text), text)
    }

    /** Swift counts a sign that nobody sees to the character before it, so the name of a machine is still one. */
    @Test fun invisibleSignsDoNotSendAnAddress() {
        // A tag, a joiner, a non-joiner, two variation selectors, a grapheme joiner.
        for (sign in listOf("\uDB40\uDC61", "\u200D", "\u200C", "\uFE0F", "\uDB40\uDD00", "\u034F")) {
            for (text in listOf("nas$sign:8080/login?token=abc", "na${sign}s:8080", "intranet$sign/private?token=secret", "nas$sign:8080 login")) {
                expect(!SuggestionPolicy.allowsRemote(text), text.map { it.code.toString(16) }.toString())
            }
        }
    }

    @Test fun blankIsNotSent() = expect(!SuggestionPolicy.allowsRemote("   "))
}
