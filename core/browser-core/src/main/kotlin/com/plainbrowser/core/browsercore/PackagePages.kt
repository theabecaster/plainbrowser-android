package com.plainbrowser.core.browsercore

/**
 * A carrier's own tracking page with the code in its address: the package glyph of the address bar adds that code to Packages. It is read from
 * the address alone, never from the page. Each shape is Plain's own template ([PackageCarrier]) read backwards, or one that the carrier itself
 * redirects to or links with (sources: the iOS docs/decisions.md, "Packages from a carrier's page").
 */
object PackagePages {
    /** Where the code stands in a carrier's address. */
    private sealed interface Place {
        /** A value of the query under one of these names, in letters of any size. A list ("A,B") gives its first. */
        class Query(vararg val names: String) : Place

        /** The piece of the path after this one ("/tracking/<code>"). */
        class PathAfter(val piece: String) : Place

        /** A value of the fragment's own query ("#/search?searchFor=<code>"). */
        class FragmentQuery(val name: String) : Place

        /** The piece of the fragment's path after this one ("#/tracking-results/<code>"). */
        class FragmentPathAfter(val piece: String) : Place
    }

    /**
     * @property host the site's host: the page's own or a parent of it ("ups.com" takes "www.ups.com"), never a part of another name.
     * @property isRoute whether the pieces of a path are those of the tracking page. They are in small letters, each decoded once, and compared
     *   whole: "/trackanything" is not "/track".
     */
    private class Shape(val carrier: PackageCarrier, val host: String, val place: Place, val isRoute: (List<String>) -> Boolean)

    private fun List<String>.startsWith(vararg pieces: String) = size >= pieces.size && pieces.indices.all { sameText(this[it], pieces[it]) }

    private fun List<String>.has(piece: String) = any { sameText(it, piece) }

    /**
     * Every page of a carrier that Plain reads a code from. Estafeta, Correos de México and Correo Argentino take the code in a form only, never
     * in the address, so they have none.
     */
    private val shapes = listOf(
        // `tracknum` stays when ups.com adds `loc=` and `requester=`; the other two are names of the older WebTracking pages, which still answer.
        Shape(PackageCarrier.UPS, "ups.com", Place.Query("tracknum", "tracknums", "inquirynumber1")) { it.startsWith("track") || it.startsWith("webtracking") },
        // Also with `.action` or `_input` at its end. It lists several codes with commas.
        Shape(PackageCarrier.USPS, "tools.usps.com", Place.Query("tlabels")) {
            it.size == 2 && it.startsWith("go") && it[1].beginsWith("trackconfirmaction")
        },
        // Plain's template redirects to `/wtrk/track/?trknbr=`, the older `/apps/fedextrack/` to `/fedextrack/?tracknumbers=`.
        Shape(PackageCarrier.FEDEX, "fedex.com", Place.Query("trknbr", "tracknumbers")) {
            it.startsWith("fedextrack") || it.startsWith("wtrk", "track") || it.startsWith("apps", "fedextrack")
        },
        // Under any country and language ("/global-en/home/tracking/tracking-express.html").
        Shape(PackageCarrier.DHL, "dhl.com", Place.Query("tracking-id")) { it.has("tracking") },
        Shape(PackageCarrier.AMAZON, "track.amazon.com", Place.PathAfter("tracking")) { it.size == 2 && it.startsWith("tracking") },
        Shape(PackageCarrier.CORREOS, "correos.es", Place.Query("tracking-number")) { it.has("localizador") },
        // The code is in the fragment, which the page's own script reads. The same for Royal Mail.
        Shape(PackageCarrier.CANADA_POST, "canadapost-postescanada.ca", Place.FragmentQuery("searchfor")) { it.startsWith("track-reperage") },
        Shape(PackageCarrier.post("GB"), "royalmail.com", Place.FragmentPathAfter("tracking-results")) { it.startsWith("track-your-item") },
        Shape(PackageCarrier.post("DE"), "dhl.de", Place.Query("piececode")) { it.isNotEmpty() && sameText(it.last(), "verfolgen.html") },
        Shape(PackageCarrier.post("FR"), "laposte.fr", Place.Query("code")) {
            it.startsWith("outils", "suivre-vos-envois") || it.startsWith("outils", "track-a-parcel")
        },
    )

    /**
     * The code that the page at [url] tracks, as that carrier's. Null for anything else: the carrier's front page, its tracking page with no code,
     * another site, a value that is no code.
     */
    fun code(url: String?): PackageCode? {
        val page = url?.let(WebAddress::of) ?: return null
        val host = page.host?.swiftLowercase().orEmpty()
        if (!page.hasScheme("https") || host.isEmpty()) return null
        val route = pieces(page.path).map { it.swiftLowercase() }
        return shapes.firstNotNullOfOrNull { shape ->
            if (host != shape.host && !host.endsWith("." + shape.host) || !shape.isRoute(route)) return@firstNotNullOfOrNull null
            value(page, shape.place)?.let { accepted(it, shape.carrier) }
        }
    }

    /**
     * The value at [place], the first when the carrier lists several. Every piece is cut out of the address as it is written and then decoded
     * once: an encoded "/", "&" or "#" inside a value never makes a piece of its own.
     */
    private fun value(page: WebAddress, place: Place): String? {
        val value = when (place) {
            is Place.Query -> item(page.query, place.names)
            is Place.PathAfter -> after(place.piece, pieces(page.path))
            is Place.FragmentQuery -> item(page.fragment?.let(WebAddress::of)?.query, arrayOf(place.name))
            is Place.FragmentPathAfter -> page.fragment?.let { after(place.piece, pieces(it.substringBefore('?'))) }
        } ?: return null
        return (value.splitAt { it == "," }.firstOrNull() ?: value).swiftTrimmed()
    }

    /** The first value that is not empty under one of [names], decoded once. */
    private fun item(query: String?, names: Array<out String>): String? {
        val encoded = query?.split('&')?.firstNotNullOfOrNull { item ->
            item.substringAfter('=', "").takeIf { it.isNotEmpty() && item.substringBefore('=').lowercase() in names }
        }
        return encoded?.let(::percentDecoded)
    }

    /** The pieces of a path between its slashes, each decoded once. */
    private fun pieces(path: String): List<String> = path.split('/').filter { it.isNotEmpty() }.mapNotNull(::percentDecoded)

    private fun after(piece: String, pieces: List<String>): String? {
        val at = pieces.indexOfFirst { sameText(it.swiftLowercase(), piece) }
        return if (at < 0) null else pieces.getOrNull(at + 1)
    }

    /**
     * [value] as a code of [carrier]: one that Add Package would take ([PackageCodes.typed]), and nothing else around it. The page is the
     * carrier's, so the carrier is the page's whatever form the code has: a Chinese post's code on a page of USPS is for USPS to track.
     */
    private fun accepted(value: String, carrier: PackageCarrier): PackageCode? {
        if (value.isEmpty() || value.length > FixedChoices.packagePageValueLimit) return null
        val typed = PackageCodes.typed(value) ?: return null
        val key = PackageCodes.key(value)
        if (typed.key != key || !key.all(::isAsciiLetterOrDigit)) return null
        return PackageCode(TextPlace(0, key.length), key, key, carrier, typed.isStrong)
    }
}
