package com.plainbrowser.core.http

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * No answer, or none that may be used. The twin of the iPhone's `URLError` as far as Plain reads it; the server's own refusals are answers with a
 * status and no failure. It carries a kind and nothing that was sent or received: the library's own messages name hosts and addresses.
 *
 * @property isLater a server had answered already, and led on to where it failed
 */
class HttpFailure(val kind: Kind, val isLater: Boolean = false) : IOException(kind.name) {
    enum class Kind {
        /** The address, or something the request carries, is not allowed for this client. Nothing was sent. */
        REFUSED,
        /** More redirects than the client follows. */
        TOO_MANY_REDIRECTS,
        /** Longer than its limit. It is told as soon as it shows: by the length the server names, or by the first byte too many. */
        TOO_LONG,
        /** Nothing moved for too long, or all of it took too long. */
        TIMED_OUT,
        /** No connection came about: no network, no such name, nobody there. */
        NOT_CONNECTED,
        /** The connection broke before the answer was whole. */
        CONNECTION_LOST,
        /** The server could not prove who it is. */
        NOT_SECURE,
        /** The client is closed: its account signed out, or its last private tab is gone. */
        CLOSED,
        /** What came is no HTTP. */
        BAD_ANSWER,
    }

    internal companion object {
        /**
         * [inBody]: the head of the answer was there already, so the server is one that speaks HTTP and whatever goes wrong now is a cut. A name with
         * several addresses fails once for each, the later ones inside the first: that one of them could not prove itself is what counts.
         */
        fun of(error: IOException, inBody: Boolean): HttpFailure {
            if (error is HttpFailure) return error
            val forged = error.suppressed.any { it is IOException && kind(it, inBody) == Kind.NOT_SECURE }
            return HttpFailure(if (forged) Kind.NOT_SECURE else kind(error, inBody))
        }

        private fun kind(error: IOException, inBody: Boolean): Kind = when (error) {
            is InterruptedIOException -> Kind.TIMED_OUT
            is UnknownServiceException -> Kind.REFUSED // plain HTTP where the client, or Android, takes none
            is UnknownHostException, is ConnectException, is NoRouteToHostException -> Kind.NOT_CONNECTED
            is SSLPeerUnverifiedException -> Kind.NOT_SECURE
            // A connection that breaks in the middle of the handshake says nothing about who the server is.
            is SSLHandshakeException -> if (generateSequence(error.cause) { it.cause }.any { it is SocketException || it is EOFException }) Kind.CONNECTION_LOST else Kind.NOT_SECURE
            is ProtocolException -> if (inBody) Kind.CONNECTION_LOST else Kind.BAD_ANSWER
            else -> Kind.CONNECTION_LOST
        }
    }
}
