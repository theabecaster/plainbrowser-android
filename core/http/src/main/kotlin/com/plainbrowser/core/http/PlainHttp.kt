package com.plainbrowser.core.http

/** The app's HTTP clients (docs/plan/01, 2.5). `gradle/http-clients.tsv` says who may ask for which.
 *
 * Every call makes a new client with connections of its own, which costs nothing before its first request. So the owner keeps the one it made.
 */
object PlainHttp {
    /**
     * Plain's own server, for one signed-in account. Each call makes a new client with connections of its own, which costs nothing before its first
     * request. The account's session (05, MS-605) makes one, gives it to everyone who speaks for that account, and closes it when the account signs out,
     * is deleted or starts fresh: a connection that has carried one account's session must never carry the next one's. What runs without an account, a sign-in or
     * a sign-out still owed, has a client of its own and closes it.
     */
    @ApiClient fun api(server: PlainServer, name: ClientName): PlainApi = ServerApi(server, name)

    /** The files of one signed-in account. Made and closed with its [api]. */
    @TransferClient fun transfer(server: PlainServer): PlainTransfer = TransferFetches(server)

    /** What a link's card is made of. */
    @LinkPreviewClient fun linkPreview(): LinkPreviews = LinkPreviewFetches()

    /** Whether a post can be shown, and where its link leads. */
    @EmbedCheckClient fun embedCheck(): EmbedChecks = EmbedFetches()

    /** Downloads and pictures of pages, with the cookies of their tab. */
    @WebContentClient fun webContent(): WebContent = WebContentFetches()

    /** Icons of sites, without anything of the person. */
    @FaviconClient fun favicon(): Favicons = FaviconFetches()

    /** Reads of Site Comments, without an account. */
    @CommentsReadClient fun commentsRead(server: PlainServer, name: ClientName): CommentsReads = CommentsFetches(server, name)

    /** What a search engine suggests, for one profile. */
    @SuggestionsClient fun suggestions(): SuggestionLoader = SuggestionFetches()

    /** Reports of a summary, without an account. */
    @ReportsClient fun reports(server: PlainServer, name: ClientName): Reports = ReportFetches(server, name)
}
