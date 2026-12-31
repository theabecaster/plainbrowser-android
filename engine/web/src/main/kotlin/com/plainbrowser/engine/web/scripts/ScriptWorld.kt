package com.plainbrowser.engine.web.scripts

/**
 * Where a script of Plain's runs: the page's own world, or one that shares the page's document and none of its JavaScript. The names are the
 * iPhone's (docs/plan/02, 3.7); the shipped list of scripts uses them.
 */
enum class ScriptWorld(val title: String) {
    PAGE("page"),
    ENGINE("PlainEngine"),
    COOKIE_BANNERS("PlainCookieBanners"),
    TRANSLATE("PlainTranslate"),
    READER("dev.abrahamgonzalez.plainbrowser.reader"),
    BROWSE("dev.abrahamgonzalez.plainbrowser.browse"),
    AUTO_FILL("PlainAutoFill"),
    FIRST_PAINT("PlainFirstPaint"),
    EMBED("PlainEmbed"),
    EMBED_PROBE("PlainEmbedProbe");

    /** Holds somebody else's code: the consent engine, or Readability with the reader's own scripts that call it. */
    val isThirdParty get() = this == COOKIE_BANNERS || this == READER

    /**
     * Stands alone: the page's own, and AutoFill's, which sees what a person fills in. The rest of Plain's are one, and those of third parties are one,
     * because each world costs every frame of every page (docs/decisions.md, "Page scripts").
     */
    val isApart get() = this == PAGE || this == AUTO_FILL

    companion object {
        private val byTitle = entries.associateBy { it.title }

        fun named(title: String) = byTitle[title]
    }
}

/** A kind of web view and the worlds it has. The first is the anchor: it makes the document's token, and the others join it (2.3). */
enum class ScriptView(val worlds: List<ScriptWorld>) {
    TAB(
        listOf(
            ScriptWorld.ENGINE, ScriptWorld.COOKIE_BANNERS, ScriptWorld.TRANSLATE, ScriptWorld.READER, ScriptWorld.BROWSE, ScriptWorld.AUTO_FILL,
            ScriptWorld.FIRST_PAINT, ScriptWorld.PAGE,
        ),
    ),
    READER(listOf(ScriptWorld.TRANSLATE)),
    POST(listOf(ScriptWorld.EMBED)),
    HIDDEN(listOf(ScriptWorld.BROWSE, ScriptWorld.READER)),

    /** Takes no calls and has no scripts. */
    PREVIEW(emptyList());

    val anchor get() = worlds.firstOrNull()

    /**
     * The world that a script of [world] really runs in: its own if that stands alone, the one of all third parties, or the anchor. Null for one this
     * view has not got.
     */
    fun home(world: ScriptWorld): ScriptWorld? = when {
        world !in worlds -> null
        world.isThirdParty -> worlds.first { it.isThirdParty }
        world.isApart -> world
        else -> anchor
    }

    /** The handlers that answer in this home, out of those of every world: each answers only the worlds it belongs to. */
    fun handlers(home: ScriptWorld, all: Map<ScriptWorld, Map<String, Boolean>>): Map<String, Boolean> =
        buildMap { for (world in worlds) if (world != ScriptWorld.PAGE && home(world) == home) putAll(all[world].orEmpty()) }
}
