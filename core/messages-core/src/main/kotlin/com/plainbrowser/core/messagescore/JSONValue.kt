package com.plainbrowser.core.messagescore

/**
 * A JSON value read by [StrictJSON]. The members of an object keep their order. None of these prints what it holds, since most of them are
 * parts of a message.
 */
sealed class JSONValue {
    /** Final, so that no data class below makes one of its own. */
    final override fun toString(): String = javaClass.simpleName

    data class Member(val name: String, val value: JSONValue) { override fun toString(): String = javaClass.simpleName }
    class Object(members: List<Member>) : JSONValue() {
        val members: List<Member> = java.util.List.copyOf(members)

        override fun equals(other: Any?) = other is Object && members == other.members
        override fun hashCode() = members.hashCode()
    }
    class Array(items: List<JSONValue>) : JSONValue() {
        val items: List<JSONValue> = java.util.List.copyOf(items)

        override fun equals(other: Any?) = other is Array && items == other.items
        override fun hashCode() = items.hashCode()
    }
    data class Text(val text: String) : JSONValue()

    /** A whole number of 0 to 2^53 - 1, the only numbers of the protocol. */
    data class Whole(val number: ULong) : JSONValue()

    /** Any other number, as its text: with a sign, a point or an exponent, or too large. Only `relevance-score` of a push may be one. */
    data class OtherNumber(val text: String) : JSONValue()
    data class Bool(val on: Boolean) : JSONValue()
    data object Null : JSONValue()

    /** The member with exactly this name: "é" spelled in two ways is two names. */
    fun member(name: String): JSONValue? = (this as? Object)?.members?.firstOrNull { it.name == name }?.value

    /** Whether there is an [OtherNumber] anywhere in it. Bodies and snapshots with one are refused, also in a member that nobody knows. */
    val hasOtherNumber: Boolean
        get() = when (this) {
            is Object -> members.any { it.value.hasOtherNumber }
            is Array -> items.any { it.hasOtherNumber }
            else -> this is OtherNumber
        }

    /** The same with the members of every object in the order of their names, which is how the wire is written. */
    fun sorted(): JSONValue = when (this) {
        is Object -> Object(members.map { Member(it.name, it.value.sorted()) }.sortedBy { it.name })
        is Array -> Array(items.map { it.sorted() })
        else -> this
    }

    /** Compact JSON, members in the order held. [StrictJSON] reads the same value back; what it would refuse in a text, a noncharacter, is left out. */
    fun serialized(): ByteArray = StringBuilder().also { write(it) }.toString().utf8()

    private fun write(out: StringBuilder) {
        when (this) {
            is Object -> {
                out.append('{')
                members.forEachIndexed { index, member ->
                    if (index > 0) out.append(',')
                    quote(member.name, out)
                    out.append(':')
                    member.value.write(out)
                }
                out.append('}')
            }
            is Array -> {
                out.append('[')
                items.forEachIndexed { index, item ->
                    if (index > 0) out.append(',')
                    item.write(out)
                }
                out.append(']')
            }
            is Text -> quote(text, out)
            is Whole -> out.append(number)
            is OtherNumber -> out.append(text)
            is Bool -> out.append(on)
            Null -> out.append("null")
        }
    }

    private fun quote(text: String, out: StringBuilder) {
        out.append('"')
        for (c in MessageText.written(text)) when {
            c == '"' || c == '\\' -> out.append('\\').append(c)
            c == '\n' -> out.append("\\n")
            c < ' ' -> out.append("\\u00").append(Hex.encode(byteArrayOf(c.code.toByte())))
            else -> out.append(c)
        }
        out.append('"')
    }
}

/**
 * Typed reads of an object's members, for bodies, snapshots and the wire. A member that is missing or of another kind throws
 * [MemberException], never a default. Members that nobody asks for are ignored.
 */
class JSONObjectReader(private val value: JSONValue) {
    init { if (value !is JSONValue.Object) throw MemberException("") }

    override fun toString() = "JSONObjectReader"

    /** The member as it is, null when it is not there. */
    fun member(name: String): JSONValue? = value.member(name)
    fun has(name: String): Boolean = value.member(name) != null
    fun string(name: String): String = read(name) { (it as? JSONValue.Text)?.text }
    fun int(name: String): ULong = read(name) { (it as? JSONValue.Whole)?.number }
    fun bool(name: String): Boolean = read(name) { (it as? JSONValue.Bool)?.on }
    fun id(name: String): ID16 = read(name, ::idOf)
    fun data(name: String): ByteArray = Base64URL.decode(string(name)) ?: throw MemberException(name)
    fun bytes32(name: String): Bytes32 = Bytes32.of(data(name)) ?: throw MemberException(name)
    fun array(name: String): List<JSONValue> = read(name) { (it as? JSONValue.Array)?.items }
    fun ids(name: String): List<ID16> = array(name).map { idOf(it) ?: throw MemberException(name) }
    fun obj(name: String): JSONObjectReader = read(name) { if (it is JSONValue.Object) JSONObjectReader(it) else null }

    /** Null when the member is not there. One of the wrong kind still throws, and so does a JSON `null`, unless [nullIsAbsent]. */
    fun <T : Any> optional(name: String, nullIsAbsent: Boolean = false, read: (String) -> T): T? {
        val found = value.member(name) ?: return null
        return if (nullIsAbsent && found == JSONValue.Null) null else read(name)
    }

    /** A member that the wire always sends, with `null` for nothing. One that is missing throws. */
    fun <T : Any> nullable(name: String, read: (String) -> T): T? =
        if (has(name)) optional(name, nullIsAbsent = true, read) else throw MemberException(name)

    private fun idOf(value: JSONValue): ID16? = (value as? JSONValue.Text)?.let { ID16.parse(it.text) }

    private inline fun <T : Any> read(name: String, convert: (JSONValue) -> T?): T =
        value.member(name)?.let(convert) ?: throw MemberException(name)
}
