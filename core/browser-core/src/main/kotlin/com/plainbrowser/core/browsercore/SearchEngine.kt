package com.plainbrowser.core.browsercore

/**
 * A search engine: the address of its results page, where `%s` stands for the query, and where its suggestions come from.
 *
 * [catalog] holds the engines Plain offers in Settings. An engine of one's own comes from [custom], which checks the template.
 */
@ConsistentCopyVisibility
data class SearchEngine internal constructor(
    /** Kept in settings. An engine of the catalog has a fixed one, every engine of one's own has [CUSTOM_ID]. */
    val id: String,
    val name: String,
    val template: String,
    val suggestionSource: SuggestionSource,
) {
    val isCustom: Boolean get() = id == CUSTOM_ID

    /** The results page for [query], encoded so that `&`, `=`, `+` and `#` stay part of it. */
    fun resultsURL(query: String): String? = WebAddress.of(template.replace(PLACEHOLDER, encodedQuery(query)))?.text

    /**
     * The query [url] searches for when it is this engine's results page: the template's host (without `www.`) and path, with a query in the
     * template's parameter. Null for any other page, so the pill shows a query on results pages only and the host everywhere else.
     */
    fun queryInResults(url: String): String? {
        val form = form ?: return null
        val page = WebAddress.of(url) ?: return null
        if (bareHost(page) != form.host || readablePath(page) != form.path) return null
        val item = page.query?.split('&')?.firstOrNull { it.substringBefore('=') == form.name } ?: return null
        if ('=' !in item) return null
        // A form's "+" is a space; an encoded plus stays a plus.
        return percentDecoded(item.substringAfter('=').replace('+', ' '))?.swiftTrimmed()?.ifEmpty { null }
    }

    /** The template's parts that a results page is known by. */
    private class Form(val host: String, val path: String, val name: String)

    private val form: Form? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val page = WebAddress.of(template.replace(PLACEHOLDER, FORM_QUERY))
        val host = page?.let(::bareHost)
        val name = page?.query?.split('&')?.firstOrNull { '=' in it && percentDecoded(it.substringAfter('=')) == FORM_QUERY }?.substringBefore('=')
        if (host.isNullOrEmpty() || name == null) null else Form(host, readablePath(page), percentDecoded(name) ?: name)
    }

    /** An empty path is the front page's. */
    private fun readablePath(page: WebAddress): String = percentDecoded(page.path).orEmpty().ifEmpty { "/" }

    private fun bareHost(page: WebAddress): String = page.host.orEmpty().swiftLowercase().removePrefix("www.")

    /** How [InlineCompletion] knows this engine's results pages. */
    internal val results: ResultsPattern? by lazy(LazyThreadSafetyMode.PUBLICATION) { ResultsPattern.of(template) }

    enum class TemplateProblem { EmptyName, MissingPlaceholder, NotAWebURL }

    class TemplateException(val problem: TemplateProblem) : IllegalArgumentException(problem.name)

    companion object {
        /** What stands for the encoded query. */
        const val PLACEHOLDER = "%s"
        /** There is only ever one engine of one's own. */
        const val CUSTOM_ID = "custom"
        private const val FORM_QUERY = "QUERY"

        /** Only RFC 3986's unreserved characters stay as they are. */
        internal fun encodedQuery(query: String): String =
            query.percentEncoded { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "-._~" }

        val google = SearchEngine("google", "Google", "https://www.google.com/search?q=%s", SuggestionSource.Google)
        val duckDuckGo = SearchEngine("duckduckgo", "DuckDuckGo", "https://duckduckgo.com/?q=%s", SuggestionSource.DuckDuckGo)
        /** Bing's own suggestions are gone, so it uses DuckDuckGo's. */
        val bing = SearchEngine("bing", "Bing", "https://www.bing.com/search?q=%s", SuggestionSource.DuckDuckGo)
        val brave = SearchEngine("brave", "Brave Search", "https://search.brave.com/search?q=%s", SuggestionSource.Brave)
        val kagi = SearchEngine("kagi", "Kagi", "https://kagi.com/search?q=%s", SuggestionSource.Kagi)
        val ecosia = SearchEngine("ecosia", "Ecosia", "https://www.ecosia.org/search?q=%s", SuggestionSource.DuckDuckGo)
        val startpage = SearchEngine("startpage", "Startpage", "https://www.startpage.com/sp/search?query=%s", SuggestionSource.Startpage)
        val yahoo = SearchEngine("yahoo", "Yahoo", "https://search.yahoo.com/search?p=%s", SuggestionSource.DuckDuckGo)
        val perplexity = SearchEngine("perplexity", "Perplexity", "https://www.perplexity.ai/search?q=%s", SuggestionSource.DuckDuckGo)
        val chatGPT = SearchEngine("chatgpt", "ChatGPT", "https://chatgpt.com/?q=%s", SuggestionSource.DuckDuckGo)

        /** The engines offered in Settings, in the order they show. */
        val catalog: List<SearchEngine> = listOf(google, duckDuckGo, bing, brave, kagi, ecosia, startpage, yahoo, perplexity, chatGPT)

        fun builtIn(id: String): SearchEngine? = catalog.firstOrNull { it.id == id }

        /**
         * An engine of one's own: an `http` or `https` address with a host and at least one `%s`, only in its path, query or fragment: the words
         * never choose the site. Its suggestions come from DuckDuckGo.
         */
        @Throws(TemplateException::class)
        fun custom(name: String, template: String): SearchEngine {
            val trimmedName = name.swiftTrimmed()
            val trimmed = template.swiftTrimmed()
            if (trimmedName.isEmpty()) throw TemplateException(TemplateProblem.EmptyName)
            if (PLACEHOLDER !in trimmed) throw TemplateException(TemplateProblem.MissingPlaceholder)
            // The address it makes is checked, not the template: "%s" is no valid encoding.
            val sample = WebAddress.of(trimmed.replace(PLACEHOLDER, "test"))
            if (sample == null || !sample.isWeb || sample.host.isNullOrEmpty() || sample.beforePath != WebAddress.of(trimmed.replace(PLACEHOLDER, "other"))?.beforePath) {
                throw TemplateException(TemplateProblem.NotAWebURL)
            }
            return SearchEngine(CUSTOM_ID, trimmedName, trimmed, SuggestionSource.DuckDuckGo)
        }

        /** The engine of an address that a person typed. Its name is the site's, so there is one thing to type, and `https://` may be left out. */
        @Throws(TemplateException::class)
        fun typed(address: String): SearchEngine {
            val trimmed = address.swiftTrimmed()
            val template = if (trimmed.isEmpty() || "://" in trimmed) trimmed else "https://$trimmed"
            val host = WebAddress.of(template.replace(PLACEHOLDER, "test"))?.host.orEmpty()
            // Without a host it is no web address, whatever else is missing.
            if (host.isEmpty()) throw TemplateException(TemplateProblem.NotAWebURL)
            return custom(if (host.startsWith("www.", ignoreCase = true)) host.drop(4) else host, template)
        }
    }
}
