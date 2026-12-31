package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Plain's own rules for tracking codes (Swift: `PackageCodesTests`): codes of real shape for each carrier, valid and one digit off, and the texts
 * that hurt when they are taken for one (phones, orders, IBANs, cards, dates).
 */
class PackageCodesTests {
    private fun keys(text: String, readings: List<PackageReading> = emptyList()) = PackageCodes.recognize(text, readings).map { it.key }

    private fun reading(text: String, number: String, carrier: String) =
        listOf(PackageReading(TextPlace(text.indexOf(number), number.length), carrier, number))

    @Test fun strongFormsAnywhere() {
        val cases = listOf(
            "1Z999AA10123456784" to PackageCarrier.UPS,
            "1Z5R89390357567127" to PackageCarrier.UPS,
            "9400111201080805483016" to PackageCarrier.USPS,
            "9205590164917312751089" to PackageCarrier.USPS,
            "RB123456785US" to PackageCarrier.USPS,
            "EE123456785ES" to PackageCarrier.CORREOS,
            "CP123456785MX" to PackageCarrier.CORREOS_MX,
            "RR123456785GB" to PackageCarrier.post("GB"),
            "TBA123456789012" to PackageCarrier.AMAZON,
            "PQ4F6P0703673180128001A" to PackageCarrier.CORREOS,
        )
        for ((code, carrier) in cases) {
            val found = PackageCodes.recognize("Here it is: $code thanks")
            assertEquals(listOf(code), found.map { it.key }, code)
            assertEquals(carrier, found.first().carrier, code)
            expect(found.first().isStrong, code)
        }
    }

    @Test fun oneDigitOffIsNotACode() {
        // A letter in the check place of a UPS code is never its digit (G would count as 8).
        for (code in listOf("1Z999AA10123456785", "1Z999AA1012345678G", "9400111201080805483017", "RB123456784US")) {
            assertEquals(emptyList<String>(), keys("Here it is: $code"), code)
        }
        // C counts as 4, the digit that belongs there.
        assertEquals(emptyList<String>(), keys("1Z999AA1012345678C"))
    }

    /** S10, the code of the world's posts: a check of 10 is written 0, and one of 11 is written 5. */
    @Test fun aPostsCheckOfTwoDigitsIsWrittenAsOne() {
        for (code in listOf("RB003000000US", "RB000000005US")) assertEquals(listOf(code), keys(code), code)
        for (code in listOf("RB003000001US", "RB000000006US")) assertEquals(emptyList<String>(), keys(code), code)
    }

    @Test fun spacedAndLowercaseCodesKeepOneKey() {
        val found = PackageCodes.recognize("ups: 1z 999 aa1 01 2345 6784.")
        assertEquals(listOf("1Z999AA10123456784"), found.map { it.key })
        assertEquals("1z 999 aa1 01 2345 6784", found.first().written)
        assertEquals(listOf("9400111201080805483016"), keys("9400 1112 0108 0805 4830 16"))
    }

    /** A valid S10 check from a post whose page Plain doesn't have. */
    @Test fun unknownPostsAreLeftAlone() = assertEquals(emptyList<String>(), keys("RB123456785JP"))

    @Test fun weakFormsNeedAppleAndACueWord() {
        val text = "Tracking: 986578788855"
        val readings = reading(text, "986578788855", "FedEx")
        assertEquals(emptyList<String>(), keys(text), "no agreement")
        assertEquals(listOf("986578788855"), keys(text, readings))
        assertEquals(emptyList<String>(), keys("Call 986578788855", readings), "no cue word")
        expect(PackageCodes.needsAgreement(text))
        expect(!PackageCodes.needsAgreement("Call 986578788855"))
        assertEquals(PackageCarrier.FEDEX, PackageCodes.recognize(text, readings).first().carrier)
        val call = "Call 986578788855"
        assertEquals(emptyList<String>(), keys(call, reading(call, "986578788855", "FedEx")), "agreed, and still no cue word")
        val another = listOf(PackageReading(readings.first().place, "FedEx", "986578788856"))
        assertEquals(emptyList<String>(), keys(text, another), "the reader saw another number there")
    }

    @Test fun appleChoosesAmongWeakCarriersOnlyWhenItFits() {
        val text = "DHL tracking 3318810025"
        assertEquals(PackageCarrier.DHL, PackageCodes.recognize(text, reading(text, "3318810025", "UPS")).first().carrier)
    }

    @Test fun negativesThatHurt() {
        val texts = listOf(
            "Call me at +34 612 345 678 or 612345678",
            "My number is (415) 555-0132, order #1123456789",
            "IBAN ES91 2100 0418 4502 0005 1332",
            "Card 4111 1111 1111 1111 exp 12/29",
            "See you 2026-12-18 at 10:30",
            "Pedido 4024007198964",
            "Tracking order 1234567890123456",
        )
        for (text in texts) assertEquals(emptyList<String>(), keys(text), text)
    }

