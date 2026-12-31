package com.plainbrowser.core.browsercore

/** Desktop or mobile site (iOS: WebEngine/NavigationRules.swift). */
enum class ContentMode { Mobile, Desktop }

/** What a website can ask for (iOS: WebEngine/EngineProtocols.swift). */
enum class SitePermission { Camera, Microphone, Location, Motion }

/** The text under which the database keeps one of a few values, the iPhone's: `twelveHours`. */
val Enum<*>.storedText: String get() = name.replaceFirstChar(Char::lowercaseChar)

/** The value of a stored text, or null for one that no version knows. */
inline fun <reified E : Enum<E>> storedValue(text: String?): E? = enumValues<E>().firstOrNull { it.storedText == text }
