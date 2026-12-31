package com.plainbrowser.engine.webwebview

import android.webkit.WebViewClient
import com.plainbrowser.core.browsercore.LoadFailure
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The iPhone's table (LoadFailureTests.swift), with the engine's names for the same errors. The names and their numbers: net_error_list.h of Chromium 149. */
class WebViewFailuresTests {
    private fun of(name: String, code: Int = WebViewClient.ERROR_UNKNOWN) = loadFailure(code, "net::ERR_$name") { throw AssertionError("nothing to ask about $name") }

    @Test fun eachNameHasItsCase() {
        val cases = mapOf(
            LoadFailure.Offline to "INTERNET_DISCONNECTED NETWORK_IO_SUSPENDED NETWORK_ACCESS_DENIED",
            LoadFailure.Refused to "CONNECTION_REFUSED",
            LoadFailure.NotAnswering to "CONNECTION_FAILED ADDRESS_UNREACHABLE CONNECTION_RESET CONNECTION_CLOSED CONNECTION_ABORTED EMPTY_RESPONSE SOCKET_NOT_CONNECTED TUNNEL_CONNECTION_FAILED PROXY_CONNECTION_FAILED",
            LoadFailure.TimedOut to "TIMED_OUT CONNECTION_TIMED_OUT",
            LoadFailure.NotPrivate to "SSL_PROTOCOL_ERROR SSL_VERSION_OR_CIPHER_MISMATCH SSL_CLIENT_AUTH_CERT_NEEDED BAD_SSL_CLIENT_AUTH_CERT CERT_DATE_INVALID CERT_AUTHORITY_INVALID " +
                "CERTIFICATE_TRANSPARENCY_REQUIRED ECH_NOT_NEGOTIATED QUIC_CERT_ROOT_NOT_KNOWN TLS13_DOWNGRADE_DETECTED",
            LoadFailure.BadAddress to "INVALID_URL UNKNOWN_URL_SCHEME DISALLOWED_URL_SCHEME ADDRESS_INVALID",
            LoadFailure.RedirectLoop to "TOO_MANY_REDIRECTS INVALID_REDIRECT",
            LoadFailure.BadResponse to "INVALID_RESPONSE INVALID_HTTP_RESPONSE INVALID_CHUNKED_ENCODING INCOMPLETE_CHUNKED_ENCODING CONTENT_LENGTH_MISMATCH CONTENT_DECODING_FAILED HTTP_RESPONSE_CODE_FAILURE " +
                "RESPONSE_HEADERS_TOO_BIG RESPONSE_HEADERS_MULTIPLE_LOCATION HTTP2_PROTOCOL_ERROR QUIC_PROTOCOL_ERROR",
            LoadFailure.BlockedPort to "UNSAFE_PORT",
            LoadFailure.LocalNetwork to "LOCAL_NETWORK_PERMISSION_MISSING",
            LoadFailure.Restricted to "BLOCKED_BY_ADMINISTRATOR",
            // Plain's own block says so itself, and never by an error of the engine.
            LoadFailure.Other to "FAILED ABORTED BLOCKED_BY_CLIENT BLOCKED_BY_RESPONSE OUT_OF_MEMORY",
        )
        for ((failure, names) in cases) for (name in names.split(' ')) assertEquals(failure, of(name), name)
        // A description is a text for people: it may come in other words.
        assertEquals(LoadFailure.NotFound, loadFailure(WebViewClient.ERROR_UNKNOWN, "Could not load: net::ERR_NAME_NOT_RESOLVED.") { true })
    }

    /** The name is the finer one: WebView has one code for a connection that was refused and for a page that an administrator blocks. */
    @Test fun theNameComesBeforeTheCode() {
        assertEquals(LoadFailure.Refused, of("CONNECTION_REFUSED", WebViewClient.ERROR_CONNECT))
        assertEquals(LoadFailure.Restricted, of("BLOCKED_BY_ADMINISTRATOR", WebViewClient.ERROR_CONNECT))
        assertEquals(LoadFailure.Offline, of("INTERNET_DISCONNECTED", WebViewClient.ERROR_HOST_LOOKUP))
    }

