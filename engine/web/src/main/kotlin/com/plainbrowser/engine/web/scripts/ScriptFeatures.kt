package com.plainbrowser.engine.web.scripts

/** One feature of a page view, and the handlers of its scripts. Main thread. What each function means: [ScriptMessages]. */
interface ScriptFeature {
    val handlers: Set<String>

    fun received(document: FrameDocument, handler: String, json: String) {}
    suspend fun reply(document: FrameDocument, handler: String, json: String): String = throw UnsupportedOperationException(handler)
    fun ended(document: FrameDocument) {}
}

/**
 * Which feature hears which handler of the shipped scripts. Two never share one. What nobody takes is refused: quietly in a release, and in a debug build
 * already when the view is made, unless its step is still to come.
 */
class ScriptFeatures(private val features: List<ScriptFeature>, shipped: Set<String>, isDebug: Boolean) : ScriptMessages {
    private val byHandler = HashMap<String, ScriptFeature>()

    init {
        for (feature in features) for (handler in feature.handlers) require(byHandler.put(handler, feature) == null) { "two features take $handler" }
        if (isDebug) {
            val lost = shipped - byHandler.keys - AWAITED
            check(lost.isEmpty()) { "no feature takes $lost" }
            val late = byHandler.keys.intersect(AWAITED) + (byHandler.keys - shipped)
            check(late.isEmpty()) { "taken, and still awaited or in no script: $late" }
        }
    }

    override fun received(document: FrameDocument, handler: String, json: String) { byHandler[handler]?.received(document, handler, json) }
    override suspend fun reply(document: FrameDocument, handler: String, json: String) = (byHandler[handler] ?: throw UnsupportedOperationException(handler)).reply(document, handler, json)
    override fun ended(document: FrameDocument) = features.forEach { it.ended(document) }

    companion object {
        /** Their scripts run already, and the steps of docs/plan/02 that answer them have not come. A step takes its own out. */
        val AWAITED = setOf(
            "plainPress", // 7.13: what lies under a long press the engine tells itself
            "plainPasskey", // with the approval for passkeys (WE-027): until then the engine offers a page none, and its script is in no tab
            "plainDarkPages", // 7.14
            "plainTranslate", // 7.22
            "plainReaderAvailability", // 7.11
            "plainCookieBanners", // 7.12
            "plainEmbed", "plainEmbedProbe", // 7.20
        )
    }
}
