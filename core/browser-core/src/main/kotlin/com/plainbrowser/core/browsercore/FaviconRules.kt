package com.plainbrowser.core.browsercore

/**
 * One icon a page offers: a `<link rel="icon">` or `<link rel="apple-touch-icon">`.
 *
 * @property isTouchIcon an opaque square made for a home screen, 180 px unless it says otherwise.
 * @property declaredSize the largest side its `sizes` names, 0 when it names none.
 */
data class FaviconCandidate(val url: String, val isTouchIcon: Boolean, val declaredSize: Long) {
    override fun toString() = "FaviconCandidate"
}

/** Which of a page's icons Plain fetches, and where it may fetch them from. */
object FaviconRules {
    /** The key icons are kept under: the page's host in small letters without a leading "www." Null for anything but a web page. */
    fun siteKey(url: String?): String? {
        val page = url?.let(WebAddress::of)?.takeIf { it.isWeb } ?: return null
        return host(page)?.withoutStart("www.")?.ifEmpty { null }
    }

    /** The host in small letters and as it stands in the address ("xn--bcher-kva.de"), an IPv6 one without its brackets. */
    private fun host(address: WebAddress): String? = address.encodedHost?.removeSurrounding("[", "]")?.swiftLowercase()

    /** The largest side named by a `sizes` attribute ("32x32", "16x16 48x48"); 0 for none or "any". */
    fun declaredSize(sizes: String): Long = sizes.swiftLowercase().splitAt { it == " " || it == "," }.maxOfOrNull { token ->
        val sides = token.splitAt { it == "x" }.mapNotNull(::swiftLong)
        if (sides.size == 2) maxOf(sides.max(), 0) else 0
    } ?: 0

    /**
     * A candidate from what the page reported, or null for one that Plain does not take: no web address, a plain-HTTP icon on an HTTPS page, or a
     * vector image.
     */
    fun candidate(href: String, isTouchIcon: Boolean, sizes: String, type: String, page: String): FaviconCandidate? {
        val url = WebAddress.of(href) ?: return null
        if (!url.hasScheme("https") && !(url.hasScheme("http") && isPlainHttp(page))) return null
        val path = url.path.swiftLowercase()
        if (type.swiftLowercase().hasPiece("svg") || path.endsWith(".svg") || path.endsWith(".svgz")) return null
        return FaviconCandidate(url.text, isTouchIcon, declaredSize(sizes))
    }

    private fun isPlainHttp(page: String) = WebAddress.of(page)?.hasScheme("http") == true

    /**
     * The icons to try, best first, ending with the site's `/favicon.ico`.
     *
     * A tab's tile shows the icon at about `FixedChoices.faviconPixelSize` pixels, so the best is the smallest icon that is at least that large: sharp,
     * and no larger a download than needed. Then the touch icon (180 px by convention), then whatever is left, largest first. At most
     * `FixedChoices.faviconAttempts` are tried.
     */
    fun ranked(candidates: List<FaviconCandidate>, page: String): List<String> {
        val (largeEnough, small) = candidates.partition { size(it) >= FixedChoices.faviconPixelSize }
        // At the same size the page's own icon comes before the one for a home screen.
        val ordered = largeEnough.sortedWith(compareBy({ size(it) }, { it.isTouchIcon })) + small.sortedByDescending(::size)
        val urls = ordered.map { it.url }.distinct()
        val fallback = fallbackUrl(page)
        val all = if (fallback == null || fallback in urls) urls else urls.take(FixedChoices.faviconAttempts - 1) + fallback
        return all.take(FixedChoices.faviconAttempts)
    }

    private fun size(candidate: FaviconCandidate) = when {
        candidate.declaredSize > 0 -> candidate.declaredSize
        candidate.isTouchIcon -> 180L
        else -> 32L
    }

    /**
     * Whether an icon may be downloaded from [url] for [page]: asked for the first address and for every redirect. The page chooses the address and the
     * download runs outside the web engine, so: web addresses only, no user or password in the address, no plain HTTP for an HTTPS page, and no host of
     * this phone or the local network unless it is the page's own (a page on the local network may show its own icon; a public page can't make Plain
     * call into one).
     *
     * A host typed in Unicode or with escapes is public only when both of its readings are: as it is typed ([typedHost]) and the host that the download
     * reaches ([reachedHost]). The web engine gives every address of a page in plain ASCII, where the two are one.
     */
    fun allows(url: String, page: String): Boolean {
        val icon = WebAddress.of(url)?.takeIf { it.isWeb && !it.hasUser } ?: return false
        val host = typedHost(url)
        if (host.isNullOrEmpty() || icon.hasScheme("http") && !isPlainHttp(page)) return false
        val isPublic = !isLocal(host) && !isLocal(reachedHost(icon).orEmpty())
        return isPublic || host == typedHost(page)
    }

    /**
     * The host in ASCII with its percent escapes read: "a.%6cocal" is "a.local". Null when no host comes of it. The `%` of an IPv6 address begins its
     * zone and stays.
     */
    private fun reachedHost(address: WebAddress): String? {
        val host = host(address) ?: return null
        if ('%' !in host || ':' in host) return host
        return address.host?.let(Idna::toAscii)?.takeIf { '%' !in it }
    }