    @Test fun linksKeepTheirCodes() {
        val text = "https://www.ups.com/track?tracknum=1Z999AA10123456784"
        expect(PackageCodes.recognize(text, excluded = listOf(TextPlace(0, text.length))).isEmpty())
    }

    @Test fun trackingURLsAreTheCarriersOwn() {
        assertEquals("https://www.ups.com/track?tracknum=1Z999AA10123456784", PackageCarrier.UPS.trackingUrl("1Z999AA10123456784"))
        assertNull(PackageCarrier.ESTAFETA.trackingUrl("ABC"))
        assertEquals("https://www.estafeta.com/rastrear-envio", PackageCarrier.ESTAFETA.trackingPage)
        assertNull(PackageCarrier.UPS.trackingUrl("1Z&x=1"), "only letters and digits go into an address")
        for (id in listOf("ups", "usps", "fedex", "dhl", "amazon", "correos", "canadaPost", "post(GB)", "post(DE)", "post(FR)")) {
            val url = need(PackageCarrier(id).trackingUrl("AB123"))
            expect(url.startsWith("https://"), id)
            expect("apple" !in url, id)
        }
    }

    @Test fun indexableTakesWeakFormsWithACue() {
        assertEquals(listOf("986578788855"), PackageCodes.indexable("Tracking: 986578788855").map { it.key })
        expect(PackageCodes.indexable("Order 986578788855").isEmpty())
        assertEquals(listOf("1Z999AA10123456784"), PackageCodes.indexable("1Z999AA10123456784").map { it.key })
    }

    @Test fun prefilterSkipsShortTexts() {
        expect(!PackageCodes.mightContain("hello 12345"))
        expect(PackageCodes.mightContain("RB123456785US"))
    }

    @Test fun shortened() {
        assertEquals("1Z99…6784", PackageCode.shortened("1Z999AA10123456784"))
        assertEquals("RB12…85US", PackageCode.shortened("RB123456785US"))
        assertEquals("TBA12345", PackageCode.shortened("TBA12345"))
    }

    // A message that is only a code

    @Test fun aMessageThatIsOnlyACodeIsTheCode() {
        for (text in listOf("1Z999AA10123456784", "  1Z999AA10123456784\n", "\n1z 999 aa1 01 2345 6784 ", "RR123456785GB")) {
            val codes = PackageCodes.recognize(text)
            assertEquals(1, codes.size, text)
            assertEquals(codes.first(), PackageCodes.codeOnly(text, codes), text)
        }
    }

    @Test fun anyOtherWordKeepsTheTextBubble() {
        val texts = listOf(
            "Tracking: 1Z999AA10123456784", "1Z999AA10123456784 thanks", "1Z999AA10123456784.", "1Z999AA10123456784 RR123456785GB", "hello",
            // A weak code that nobody agreed on is no code, so the message stays text.
            "986578788855",
        )
        for (text in texts) assertNull(PackageCodes.codeOnly(text, PackageCodes.recognize(text)), text)
    }

    /** Codes that are not from this text: a place outside of it is no crash. */
    @Test fun aPlaceOutsideTheTextIsNoCode() {
        for (place in listOf(TextPlace(0, 19), TextPlace(-1, 3), TextPlace(3, -1), TextPlace(18, 1))) {
            val code = PackageCode(place, "x", "X", PackageCarrier.OTHER, isStrong = false)
            assertNull(PackageCodes.codeOnly("1Z999AA10123456784", listOf(code)), "$place")
        }
    }

    // A code added by hand

    @Test fun typedStrongCodesKeepTheirCarrier() {
        val cases = listOf(
            Triple("1Z999AA10123456784", PackageCarrier.UPS, "1Z999AA10123456784"),
            Triple(" 1z 999 aa1 01 2345 6784 ", PackageCarrier.UPS, "1Z999AA10123456784"),
            Triple("9400 1112 0108 0805 4830 16", PackageCarrier.USPS, "9400111201080805483016"),
            Triple("rr123456785gb", PackageCarrier.post("GB"), "RR123456785GB"),
            Triple("Your UPS package 1Z5R89390357567127 is on its way", PackageCarrier.UPS, "1Z5R89390357567127"),
        )
        for ((input, carrier, key) in cases) {
            val code = PackageCodes.typed(input)
            assertEquals(key, code?.key, input)
            assertEquals(carrier, code?.carrier, input)
        }
    }

