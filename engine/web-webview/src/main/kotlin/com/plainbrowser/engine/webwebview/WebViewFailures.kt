package com.plainbrowser.engine.webwebview

import android.webkit.WebViewClient
import com.plainbrowser.core.browsercore.LoadFailure

/**
 * Why a main frame did not load, of what WebView says of it (docs/plan/02, WE-023): the iPhone's table, but that a connection the site breaks off is not called
 * "offline", since the engine tells the two apart. The name in the description comes first. The codes are coarse, and one covers a refused connection and a block by an
 * administrator.
 *
 * @param isConnected Android has a network for Plain at this moment. Asked only for what may come from a change of networks, which is no lack of one, and for a name that
 * was not found: without a network that is why, as on the iPhone
 */
internal fun loadFailure(code: Int, description: CharSequence?, isConnected: () -> Boolean): LoadFailure = description?.let(NAME::find)?.let { named(it.groupValues[1], isConnected) } ?: when (code) {
    WebViewClient.ERROR_HOST_LOOKUP -> notFound(isConnected)
    WebViewClient.ERROR_CONNECT -> LoadFailure.Refused
    WebViewClient.ERROR_IO -> brokenOff(isConnected)
    WebViewClient.ERROR_TIMEOUT -> LoadFailure.TimedOut
    WebViewClient.ERROR_FAILED_SSL_HANDSHAKE -> LoadFailure.NotPrivate
    WebViewClient.ERROR_BAD_URL, WebViewClient.ERROR_UNSUPPORTED_SCHEME -> LoadFailure.BadAddress
    WebViewClient.ERROR_REDIRECT_LOOP -> LoadFailure.RedirectLoop
    WebViewClient.ERROR_PROXY_AUTHENTICATION -> LoadFailure.NotAnswering
    else -> LoadFailure.Other
}

private fun brokenOff(isConnected: () -> Boolean) = if (isConnected()) LoadFailure.NotAnswering else LoadFailure.Offline

private fun notFound(isConnected: () -> Boolean) = if (isConnected()) LoadFailure.NotFound else LoadFailure.Offline

private val NAME = Regex("ERR_([A-Z0-9_]+)")

/** The engine's names (net_error_list.h). Null: one that says no more than the code. */
private fun named(name: String, isConnected: () -> Boolean) = when (name) {
    "NETWORK_CHANGED" -> brokenOff(isConnected)
    "INTERNET_DISCONNECTED", "NETWORK_IO_SUSPENDED", "NETWORK_ACCESS_DENIED" -> LoadFailure.Offline
    "NAME_NOT_RESOLVED", "NAME_RESOLUTION_FAILED", "ICANN_NAME_COLLISION" -> notFound(isConnected)
    "CONNECTION_REFUSED" -> LoadFailure.Refused
    "CONNECTION_FAILED", "CONNECTION_RESET", "CONNECTION_CLOSED", "CONNECTION_ABORTED", "ADDRESS_UNREACHABLE", "SOCKET_NOT_CONNECTED", "EMPTY_RESPONSE", "TUNNEL_CONNECTION_FAILED",
    "PROXY_CONNECTION_FAILED" -> LoadFailure.NotAnswering
    "TIMED_OUT", "CONNECTION_TIMED_OUT" -> LoadFailure.TimedOut
    "BAD_SSL_CLIENT_AUTH_CERT", "CERTIFICATE_TRANSPARENCY_REQUIRED", "QUIC_CERT_ROOT_NOT_KNOWN", "TLS13_DOWNGRADE_DETECTED" -> LoadFailure.NotPrivate
    "INVALID_URL", "UNKNOWN_URL_SCHEME", "DISALLOWED_URL_SCHEME", "ADDRESS_INVALID" -> LoadFailure.BadAddress
    "TOO_MANY_REDIRECTS", "INVALID_REDIRECT" -> LoadFailure.RedirectLoop
    "INVALID_RESPONSE", "INVALID_HTTP_RESPONSE", "INVALID_CHUNKED_ENCODING", "INCOMPLETE_CHUNKED_ENCODING", "CONTENT_LENGTH_MISMATCH", "HTTP_RESPONSE_CODE_FAILURE" -> LoadFailure.BadResponse
    "UNSAFE_PORT" -> LoadFailure.BlockedPort
    // Also where a name or a server led there. WebView has said so since 147, the oldest that Plain takes.
    "LOCAL_NETWORK_PERMISSION_MISSING" -> LoadFailure.LocalNetwork
    "BLOCKED_BY_ADMINISTRATOR", "BLOCKED_IN_INCOGNITO_BY_ADMINISTRATOR" -> LoadFailure.Restricted
    else -> if (name.startsWith("DNS_")) notFound(isConnected) else FAMILIES.firstOrNull { name.startsWith(it.first) }?.second
}

/** Who answers to a `.local` name is asked in the local network itself, and Android does not say that it was not allowed to. */
internal fun ofALocalName(failure: LoadFailure, host: String?, mayUseLocalNetwork: () -> Boolean): LoadFailure =
    if (failure == LoadFailure.NotFound && host.orEmpty().trimEnd('.').endsWith(".local", ignoreCase = true) && !mayUseLocalNetwork()) LoadFailure.LocalNetwork else failure

private val FAMILIES = listOf(
    "SSL_" to LoadFailure.NotPrivate, "CERT_" to LoadFailure.NotPrivate, "ECH_" to LoadFailure.NotPrivate,
    "HTTP2_" to LoadFailure.BadResponse, "QUIC_" to LoadFailure.BadResponse, "RESPONSE_HEADERS_" to LoadFailure.BadResponse, "CONTENT_DECODING_" to LoadFailure.BadResponse,
)
