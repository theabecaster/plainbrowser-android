package com.plainbrowser.core.messagescore

import java.lang.reflect.Modifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Every value the protocol fixes is the iPhone's, by its name (`rules.json`), and Kotlin has no other. */
class MessagesRulesTests {
    @Test fun everyConstantIsTheIPhones() = vectors("rules.json") { file ->
        val theirs = file.row("rules").let { rules -> rules.names().associateWith { rules.number(it).toString() } }
        val ours = MessagesRules::class.java.declaredFields
            .filter { Modifier.isStatic(it.modifiers) && it.type.isPrimitive }
            .associate { it.isAccessible = true; it.name to it.get(null).toString() }
        assertEquals(theirs.toSortedMap(), ours.toSortedMap())
        assertEquals(file.numbers("padding_buckets").map { it.toInt() }, MessagesRules.paddingBuckets)
    }
}
