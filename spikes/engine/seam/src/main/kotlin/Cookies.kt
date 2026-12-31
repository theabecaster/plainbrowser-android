package com.plainbrowser.spike.engine

/** Probe 9, the cookies of a profile beyond what [EngineFactory] has. All calls on the main thread, all answers there. */
interface CookieEngine {
    /** One cookie by the engine's own call, not by a page. */
    fun set(profile: String, address: String, cookie: String, done: () -> Unit)

    /** Asks the engine to write that profile's cookies down. The answer runs on any thread and returns when they are written. */
    fun flush(profile: String): () -> Unit
}
