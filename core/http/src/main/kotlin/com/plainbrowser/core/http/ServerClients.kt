package com.plainbrowser.core.http

import java.io.File

/**
 * Files to and from the store that Plain's server names (05, MS-057 and MS-058). The address is a permission in itself, so nothing of the account
 * goes with it. It lives as long as the account's `PlainApi`, and is closed with it.
 */
interface PlainTransfer : AutoCloseable {
    /**
     * Sends [file] with the [method], `PUT` or `POST`, and the [headers] that the server returned, and none beside them. Any status is an answer. [progress] gets the
     * fraction sent every quarter of a second, the first time after one, until the answer is there; the end itself it does not tell. It runs on a
     * background thread, and never after this has returned.
     */
    suspend fun upload(address: String, method: String, headers: List<Pair<String, String>>, file: File, progress: (Double) -> Unit = {}): AnswerHead

    /**
     * Writes the object into [file], which is safely on disk when this returns with 200. After any other status, a failure or a cancel there is no
     * such file. When the process ends in between, a part of it may stay: [file] is a place that the caller empties at the next start, and only what is
     * checked moves on from there. A byte past [limit] is never written. [progress] gets the fraction received, on
     * a thread of this client: with the first piece, then after an eighth of a second and 1 % more or after a quarter, and at the end.
     */
    suspend fun download(address: String, limit: Int, file: File, progress: (Double) -> Unit = {}): AnswerHead
}

/** The reads of Site Comments. */
enum class CommentsRoute(internal val path: String) {
    READ("/v1/comments/read"), HIDDEN("/v1/comments/hidden"), REPLIES("/v1/comments/replies"), GET("/v1/comments/get"), ONE("/v1/comments/one"),
}

/**
 * Reads of Site Comments, which carry no account, signed in or not (05, MS-437). Made at the first tap on Site Comments. The site's host goes into the
 * body, never into the address.
 */
interface CommentsReads : AutoCloseable {
    suspend fun read(route: CommentsRoute, body: ByteArray): ApiAnswer
}

/** Reports of a summary (`AIReportClient`): no account, signed in or not, and one try. */
interface Reports : AutoCloseable {
    /** The server's status; 200 alone means that it has the report. */
    suspend fun send(body: ByteArray): Int
}
