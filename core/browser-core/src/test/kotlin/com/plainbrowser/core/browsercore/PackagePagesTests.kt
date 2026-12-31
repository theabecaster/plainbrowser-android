package com.plainbrowser.core.browsercore

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * A carrier's tracking page with the code in its address (Swift: `PackagePagesTests`): every shape of each carrier, Plain's own templates read
 * back, and the pages that are none (front pages, the tracking page with no code, other pages of the site, hosts that look like it, values that
 * are no code).
 */
class PackagePagesTests {
    private fun found(address: String): PackageCode? = PackagePages.code(address)

    @Test fun eachCarriersTrackingPage() {
        val cases = listOf(
            Triple("https://www.ups.com/track?tracknum=1Z999AA10123456784", "1Z999AA10123456784", PackageCarrier.UPS),
            Triple("https://www.ups.com/track?loc=en_US&tracknum=1Z5R89390357567127&requester=ST/trackdetails", "1Z5R89390357567127", PackageCarrier.UPS),
            Triple("https://www.ups.com/WebTracking/track?track=yes&trackNums=1Z999AA10123456784", "1Z999AA10123456784", PackageCarrier.UPS),
            Triple("https://wwwapps.ups.com/WebTracking/processInputRequest?InquiryNumber1=1Z999AA10123456784", "1Z999AA10123456784", PackageCarrier.UPS),
            Triple("https://tools.usps.com/go/TrackConfirmAction?tLabels=9400111201080805483016", "9400111201080805483016", PackageCarrier.USPS),
            Triple("https://tools.usps.com/go/TrackConfirmAction.action?tLabels=9205590164917312751089", "9205590164917312751089", PackageCarrier.USPS),
            Triple(
                "https://tools.usps.com/go/TrackConfirmAction?tLabels=9400111201080805483016%2C9205590164917312751089",
                "9400111201080805483016", PackageCarrier.USPS,
            ),
            Triple("https://www.fedex.com/fedextrack/?trknbr=449044304137821", "449044304137821", PackageCarrier.FEDEX),
            Triple("https://www.fedex.com/wtrk/track/?trknbr=449044304137821", "449044304137821", PackageCarrier.FEDEX),
            Triple("https://www.fedex.com/apps/fedextrack/?tracknumbers=449044304137821", "449044304137821", PackageCarrier.FEDEX),
            Triple("https://www.dhl.com/global-en/home/tracking/tracking-express.html?submit=1&tracking-id=1234567891", "1234567891", PackageCarrier.DHL),
            Triple("https://www.dhl.com/us-en/home/tracking/tracking-parcel.html?submit=1&tracking-id=JJD0099999999", "JJD0099999999", PackageCarrier.DHL),
            Triple("https://track.amazon.com/tracking/TBA123456789012", "TBA123456789012", PackageCarrier.AMAZON),
            Triple(
                "https://www.correos.es/es/es/herramientas/localizador/envios/detalle?tracking-number=PQ4F6P0703673180128001A",
                "PQ4F6P0703673180128001A", PackageCarrier.CORREOS,
            ),
            Triple(
                "https://www.canadapost-postescanada.ca/track-reperage/en#/search?searchFor=7023210039414604", "7023210039414604",
                PackageCarrier.CANADA_POST,
            ),
            Triple("https://www.royalmail.com/track-your-item#/tracking-results/RR123456785GB", "RR123456785GB", PackageCarrier.post("GB")),
            Triple(
                "https://www.dhl.de/de/privatkunden/pakete-empfangen/verfolgen.html?piececode=00340434161094042557",
                "00340434161094042557", PackageCarrier.post("DE"),
            ),
            Triple("https://www.laposte.fr/outils/suivre-vos-envois?code=6A12345678901", "6A12345678901", PackageCarrier.post("FR")),
            Triple("https://www.laposte.fr/outils/track-a-parcel?code=6A12345678901", "6A12345678901", PackageCarrier.post("FR")),
        )
        for ((address, key, carrier) in cases) {
            val code = found(address)
            assertEquals(key, code?.key, address)
            assertEquals(carrier, code?.carrier, address)
        }
    }

    /** Plain's own template for every carrier that has one reads back to the same code: a page that Track opened shows its glyph filled. */
    @Test fun plainsOwnTemplatesReadBack() {
        val codes = listOf(
            PackageCarrier.UPS to "1Z999AA10123456784", PackageCarrier.USPS to "9400111201080805483016", PackageCarrier.FEDEX to "449044304137821",
            PackageCarrier.DHL to "1234567891", PackageCarrier.AMAZON to "TBA123456789012", PackageCarrier.CORREOS to "PQ4F6P0703673180128001A",
            PackageCarrier.CANADA_POST to "7023210039414604", PackageCarrier.post("GB") to "RR123456785GB",
            PackageCarrier.post("DE") to "00340434161094042557", PackageCarrier.post("FR") to "6A12345678901",
        )
        for ((carrier, key) in codes) {
            val code = PackagePages.code(need(carrier.trackingUrl(key)))
            assertEquals(key, code?.key, carrier.id)
            assertEquals(carrier, code?.carrier, carrier.id)
        }
    }

