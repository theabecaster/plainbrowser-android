package com.plainbrowser.core.browsercore

import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The report of the page's script, which a page can make say anything. Android's own: the iPhone's suites test this through a web view. */
class AutoFillFieldTests {
    private val whole = mapOf(
        "tag" to "INPUT", "type" to "TEL", "ac" to "shipping tel", "name" to "phone", "id" to "p1", "label" to "Phone", "ph" to "555", "aria" to "Your phone",
        "max" to 20, "opts" to listOf("a", "b"), "optCount" to 7, "vis" to true, "edit" to true, "empty" to false, "val" to "5550100",
    )

    @Test fun aReportIsRead() {
        val expected = AutoFillField(
            index = 4, tag = "input", type = "tel", autocomplete = "shipping tel", name = "phone", id = "p1", label = "Phone", placeholder = "555", ariaLabel = "Your phone",
            maxLength = 20, options = listOf("a", "b"), optionCount = 7, isVisible = true, isEditable = true, isEmpty = false, value = "5550100",
        )
        assertEquals(expected, AutoFillField.of(whole, 4))
    }

    /** A field that doesn't say that a person can see and edit it gets nothing. */
    @Test fun aFieldThatSaysNothingIsNotSeen() {
        val field = need(AutoFillField.of(mapOf("tag" to "input"), 0))
        assertEquals(listOf<Any?>("text", false, false, true, null, null), with(field) { listOf(type, isVisible, isEditable, isEmpty, value, maxLength) })
    }

    @Test fun whatIsNoField() {
        for (tag in listOf(null, "", "div", "button", 3, listOf("input"))) assertNull(AutoFillField.of(mapOf("tag" to tag), 0), "$tag")
        assertNull(AutoFillField.of(emptyMap(), 0))
    }

    @Test fun everyTextIsCut() {
        val long = "x".repeat(100_000)
        val report = whole + listOf("ac", "name", "id", "label", "ph", "aria", "val").associateWith { long } + mapOf("opts" to List(5_000) { long })
        val field = need(AutoFillField.of(report, 0))
        val limit = FixedChoices.autoFillTextLimit
        for (text in with(field) { listOf(autocomplete, name, id, label, placeholder, ariaLabel, need(value)) + options }) assertEquals(limit, text.length)
        assertEquals(FixedChoices.autoFillOptionsRead, field.options.size)
    }

    @Test fun aLengthThatIsNone() {
        for (max in listOf(0, -1, 1000, 2.5, Double.NaN, Double.POSITIVE_INFINITY, 1e300, "7", null)) assertNull(need(AutoFillField.of(whole + ("max" to max), 0)).maxLength, "$max")
        assertEquals(999, need(AutoFillField.of(whole + ("max" to 999.0), 0)).maxLength)
    }

    /** Any types under any key, and forms of any fields: an answer, never an exception, and nothing for a field out of sight. */
    @Test fun anythingAtAll() {
        val random = Random(20_261_227)
        val words = listOf("input", "select", "textarea", "text", "cc-number", "cc-exp", "name", "Security code", "MM/YY", "4242 4242 4242 4242", "\uD83D", "\u0000", "e\u0301", "\u0661\u0662", "")
        fun any(): Any? = when (random.nextInt(8)) {
            0 -> null
            1 -> random.nextInt()
            2 -> random.nextDouble() * 40
            3 -> random.nextBoolean()
            4 -> List(random.nextInt(4)) { if (random.nextInt(9) == 0) 3 else words.random(random) }
            else -> List(1 + random.nextInt(3)) { words.random(random) }.joinToString(" ")
        }
        val card = PaymentCard("4242424242424242", 3, 2029, "Ada Lovelace")
        val address = AutoFillAddress("Ada", "Lovelace", line1 = "1 Loop", city = "London", postalCode = "94016")
        var filled = 0
        repeat(4_000) {
            val fields = (0 until random.nextInt(1, 9)).mapNotNull { index ->
                val report = whole.keys.associateWith { any() } + if (random.nextInt(4) > 0) mapOf("tag" to words[random.nextInt(3)], "vis" to true, "edit" to true) else emptyMap()
                AutoFillField.of(report, index)
            }
            val form = AutoFillForm(fields)
            form.captures()
            for (field in fields) for (source in listOf(AutoFillSource.Card(card), AutoFillSource.Address(address))) {
                for (fill in AutoFillPlan.instructions(source, form, field.index, englishWords)) {
                    filled++
                    val target = need(fields.firstOrNull { it.index == fill.field })
                    expect(target.isVisible && target.isEditable && form.matches[fill.field]?.kind != AutoFillKind.CardCode)
                    expect(target.tag == "select" || target.maxLength.let { max -> max == null || fill.values.single().characterCount() <= max })
                }
            }
        }
        expect(filled > 1_000, "$filled")
    }
}
