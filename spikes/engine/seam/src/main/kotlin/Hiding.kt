package com.plainbrowser.spike.engine

import android.os.SystemClock
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.engine.contentblocking.Blocker
import com.plainbrowser.engine.contentblocking.HideRules
import com.plainbrowser.engine.contentblocking.SiteChoices
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the hide script of a frame is answered (docs/plan/02, 2.4). The switches are those of the site in the tab, also for a frame of another
 * site. First form, for the spike.
 */
class Hiding(private val blocker: Blocker, private val watches: Boolean, private val choices: (PageOrigin, Boolean) -> SiteChoices, private val note: (Map<String, String>) -> Unit) {
    private val worker = Executors.newSingleThreadExecutor()

    /** One tab. Asked on the main thread. */
    inner class Tab(private val isPrivate: Boolean) {
        private var page = PageOrigin.unknown

        /** Of the worker alone. */
        private val rules = HashMap<String, List<HideRules>>()

        /** [origin] is the engine's word for the frame that asks. [answer] comes on the worker, or never. */
        fun ask(question: String, origin: String, isMainFrame: Boolean, answer: (String) -> Unit) {
            val from = SystemClock.elapsedRealtimeNanos()
            val asked = JSONObject(question)
            val address = asked.getString("url")
            // A frame speaks for itself alone.
            if (PageOrigin.of(address).address != PageOrigin.of(origin).address) return note(mapOf("hide" to "refused", "address" to address, "origin" to origin))
            val kind = asked.getString("is")
            if (isMainFrame && kind == "rules") page = PageOrigin.of(address)
            val choices = choices(page, isPrivate)
            worker.execute {
                val told = when (kind) {
                    "rules" -> {
                        val own = blocker.hideRules(address, choices)
                        rules[address] = own
                        JSONObject().put("selectors", JSONArray(own.flatMap { it.selectors })).put("names", own.any { it.asksForNames }).put("watches", watches)
                    }
                    "names" -> {
                        fun names(name: String) = asked.getJSONArray(name).let { list -> List(list.length()) { list.getString(it) } }
                        val found = rules[address].orEmpty().flatMap { blocker.hideByName(it, names("classes"), names("ids")) }
                        JSONObject().put("selectors", JSONArray(found))
                    }
                    else -> JSONObject()
                }
                answer(told.toString())
                val took = (SystemClock.elapsedRealtimeNanos() - from) / 1_000
                note(mapOf("hide" to kind, "address" to address, "us" to "$took", "selectors" to "${told.optJSONArray("selectors")?.length() ?: 0}", "how" to asked.optString("how"), "rules" to asked.optString("rules")))
            }
        }
    }
}
