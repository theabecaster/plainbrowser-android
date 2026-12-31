package com.plainbrowser.core.browsercore

import java.io.File

// What the tests of the address rules share.

fun page(
    url: String, title: String? = null, frecency: Double? = null, favorite: Boolean = false, saved: Boolean = false, adaptive: Double? = null,
) = PageCandidate(url, title, frecency, isFavorite = favorite, isSaved = saved, adaptiveUse = adaptive)

/** The addresses of the page rows, in their order. */
fun List<AddressBarSuggestion>.pageURLs() = mapNotNull { (it as? AddressBarSuggestion.Page)?.url }

/** The lines of the public suffix list in the pinned iPhone file. A missing file fails. */
fun pinnedSuffixes(): List<String> {
    val file = File("../../contract/public-suffix/PublicSuffixRules.swift")
    check(file.exists()) { "${file.absolutePath} is not there" }
    return file.readText().substringAfter("\"\"\"\n").substringBefore("\n\"\"\"").lines()
}
