package com.plainbrowser.engine.web.scripts

import com.plainbrowser.core.browsercore.PageAppearance
import com.plainbrowser.core.browsercore.PageAppearanceChoices

/** The script of page appearance with a person's choices in it, and the sites on which it begins with the page. Any thread. */
class AppearanceScript(private val bare: String) {
    init { require(NOTHING_CHOSEN in bare) { "the script has another place for the choices" } }

    /** One kind of tab with its choices. Equal choices make an equal one. */
    inner class Chosen(val choices: PageAppearanceChoices) {
        /** Runs in any document of any site, once: a second run there does nothing. */
        val source: String by lazy {
            // By their letters, as the iPhone has them.
            val sites = choices.sites.toSortedMap().entries.joinToString(",") { (site, pick) -> "[${ScriptText.literal(site)},'${pick.word}']" }
            bare.replace(NOTHING_CHOSEN, "  const DEFAULT = '${(choices.defaultAppearance ?: PageAppearance.Off).word}';\n  const SITES = new Map([$sites]);")
        }

        /** For a document that is there already: what the page itself has under the script's name, an element or a frame, does not stand for the script. */
        val late: String get() = CLEARED + source

        /**
         * The origins whose pages have it from their start, as the address rules of a WebView. Every page when there is a default that changes some. Else only the sites
         * that somebody chose: a page without a choice pays nothing at its start. Empty: no page.
         */
        val origins: Set<String> = if ((choices.defaultAppearance ?: PageAppearance.Off) != PageAppearance.Off) EVERYWHERE else buildSet {
            for ((site, pick) in choices.sites) if (pick != PageAppearance.Off && PLAIN_HOST.matches(site)) for (scheme in listOf("https://", "http://")) {
                add(scheme + site)
                if (!site.startsWith("www.")) add("${scheme}www.$site")
            }
        }

        /** Another port, or a host that no rule can name, has it as soon as its document is there. */
        fun beginsWith(origin: String) = origins === EVERYWHERE || origin in origins
    }

    companion object {
        /** As `dark-pages.js` has it when nothing is chosen. */
        private const val NOTHING_CHOSEN = "  const DEFAULT = 'off';\n  const SITES = new Map([]);"
        private const val CLEARED = "if (!Object.hasOwn(globalThis, '__plainDarkPages')) Object.defineProperty(globalThis, '__plainDarkPages', { value: undefined, writable: true, configurable: true });\n"

        /** Whether a document has the script. */
        const val IS_THERE = "Object.hasOwn(globalThis, '__plainDarkPages') && !!globalThis.__plainDarkPages"
        private val EVERYWHERE = setOf("*")
        private val PLAIN_HOST = Regex("[a-z0-9_-]+(\\.[a-z0-9_-]+)*")

        private val PageAppearance.word get() = name.lowercase()

        /** For a page that has the script: what its site gets from now on. Answers the document's token once the page has drawn it, null without the script. */
        fun choice(pick: PageAppearance, isOwn: Boolean) = """
            const engine = globalThis.__plainDarkPages;
            if (!engine) return null;
            engine.setChoice('${pick.word}', $isOwn);
            await new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done)));
            return engine.doc;
        """.trimIndent()

        /** The same for a page that nobody sees, which draws nothing. */
        fun quietChoice(pick: PageAppearance, isOwn: Boolean) = "globalThis.__plainDarkPages && globalThis.__plainDarkPages.setChoice('${pick.word}', $isOwn);"

        /** The address changed within the document. */
        const val RECHECK = "globalThis.__plainDarkPages && globalThis.__plainDarkPages.recheck();"
    }
}