    /**
     * The host of [url] in small letters as it was typed, its letters outside ASCII percent-encoded: "b%c3%bccher.de". [isLocal] takes what follows a
     * `%` for the zone of an address, so to it this is the local name "b".
     */
    private fun typedHost(url: String): String? {
        val address = WebAddress.of(url) ?: return null
        val typed = url.substringAfter("//").substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
        val readable = if (typed.all { it < '\u0080' }) null else address.host
        if (readable == null || readable.all { it < '\u0080' }) return host(address)
        return readable.encodeToByteArray().joinToString("") { byte -> if (byte >= 0) byte.toInt().toChar().toString() else "%" + (byte.toInt() and 0xFF).toString(16) }.swiftLowercase()
    }

    private val localEndings = listOf(".localhost", ".local", ".internal", ".lan", ".home.arpa", ".intranet", ".corp", ".home")

    /**
     * A host on this phone or the local network: names that can only be there, and loopback, private, link-local, carrier-NAT, multicast and
     * unspecified addresses, IPv4 in any spelling `inet_aton` reads (decimal, hex, octal, short forms) and IPv6 in any spelling, with IPv4-mapped ones
     * judged by the IPv4 inside. A public name that resolves to a local address is not caught here: such a request carries no cookies and its answer
     * never reaches the page, the same reach an `<img>` on the page has.
     *
     * This is a guard. Whether a page may go into the local network is Android's to say.
     */
    fun isLocal(host: String): Boolean {
        val name = host.swiftLowercase().trim('[', ']').trimEnd('.').substringBefore('%')
        if (name.isEmpty()) return true
        if (':' in name) {
            val bytes = readIPv6(name) ?: return true
            mappedIPv4(bytes)?.let { return isLocalIPv4(it) }
            val first = bytes.unsigned(0)
            // Unspecified and loopback (::, ::1) and the rest of ::/96, link-local fe80::/10, unique local fc00::/7, multicast ff00::/8.
            return (0 until 12).all { bytes[it] == 0.toByte() } || first == 0xFE && bytes.unsigned(1) and 0xC0 == 0x80 || first and 0xFE == 0xFC || first == 0xFF
        }
        readIPv4(name)?.let { return isLocalIPv4(it) }
        return '.' !in name || localEndings.any(name::endsWith)
    }

    private fun isLocalIPv4(bytes: ByteArray): Boolean {
        val second = bytes.unsigned(1)
        return when (val first = bytes.unsigned(0)) {
            0, 10, 127 -> true
            169 -> second == 254
            172 -> second in 16..31
            192 -> second == 168
            100 -> second in 64..127
            else -> first >= 224
        }
    }

    /** `/favicon.ico` at the page's origin. */
    fun fallbackUrl(page: String): String? {
        val address = WebAddress.of(page)?.takeIf { !it.encodedHost.isNullOrEmpty() } ?: return null
        return address.scheme?.let { "$it:" }.orEmpty() + "//" + address.encodedHost + address.port?.let { ":$it" }.orEmpty() + "/favicon.ico"
    }

    /** An icon with more clear pixels than this is a shape on a clear ground. A full square with its corners rounded off clears about 4%. */
    const val GLYPH_CLEAR_SHARE = 0.05

    /** A shape this much in one tone (near black, or near white) needs a tile that contrasts. */
    const val ONE_TONE_SHARE = 0.8

    /** Luminance under this is near black, over [LIGHT_LUMINANCE] near white. */
    const val DARK_LUMINANCE = 0.3
    const val LIGHT_LUMINANCE = 0.82
}

/** How an icon sits on its tile, decided from its pixels once, off the main thread. */
enum class SiteIconStyle {
    /** Opaque edge to edge (a touch icon, a photo): it is the tile. */
    Tile,

    /** A shape on a clear ground, in colors that show on a light and on a dark ground alike. */
    Glyph,

    /** A dark shape on a clear ground: lost on a dark tile, so its tile stays light at night. */
    DarkGlyph,

    /** A light shape on a clear ground: lost on a light tile, so its tile stays dark by day. */
    LightGlyph,
    ;

    companion object {
        /**
         * @param clear the share of the icon's pixels that are (nearly) transparent.
         * @param dark the share of the others that are near black, [light] that of those near white.
         */
        fun of(clear: Double, dark: Double, light: Double): SiteIconStyle = when {
            // Not `<=`: a share that is no number makes a tile too.
            !(clear > FaviconRules.GLYPH_CLEAR_SHARE) -> Tile
            dark >= FaviconRules.ONE_TONE_SHARE -> DarkGlyph
            light >= FaviconRules.ONE_TONE_SHARE -> LightGlyph
            else -> Glyph
        }
    }
}

/**
 * What sits behind a site icon in a list of tabs: nothing, as a rule. Only a one-tone mark that would vanish against the ground it is on gets a small
 * plate in the opposite tone.
 */
enum class SiteIconBacking {
    /** The icon alone, on the bar's or the list's own ground. */
    None,

    /** A light plate: a dark mark on a dark ground (dark appearance, a private list). */
    Light,

    /** A dark plate: a light mark on a light ground. */
    Dark,
    ;

    companion object {
        fun of(style: SiteIconStyle, isGroundDark: Boolean): SiteIconBacking = when (style) {
            SiteIconStyle.DarkGlyph -> if (isGroundDark) Light else None
            SiteIconStyle.LightGlyph -> if (isGroundDark) None else Dark
            SiteIconStyle.Tile, SiteIconStyle.Glyph -> None
        }
    }
}
