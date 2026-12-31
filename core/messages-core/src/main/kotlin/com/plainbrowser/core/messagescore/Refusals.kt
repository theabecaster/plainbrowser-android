package com.plainbrowser.core.messagescore

/**
 * Something from outside was refused: bytes, JSON, a signature, a key. Every refusal of this module is one of these, so a caller catches one
 * type. A refusal names its reason and never holds what was refused: no text, no number, no key, no cause.
 */
sealed class MessagesRefusal(message: String) : Exception(message)

/** Why canonical bytes were refused (protocol 3): trailing bytes, unknown values, unsorted or doubled items, counts out of range. */
enum class CanonicalError { Truncated, TrailingBytes, BadLabel, BadEnum, BadCount, Unsorted, BadLength, BadValue }

class CanonicalException(val error: CanonicalError) : MessagesRefusal(error.name)

/** Why a JSON text was refused. [BadNumber] comes last: a text with another fault is refused for that. */
enum class JSONError { Syntax, InvalidUTF8, DuplicateMember, TooDeep, BadNumber }

class JSONException(val error: JSONError) : MessagesRefusal(error.name)

/** A member of an object is missing, or is not what it has to be. [member] is the name that the code asked for, empty when there is no object. */
class MemberException(val member: String) : MessagesRefusal("the member \"$member\"")
