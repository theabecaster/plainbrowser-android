package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Test

/** What typed text may go to the search engine (BrowserCoreTests/SuggestionPrivacyTests.swift, SuggestionPolicyTests). */
class SuggestionPolicyTests {
    /** The iPhone's answers, whole texts and texts on their way: `browser/suggestion-policy.json`. */
    @Test fun everyRecordedText() {
        val recorded = contractFile("suggestion-policy.json")
        compareContract(recorded.list("texts"), "may_be_sent") { SuggestionPolicy.allowsRemote(it.text("text")!!) }
        compareContract(recorded.list("typed"), "may_be_sent") { case -> case.text("text")!!.let { text -> List(text.length) { SuggestionPolicy.allowsRemote(text.take(it + 1)) } } }
    }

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

    @Test fun personalTextStaysLocal() {
        for (text in listOf(
            // E-mail addresses and logins, wherever they stand.
            "ana@", "ana@example.com", "user:pass@host", "write to ana@example.com today", "@ana ben@", "ana@example.com\n",
            // Card and phone numbers.
            "123456789", "4242424242424242", "4242 4242 4242 4242", "4242-4242-4242-4242", "4242 - 4242 4", "555-123-4567", "+1 555 123 4567",
            "card 4242 4242 4242 4242 visa", "555\u2011123\u20114567", "4242\u00A04242\u00A04242", "(555) 123-4567", "+1 (555) 123-4567",
            "call (555)123-4567", "555.123.4567", "call 555.123.4567", "+1 555.123.4567 ana", "call 5551234567", "555 (123) 4567",
            // Digits of other scripts, one of them outside the first plane, as is the sign before the last @.
            "\u0664\u0662\u0664\u0662\u0664\u0662\u0664\u0662\u0664", "\uD835\uDFD2".repeat(9), "\uD83D\uDE00@example.com",
        )) expect(!SuggestionPolicy.allowsRemote(text), text)
    }

    @Test fun handlesDatesAndShortNumbersGoToTheEngine() {
        for (text in listOf(
            "@name", "who is @name", "@", "a @ b", "@ana @ben", "2026-12-30", "events 2026-12-30", "1939-1945", "war 1939 - 1945", "12345678",
            "iphone 17 vs iphone 16", "1984 book 1949 author", "10 20 30 40", "12345 a 67890", "windows 11 24h2", "2026-12-30 weather 2026-12-31",
            "iphone 17 (2026)", "python 3.14.2", "3.14159", "ios 27.2.1 (24B8117)", "born 12345. 67890", "from 1234...56789",
            "12345 .67890",
        )) expect(SuggestionPolicy.allowsRemote(text), text)
    }

    /** Everything typed up to the second text may go out; from the next character on, nothing does. */
    @Test fun typedOneCharacterAtATime() {
        for ((text, sent) in listOf(
            "ana@example.com" to "ana", "mail ana@example.com" to "mail ana", "user:pass@host" to "user:pass",
            "4242 4242 4242 4242" to "4242 4242 ", "555-123-4567" to "555-123-45", "(555) 123-4567" to "(555) 123-45",
            "call 555.123.4567" to "call 555.123.45", "4242424242424242" to "42424242",
            "@name" to "@name", "2026-12-30" to "2026-12-30", "1939-1945 war" to "1939-1945 war",
        )) for (end in 1..text.length) {
            val typed = text.take(end)
            expect(SuggestionPolicy.allowsRemote(typed) == (end <= sent.length), typed)
        }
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