    @Test fun withoutANameTheCodeSays() {
        for (description in listOf(null, "", "The page is not there", "net::ERR_OF_A_LATER_ENGINE")) for ((code, failure) in mapOf(
            WebViewClient.ERROR_CONNECT to LoadFailure.Refused,
            WebViewClient.ERROR_TIMEOUT to LoadFailure.TimedOut,
            WebViewClient.ERROR_FAILED_SSL_HANDSHAKE to LoadFailure.NotPrivate,
            WebViewClient.ERROR_BAD_URL to LoadFailure.BadAddress,
            WebViewClient.ERROR_UNSUPPORTED_SCHEME to LoadFailure.BadAddress,
            WebViewClient.ERROR_REDIRECT_LOOP to LoadFailure.RedirectLoop,
            WebViewClient.ERROR_PROXY_AUTHENTICATION to LoadFailure.NotAnswering,
            WebViewClient.ERROR_UNKNOWN to LoadFailure.Other,
            WebViewClient.ERROR_TOO_MANY_REQUESTS to LoadFailure.Other,
            WebViewClient.ERROR_UNSAFE_RESOURCE to LoadFailure.Other,
            0 to LoadFailure.Other,
        )) assertEquals(failure, loadFailure(code, description) { throw AssertionError("nothing to ask about $code") }, "$code, $description")
    }

    @Test fun aLocalNameThatNobodyCouldAskFor() {
        for (host in listOf("printer.local", "a.Printer.LOCAL.")) {
            assertEquals(LoadFailure.LocalNetwork, ofALocalName(LoadFailure.NotFound, host) { false }, host)
            assertEquals(LoadFailure.NotFound, ofALocalName(LoadFailure.NotFound, host) { true }, "$host, allowed")
            for (other in LoadFailure.entries - LoadFailure.NotFound) assertEquals(other, ofALocalName(other, host) { false }, "$host, $other")
        }
        for (host in listOf("local", "printer.local.example.com", "printerlocal", "", null)) assertEquals(LoadFailure.NotFound, ofALocalName(LoadFailure.NotFound, host) { false }, "$host")
    }

    /** The iPhone says "offline" too when a name was not found on a phone without a network (`updatePageState`). */
    @Test fun aNameIsNotFoundOnlyWithANetwork() {
        val names = "NAME_NOT_RESOLVED NAME_RESOLUTION_FAILED ICANN_NAME_COLLISION DNS_TIMED_OUT DNS_SERVER_FAILURE".split(' ').map { WebViewClient.ERROR_UNKNOWN to "net::ERR_$it" }
        for ((code, description) in names + (WebViewClient.ERROR_HOST_LOOKUP to null)) {
            assertEquals(LoadFailure.NotFound, loadFailure(code, description) { true }, "$code, $description, with a network")
            assertEquals(LoadFailure.Offline, loadFailure(code, description) { false }, "$code, $description, without one")
        }
    }

    /** From Wi-Fi to mobile data the connections break off and the phone is online all the while: "You're offline." is said only where Android has no network. */
    @Test fun aNetworkThatChangedIsNoLackOfOne() {
        for ((code, description) in listOf(WebViewClient.ERROR_UNKNOWN to "net::ERR_NETWORK_CHANGED", WebViewClient.ERROR_IO to "net::ERR_NETWORK_CHANGED", WebViewClient.ERROR_IO to null, WebViewClient.ERROR_IO to "")) {
            assertEquals(LoadFailure.NotAnswering, loadFailure(code, description) { true }, "$code, $description, with a network")
            assertEquals(LoadFailure.Offline, loadFailure(code, description) { false }, "$code, $description, without one")
        }
    }
}
