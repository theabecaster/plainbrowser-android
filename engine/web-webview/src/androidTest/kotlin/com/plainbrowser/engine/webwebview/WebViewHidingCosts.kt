package com.plainbrowser.engine.webwebview

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.plainbrowser.core.browsercore.BlockedLoad
import com.plainbrowser.core.browsercore.PageOrigin
import com.plainbrowser.core.browsercore.SiteOverlay
import com.plainbrowser.engine.contentblocking.BlockingChoices
import com.plainbrowser.engine.contentblocking.PageBlocker
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.PageLook
import com.plainbrowser.engine.web.PageRules
import com.plainbrowser.engine.web.PageState
import com.plainbrowser.engine.web.scripts.ScriptMessages
import com.plainbrowser.engine.web.scripts.ShippedScripts
import com.plainbrowser.engine.web.scripts.TabScripts
import com.plainbrowser.testing.webcontract.tell
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

/** What `hide.js` costs, and how often an early load of an allowed page stays blocked. Numbers, no judgement. `-e seconds`: how long each page is measured, 70 unless given. */
class WebViewHidingCosts {
    private val phone = InstrumentationRegistry.getInstrumentation()
    private val off = HashSet<String>()
    private val none = SiteOverlay({ emptySet() }) { _, _ -> }
    private val blocker = PageBlocker(phone.targetContext.assets, BlockingChoices(SiteOverlay({ off }) { _, _ -> }, none, none))

    private fun words(count: Int) = (0 until count).joinToString("") { "<p class='c${it % 97} story-$it' id=p$it>Some words, number $it.</p>" }

    /** The first [stopped] of the frames are adverts that the lists stop. */
    private fun frames(count: Int, stopped: Int) = "<script>for (let n = 0; n < $count; n++) { const f = document.createElement('iframe'); " +
        "f.src = `http://f${'$'}{n}.localhost:${'$'}{location.port}/${'$'}{n < $stopped ? 'prebid-library.js' : 'small'}?${'$'}{n}`; f.width = 300; f.height = 60; document.body.append(f); }</script>"

    /** A spot changes in every frame: WebView hands the time of a paint over with a later frame, and a page that stands still draws none. */
    private fun page(count: Int, stopped: Int) = """<!doctype html><meta name=viewport content='width=device-width'><title>wait</title>
        <i id=beat style='position:fixed;top:0;right:0;width:2px;height:2px'></i><script>
        const pulse = (now) => { beat.style.background = Math.floor(now / 8) % 2 ? '#fff' : '#eee'; requestAnimationFrame(pulse); }; requestAnimationFrame(pulse);</script>
        <div class=con_ads>An advert</div>${words(300)}${frames(count, stopped)}<script>
        addEventListener('load', () => {
          const loaded = performance.now();
          const tell = () => {
            const late = performance.now() - loaded, at = performance.getEntriesByName('first-contentful-paint')[0]?.startTime;
            if (!at && late < 3000 || late < 700) return setTimeout(tell, 100);
            document.title = 'done ' + [at ?? 'missing', loaded].join(' ');
          };
          tell();
        });</script>"""

    private fun site() = TestSite { path ->
        val asked = path.substringAfter('?', "").split('&')
        when (path.substringBefore('?')) {
            "/paint" -> page(asked[0].toInt(), asked[1].toInt())
            "/small" -> "<!doctype html><title>small</title>${words(40)}<div class=ad-center>An advert</div>"
            "/before" -> "<!doctype html><title>before</title><p>Words."
            "/early" -> "<!doctype html><meta name=referrer content=no-referrer><script src='/prebid-library.js?early${asked[0]}'></script><title>early</title><p>Words."
            "/named" -> "<!doctype html><script src='/prebid-library.js?named${asked[0]}'></script><title>named</title><p>Words."
            else -> null
        }
    }

    private fun part(list: List<Double>, share: Double) = list.sorted().let { it[((it.size - 1) * share).toInt()] }
    private fun Double.short() = "%.1f".format(Locale.ROOT, this)

    private suspend fun prepare() = withContext(Dispatchers.IO) { blocker.prepare {} }