    /** A USPS page that tracks another post's code saves it as USPS's, whose page tracks it. */
    @Test fun theCarrierIsThePages() {
        assertEquals(PackageCarrier.USPS, found("https://tools.usps.com/go/TrackConfirmAction?tLabels=LX123456785CN")?.carrier)
        assertEquals(PackageCarrier.FEDEX, found("https://www.fedex.com/fedextrack/?trknbr=123456789012")?.carrier)
    }

    @Test fun spacesAndCaseInTheValueKeepOneKey() {
        assertEquals("1Z999AA10123456784", found("https://www.ups.com/track?tracknum=1z%20999%20aa1%2001%202345%206784")?.key)
        assertEquals("1Z999AA10123456784", found("https://www.ups.com/track?TRACKNUM=1Z999AA10123456784")?.key)
    }

    private fun expectNone(vararg addresses: String) {
        for (address in addresses) assertNull(found(address), address)
    }

    @Test fun homeAndOtherPagesHaveNone() = expectNone(
        "https://www.ups.com/",
        "https://www.ups.com/us/en/Home.page",
        "https://www.ups.com/track",
        "https://www.ups.com/track?loc=en_US",
        "https://www.ups.com/ship?tracknum=1Z999AA10123456784",
        "https://tools.usps.com/go/TrackConfirmAction",
        "https://www.usps.com/",
        "https://www.fedex.com/en-us/home.html",
        "https://www.fedex.com/fedextrack/",
        "https://www.dhl.com/global-en/home.html",
        "https://www.dhl.com/global-en/home/tracking.html",
        "https://track.amazon.com/",
        "https://track.amazon.com/tracking/",
        "https://www.amazon.com/gp/your-account/order-history",
        "https://www.correos.es/es/es/herramientas/localizador/envios",
        "https://www.canadapost-postescanada.ca/track-reperage/en",
        "https://www.canadapost-postescanada.ca/track-reperage/en#/search",
        "https://www.royalmail.com/track-your-item",
        "https://www.laposte.fr/outils/suivre-vos-envois",
        "https://www.estafeta.com/rastrear-envio",
    )

    /** Whole pieces only, and an encoded "/", "&" or "#" inside a value stays inside it. */
    @Test fun routesAndValuesKeepTheirShape() = expectNone(
        "https://www.ups.com/trackanything?tracknum=1Z999AA10123456784",
        "https://www.ups.com/us/en/track?tracknum=1Z999AA10123456784",
        "https://www.dhl.com/global-en/home/careers.html?tracking-id=1234567891",
        "https://www.correos.es/es/es/empresas?tracking-number=PQ4F6P0703673180128001A",
        "https://www.dhl.de/de/privatkunden.html?piececode=00340434161094042557",
        "https://www.fedex.com/en-us/shipping.html?trknbr=449044304137821",
        "https://track.amazon.com/tracking/TBA123456789012%2Fjunk",
        "https://track.amazon.com/tracking/TBA123456789012/more",
        "https://www.canadapost-postescanada.ca/track-reperage/en#/search?other=x%26searchFor=7023210039414604",
        "https://www.ups.com/track?other=x%26tracknum=1Z999AA10123456784",
    )

    @Test fun otherSitesAndLookalikesHaveNone() {
        expectNone(
            "https://example.com/track?tracknum=1Z999AA10123456784",
            "https://notups.com/track?tracknum=1Z999AA10123456784",
            "https://ups.com.example.net/track?tracknum=1Z999AA10123456784",
            "https://www.google.com/search?q=1Z999AA10123456784",
            "https://parcelsapp.com/en/tracking/1Z999AA10123456784",
            "https://amazon.com/tracking/TBA123456789012",
            // Not https: a page that could be anyone's on the way.
            "http://www.ups.com/track?tracknum=1Z999AA10123456784",
            "file:///track?tracknum=1Z999AA10123456784",
        )
        assertNull(PackagePages.code(null))
    }

    @Test fun valuesThatAreNoCodeHaveNone() {
        for (value in listOf("hello", "12345", "Your%20package%201Z999AA10123456784", "1Z999AA10123456784%3Cscript%3E", "%20", "1".repeat(80))) {
            expectNone("https://www.ups.com/track?tracknum=$value")
        }
    }

    // Android's own

    /** The first of several values that is not empty counts, and one that can't be decoded is none. */
    @Test fun theFirstValueThatIsThereCounts() {
        assertEquals("1Z999AA10123456784", found("https://www.ups.com/track?tracknum=&trackNums=1Z999AA10123456784")?.key)
        assertEquals("1Z999AA10123456784", found("https://www.ups.com/track?tracknum=,1Z999AA10123456784,x")?.key)
        expectNone(
            "https://www.ups.com/track?tracknum=hello&trackNums=1Z999AA10123456784",
            "https://www.ups.com/track?tracknum=%FF&trackNums=1Z999AA10123456784",
            "https://www.ups.com/track?tracknum=,,",
            "https://www.royalmail.com/track-your-item#/other/RR123456785GB",
            "https://www.royalmail.com/track-your-item#/other?/tracking-results/RR123456785GB",
        )
    }
}