    @Test fun typedWeakCodesNeedNoAppleWhenTheyAreAllThatWasEntered() {
        assertEquals(PackageCarrier.FEDEX, PackageCodes.typed("986578788855")?.carrier)
        assertEquals(PackageCarrier.FEDEX, PackageCodes.typed("9865 7878 8855")?.carrier, "typed in groups")
        assertEquals("986578788855", PackageCodes.typed("9865 7878 8855")?.key)
        assertEquals(PackageCarrier.DHL, PackageCodes.typed("3318810025")?.carrier)
        assertEquals(PackageCarrier.FEDEX, PackageCodes.typed("Tracking: 986578788855")?.carrier, "a cue word beside it")
    }

    @Test fun typedUnknownCodesAreSavedWithNoCarrier() {
        val cases = listOf(
            "C11031500001879" to "C11031500001879", "LP00123456789012" to "LP00123456789012", "1LS7 2345 6789 0123" to "1LS7234567890123",
            "986578788856" to "986578788856",
        )
        for ((input, key) in cases) {
            val code = PackageCodes.typed(input)
            assertEquals(PackageCarrier.OTHER, code?.carrier, input)
            assertEquals(key, code?.key, input)
        }
        assertNull(PackageCarrier.OTHER.trackingUrl("C11031500001879"))
        assertNull(PackageCarrier.OTHER.trackingPage)
        expect(!PackageCarrier.OTHER.isKnown)
    }

    @Test fun typedWordsAreNoCode() {
        val inputs = listOf(
            "", "   ", "hello", "Call me 986578788855", "ABCDEFGHIJK", "12345", "1Z99", "see https://example.com/123456789",
            "Pedido: 4024 0071 9896 4 llega mañana", "Please call 123456789012", "Please call 9865 7878 8855", "1".repeat(41),
        )
        for (input in inputs) assertNull(PackageCodes.typed(input), input)
    }

    // Android's own

    /** What a person bought and where it goes is private, also in a log. */
    @Test fun aCodeIsNeverInItsDescription() {
        val code = need(PackageCodes.typed("1Z999AA10123456784"))
        val shown = "$code ${PackageReading(TextPlace(0, 18), "UPS", "1Z999AA10123456784")} ${listOf(code)}"
        expect("999" !in shown && "6784" !in shown, shown)
    }

    /** The two signs that are an "s" and a "k" when case is ignored, and letters of other scripts beside a code. */
    @Test fun signsThatOnlyLookLikeLetters() {
        assertEquals(listOf("EE123456785ES"), keys("ee123456785e\u017F"))
        assertEquals(emptyList<String>(), keys("\u212A1Z999AA10123456784"))
        assertEquals(emptyList<String>(), keys("1Z999AA10123456784\u017F"))
        assertEquals(listOf("1Z999AA10123456784"), keys("\u04161Z999AA10123456784\u65E5"))
        assertEquals(emptyList<String>(), keys("\u0661Z999AA10123456784 123456789"))
        assertNull(PackageCodes.typed("\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668\u0669"))
    }

    /** A page or a message can hold anything: the rules answer for it, and every code is where they say. */
    @Test fun anyTextIsReadWithoutHarm() {
        val pieces = listOf(
            "1Z", "1z 999 aa1 01 2345 6784", "9", "94001112", "TBA", "PQ", "RB", "US", "986578788855", " ", "-", "\u00A0", "\n", "tracking", "\u0301",
            "\uD83D", "\uDE00", "\u0663", "\u017F", "\u212A", "\u00DF", "\uFB01", "é", "0", "1234567890", "\u0000", "日", "A", "\u200D", "ESTAFETA8055241380",
        )
        val random = java.util.Random(7)
        repeat(20_000) {
            val text = (0..random.nextInt(12)).joinToString("") { pieces[random.nextInt(pieces.size)] }
            for (code in PackageCodes.recognize(text) + PackageCodes.indexable(text)) {
                assertEquals(code.written, text.substring(code.place.at, code.place.end))
                assertEquals(code.key, PackageCodes.key(code.written))
            }
            val typed = PackageCodes.typed(text)
            if (typed != null) expect(typed.key.isNotEmpty() && typed.written in text)
            PackageCodes.needsAgreement(text)
            PackagePages.code("https://www.ups.com/track?tracknum=$text")
        }
    }

    /** The most a pasted message can be stays quick: no pattern looks at it again and again. */
    @Test fun aLongTextIsReadInOneGo() {
        for (piece in listOf("1Z ", "9-", "A1", "1 ", "RB1")) {
            val text = piece.repeat(200_000 / piece.length)
            val start = System.nanoTime()
            PackageCodes.recognize(text)
            expect(System.nanoTime() - start < 5_000_000_000, piece)
        }
    }
}
