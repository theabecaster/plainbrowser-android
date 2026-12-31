package com.plainbrowser.core.browsercore

import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The text of an object ends up in logs, in errors and in crash reports. So `toString` of no class of this module gives a text that the object holds: not an
 * address, not a title, nothing typed. Every class is looked at, also one that is new.
 */
class NothingReadableInTextTests {
    @Test fun noClassPrintsWhatItHolds() {
        val classes = classes()
        assertTrue(classes.size > 50, "only ${classes.size} classes were found")
        val talking = classes.filter { it.printsItsOwn() }.filter { SECRET in textOf(it) }.map { it.name.removePrefix(PACKAGE) }.toSet()
        assertEquals(allowed.keys.sorted(), talking.sorted())
    }

    /** How many private tabs there are is private too, and a list of ids says it. */
    @Test fun aWindowDoesNotSayHowManyPrivateTabsItHas() {
        fun texts(count: Int) = TabWindow(id = UUID(0, 1), privateTabIDs = List(count) { UUID(0, 2) }).let { listOf("$it", "${WindowDelta(it.id, it, it)}") }
        assertEquals(texts(0), texts(3))
    }

    /** Those that print a text, and why it is nobody's secret. */
    private val allowed = mapOf(
        "AutoFillField" to "the kind of a field",
        "FixedChoices\$PlainTeamAnchor" to "a choice of Plain's",
        "JsonNumber" to "a number of the file that is being read",
        "ListenVoicePick\$Voice" to "a voice of the phone",
        "Localized" to "Plain's own words",
        "PackageCarrier" to "a carrier that Plain knows",
        "PackageCode" to "its carrier, and how long it is",
        "PillWords" to "Plain's own words",
        "SearchEngine" to "an engine that Plain knows",
        "StoreLinks" to "Plain's own addresses",
    )

    private fun Class<*>.printsItsOwn() = !isInterface && !isEnum && !Modifier.isAbstract(modifiers) && getMethod("toString").declaringClass.name.startsWith(PACKAGE)

    /** Every text in it, alone, in a list or in one of our own objects, is [SECRET]. It is made without a constructor, for a constructor may refuse the word. */
    private fun filled(type: Class<*>, depth: Int = 0): Any {
        val one = unsafe.allocateInstance(type)
        for (field in fields(type)) {
            field.isAccessible = true
            val holdsText = "java.lang.String" in field.genericType.typeName || field.type == CharSequence::class.java
            val holder = field.type
            when {
                holder.isPrimitive -> continue
                // It can be a text, and then it would be read.
                holder == Any::class.java -> field.set(one, SECRET)
                holder == String::class.java || holder == CharSequence::class.java -> field.set(one, SECRET)
                holder.isAssignableFrom(ArrayList::class.java) -> field.set(one, if (holdsText) arrayListOf(SECRET) else arrayListOf<Any>())
                holder.isAssignableFrom(LinkedHashSet::class.java) -> field.set(one, if (holdsText) linkedSetOf(SECRET) else linkedSetOf<Any>())
                holder.isAssignableFrom(LinkedHashMap::class.java) -> field.set(one, if (holdsText) linkedMapOf(SECRET to SECRET) else linkedMapOf<Any, Any>())
                holder.isEnum -> field.set(one, holder.enumConstants[0])
                depth < 3 && holder.name.startsWith(PACKAGE) && !Modifier.isAbstract(holder.modifiers) -> field.set(one, filled(holder, depth + 1))
            }
        }
        return one
    }

    /** One that cannot speak without more than this has to be allowed by name, or say less. */
    private fun textOf(type: Class<*>): String = filled(type).let { one -> try { one.toString() } catch (error: RuntimeException) { "$SECRET ${error.javaClass}" } }

    private fun fields(type: Class<*>): List<Field> =
        generateSequence(type) { it.superclass }.flatMap { it.declaredFields.toList() }.filterNot { Modifier.isStatic(it.modifiers) }.toList()

    private fun classes(): List<Class<*>> {
        val root = File(ONE.protectionDomain.codeSource.location.toURI())
        return root.walk().filter { it.extension == "class" }.map { it.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.') }
            .filter { it.startsWith(PACKAGE) }.map { Class.forName(it, false, javaClass.classLoader) }.toList()
    }

    private companion object {
        const val SECRET = "geheim"
        const val PACKAGE = "com.plainbrowser.core.browsercore."
        val ONE = TabEntry::class.java
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").also { it.isAccessible = true }.get(null) as sun.misc.Unsafe
    }
}
