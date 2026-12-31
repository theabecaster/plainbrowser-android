package com.plainbrowser.spike.engine

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.system.Os
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import org.json.JSONException
import org.json.JSONObject

/**
 * A tab with its file (docs/plan/02, 2.7): Plain's list, the scroll place and the stored words of the page on screen, written [DEBOUNCE] ms after a
 * change and only from the last settled page. No engine bytes. Main thread; the file on a thread of its own. [wrong] names the one thing that a
 * control does wrong.
 */
class SavedTab(
    context: Context, engine: StateEngine, private val file: File?, isPrivate: Boolean, private val scripts: (String) -> String, private val wrong: String,
    private val note: (String, Map<String, Any>) -> Unit,
) : StateEvents {
    private val main = Handler(Looper.getMainLooper())
    private val tab = engine.tab(context, isPrivate, this)
    val view get() = tab.view
    var list = TabList()
        private set

    private var place: JSONObject? = null
    private var begun: String? = null
    private var isMoving = false
    private var form: String? = null
    private var isPosted: String? = null

    /** The document that speaks. Its first word may come before the engine tells of the commit, or after it. */
    private var document = ""
    private var hasNewDocument = false
    private var isFresh = false
    private var question = 0
    private var asked = HashMap<Int, (JSONObject) -> Unit>()
    private var isDue = false
    private var isUnreadable = false
    private var written = ""

    /** Pages that said that they are loaded. */
    var loaded = 0
        private set

    /** What a move led to that is no page: the state of a form or of a page that is gone. */
    var shown = "nothing"
        private set

    // The control "began": the address of the navigation that began last is taken for the tab's own, as if the engine's word for the tab were it.
    private val settled = Settled(isOff = wrong == "began") {
        JSONObject().put("version", 1).put("list", list.write()).put("place", place ?: JSONObject.NULL).put("goes", begun.takeIf { wrong == "began" } ?: JSONObject.NULL).toString()
    }

    /** From the file, if there is one. False: there is nothing to bring back. */
    fun restore(): Boolean {
        val text = file?.takeIf { it.exists() }?.readText() ?: return false
        val saved = try {
            JSONObject(text).also { require(it.getInt("version") == 1) { "version ${it.get("version")}" } }.also { list = TabList.read(it.getString("list")) }
        } catch (fault: JSONException) {
            return keep(fault)
        } catch (fault: IllegalArgumentException) {
            return keep(fault)
        }
        written = text
        place = saved.optJSONObject("place")
        settled.look()
        val goes = saved.optString("goes").takeUnless { saved.isNull("goes") }
        if (goes != null) tab.load(goes, null) else act(list.step(0), isRestore = true)
        return true
    }

    private fun keep(fault: Exception): Boolean {
        isUnreadable = true
        note("unreadable", mapOf("why" to "${fault.message}".take(80)))
        return false
    }

    fun load(address: String) = tab.load(address, null)
    fun go(by: Int) = act(list.step(by), isRestore = false)

    private fun act(step: TabList.Step?, isRestore: Boolean) {
        note("step", mapOf("is" to "$step") + if (step is TabList.Step.Engine) mapOf("engine can" to "${tab.canMove(step.by)}") else emptyMap())
        shown = "page"
        when (step) {
            is TabList.Step.Engine -> tab.move(step.by)
            is TabList.Step.Load -> tab.load(step.address, place?.takeIf { isRestore && wrong != "bare" }?.let { saved ->
                val origin = Regex("^https?://[^/]+").find(step.address)?.value.orEmpty()
                scripts("state/restore.js").replace("SAVED", JSONObject(saved.toString()).put("origin", origin).put("url", step.address).put("once", wrong == "once").toString())
            })
            TabList.Step.Form, TabList.Step.Gone -> {
                shown = if (step == TabList.Step.Form) "form" else "gone"
                place = null
                changed()
            }
            null -> shown = "nothing"
        }
    }

    /** One thing asked of the page. [answer] gets its place, its stored words and its address after it. */
    fun ask(what: JSONObject, answer: (JSONObject) -> Unit) {
        val n = ++question
        asked[n] = answer
        tab.say(what.put("n", n).toString())
    }

    fun engineAddress() = tab.address()

    private fun changed() {
        if (isDue || file == null) return
        isDue = true
        main.postDelayed({ isDue = false; save {} }, DEBOUNCE)
    }

    /** Now. [done] when the file holds it. */
    fun save(done: () -> Unit) {
        if (file == null) return done()
        if (isMoving && wrong != "began" || document.isEmpty() || shown == "form" || shown == "gone") {
            if (!isMoving && wrong != "commits") settled.look()
            return write(done)
        }
        ask(JSONObject().put("do", "read")) { told ->
            if (document == told.getString("doc") && !isMoving) place = JSONObject().put("x", told.getDouble("x")).put("y", told.getDouble("y")).put("height", told.getDouble("height")).put("storage", told.getJSONObject("storage"))
            // The control "commits": the tab is read at commits alone.
            if (wrong != "commits") settled.look()
            write(done)
        }
    }

    private fun write(done: () -> Unit) {
        val text = settled.value
        if (text == null || text == written || isUnreadable) return done()
        written = text
        worker.execute {
            val next = File(checkNotNull(file).path + ".next")
            FileOutputStream(next).use { it.write(text.encodeToByteArray()); it.fd.sync() }
            Os.rename(next.path, file.path)
            main.post { note("wrote", mapOf("bytes" to text.length, "moving" to isMoving)); done() }
        }
    }

    override fun began(navigation: Any, address: String) {
        begun = address
        isMoving = true
        hasNewDocument = false
        settled.began(navigation)
        note("began", mapOf("address" to address, "engine says" to tab.address()))
    }

    override fun committed(navigation: Any, address: String) {
        isMoving = false
        begun = address
        isUnreadable = false
        isFresh = true
        if (!hasNewDocument) document = ""
        place = null
        shown = "page"
        form = address.takeIf { it == isPosted && wrong != "page" }
        isPosted = null
        if (list.landed()) tab.emptyHistory()
        note("committed", mapOf("address" to address))
        settled.ended(navigation)
        changed()
    }

    override fun ended(navigation: Any, how: String) {
        isMoving = false
        note("ended", mapOf("how" to how, "engine says" to tab.address()))
        settled.ended(navigation)
        changed()
    }

    override fun has(entries: List<TabList.Entry>, index: Int) {
        list.engineHas(entries, index)
        form?.let(list::isForm)
        note("engine has", mapOf("count" to entries.size, "index" to index, "moving" to isMoving))
        // Plain's list never holds a page that is on its way, so what the engine has now is settled at once.
        if (!isMoving && (wrong != "commits" || isFresh)) settled.look()
        isFresh = false
        changed()
    }

    override fun posted(address: String) {
        isPosted = address
        note("posted", mapOf("address" to address))
    }

    override fun heard(told: String) {
        val said = JSONObject(told)
        when (said.getString("is")) {
            "hello" -> {
                document = said.getString("doc")
                hasNewDocument = true
                if (wrong != "stays") tab.forget()
            }
            "loaded" -> { loaded++; changed() }
            "changed" -> changed()
            "place" -> asked.remove(said.getInt("n"))?.invoke(said)
        }
    }

    override fun askedForForm() = note("form again", mapOf("sent" to tab.sendsForm))

    /** Probe 9, B1 to B5: past Plain's own file. */
    val engineTab get() = tab
    fun close() = tab.close()

    companion object {
        /** iOS EngineChoices.saveDebounce. */
        const val DEBOUNCE = 1_000L
        private val worker = Executors.newSingleThreadExecutor()
    }
}
