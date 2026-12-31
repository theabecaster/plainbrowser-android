package com.plainbrowser.core.http

// One marker for each client of PlainHttp. The build opts a module in to the clients that gradle/http-clients.tsv gives
// it; for every other module the compiler refuses the call, however it is written. No code names a marker but PlainHttp.

private const val REFUSED = "Only the modules that gradle/http-clients.tsv names may use this client."

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class ApiClient

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class TransferClient

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class LinkPreviewClient

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class EmbedCheckClient

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class WebContentClient

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class FaviconClient

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class CommentsReadClient

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class SuggestionsClient

@RequiresOptIn(REFUSED, RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
annotation class ReportsClient