    /** By turns, each round the other way around, and the pairs of a round are compared. The page without the script stands there twice: what the two differ by is chance. */
    @Test fun firstPaint() = onStage(14.minutes, rules = blocker.rules(isPrivate = false)) {
        prepare()
        val seconds = InstrumentationRegistry.getArguments().getString("seconds")?.toInt() ?: 70
        val files = ShippedScripts { name -> phone.targetContext.assets.open("page-scripts/$name").use { it.readBytes().decodeToString() } }
        val all = withContext(Dispatchers.IO) { files.of(TabScripts.REGULAR) }
        val without = all.filter { it.name != "hide" }
        assertEquals("the script is one of them", all.size - 1, without.size)
        val names = listOf("no script", "no script again", "script")
        site().use { site ->
            val views = names.map { name ->
                val told = Told()
                told to factory.view(told, factory.testProfile(), isPrivate = false, own = if (name == "script") all else without, others = object : ScriptMessages {}).also {
                    it.hostIn(ground)
                    ground.add(it, 0, below = false)
                }
            }
            for ((count, stopped) in listOf(1 to 0, 10 to 0, 10 to 5, 10 to 8)) {
                val found = views.map { mutableListOf<List<Double?>>() }
                val end = SystemClock.elapsedRealtime() + seconds * 1000
                var round = 0
                while (round < 6 || SystemClock.elapsedRealtime() < end) {
                    val order = views.indices.map { (it + round / 2) % views.size }.let { if (round % 2 == 0) it else it.reversed() }
                    for (at in order) {
                        val (told, view) = views[at]
                        views.forEach { (_, other) -> other.stand(if (other === view) PageLook.Shown else PageLook.Invisible) }
                        val address = "http://page.localhost:${site.port}/paint?$count&$stopped&$round"
                        view.load(address)
                        until("$address, ${names[at]}") { told.now.run { this.address == address && title.startsWith("done") } }
                        // The first rounds warm up.
                        if (round >= 3) found[at] += told.now.title.split(' ').drop(1).map { it.toDoubleOrNull() }
                    }
                    round++
                }
                for (n in 0 until stopped) assertEquals("the advert in frame $n is stopped", 0, site.count("/prebid-library.js?$n"))
                for ((at, loads) in found.withIndex()) {
                    fun told(n: Int): String {
                        val own = loads.mapNotNull { it[n] }
                        val first = found[0].mapNotNull { it[n] }
                        val pairs = loads.zip(found[0]) { a, b -> a[n]?.let { mine -> b[n]?.let { mine - it } } }.filterNotNull()
                        if (pairs.isEmpty()) return "NO NUMBER"
                        return "median ${part(own, 0.5).short()}, later by ${part(pairs, 0.5).short()} in ${pairs.size} pairs (half of them ${part(pairs, 0.25).short()} to ${part(pairs, 0.75).short()}), p95 later by ${(part(own, 0.95) - part(first, 0.95)).short()}"
                    }
                    phone.tell("$count frames, $stopped stopped, ${names[at]}: first paint ${told(0)}; load ${told(1)}; without a paint ${loads.count { it[0] == null }}")
                }
            }
            views.forEach { (_, view) -> end(view) }
        }
    }

    /**
     * An allowed page, reached from another site, loads what is listed as its first thing (`PageLineage.sourceOf`): one that names itself in no request, and one that does. Each load is told with the
     * page that it was first taken for, and with the time from it to the engine's word on the main thread that the page is there. Whether it was blocked says the site: a load may be judged again.
     * `-e rounds 3` in a process of its own shows the first pages after a start, where that word comes latest.
     */
    @Test fun earlyLoads() {
        class Early(val at: Long, val source: String?)
        val loads = ConcurrentHashMap<String, Early>()
        val real = blocker.rules(isPrivate = false)
        val rules = object : PageRules by real {
            override fun stopsLoad(address: String, method: String, headers: Map<String, String>, source: PageOrigin?, counts: (BlockedLoad) -> Unit): Boolean {
                val at = SystemClock.elapsedRealtimeNanos()
                loads.putIfAbsent(address.substringAfter('?'), Early(at, source?.host))
                return real.stopsLoad(address, method, headers, source, counts)
            }
        }
        onStage(5.minutes, rules = rules) {
            prepare()
            off += "page.localhost"
            site().use { site ->
                val told = Told()
                // The engine's word, and the first that the page view says once it has taken it: between the two the lineage hears of it.
                var there = 0L
                var taken = 0L
                val page = page(object : EngineViewEvents by told {
                    override fun pageHasGone(isErrorPage: Boolean) {
                        there = SystemClock.elapsedRealtimeNanos()
                        taken = 0
                        told.pageHasGone(isErrorPage)
                    }

                    override fun changed(state: PageState) {
                        if (taken == 0L) taken = SystemClock.elapsedRealtimeNanos()
                        told.changed(state)
                    }
                })
                suspend fun isAt(address: String) {
                    page.load(address)
                    until(address) { told.now.run { this.address == address && !isLoading && title.isNotEmpty() } }
                }
                for (kind in listOf("early", "named")) {
                    val times = InstrumentationRegistry.getArguments().getString("rounds")?.toInt() ?: 60
                    val found = List(times) { n ->
                        isAt("http://allowed.localhost:${site.port}/before?$n")
                        isAt("http://page.localhost:${site.port}/$kind?$n")
                        val load = checkNotNull(loads["$kind$n"]) { "no load of round $n" }
                        Triple(load, (there - load.at) / 1e6, (taken - load.at) / 1e6) to (site.count("/prebid-library.js?$kind$n") == 0)
                    }
                    val (stopped, went) = found.partition { (_, isBlocked) -> isBlocked }.toList().map { some -> some.map { it.first } }
                    fun said(of: List<Triple<Early, Double, Double>>) = of.groupBy { (load) -> load.source ?: "nobody" }.mapValues { (_, some) -> some.sortedBy { it.second }.joinToString(" ") { (_, there, taken) -> "${there.short()}/${taken.short()}" } }
                    phone.tell("$kind load of an allowed page, from another site: blocked in ${stopped.size} of $times; ms until the engine's word and until it was taken, by the page that the load was taken for: blocked ${said(stopped)}")
                    phone.tell("$kind load: went out ${said(went)}")
                }
                end(page)
            }
        }
    }
}
