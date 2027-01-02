package com.plainbrowser.engine.webwebview

import com.plainbrowser.core.browsercore.FixedChoices
import com.plainbrowser.core.browsercore.PageFoot
import com.plainbrowser.core.browsercore.bridgeReplyTimeout
import com.plainbrowser.engine.web.EngineViewEvents
import com.plainbrowser.engine.web.scripts.FrameDocument
import com.plainbrowser.engine.web.scripts.ScriptAnswer
import com.plainbrowser.engine.web.scripts.ScriptHost
import com.plainbrowser.engine.web.scripts.ScriptWorld
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What a page has at its edges.
 *
 * Whether it takes a pull past its top. Its calls do not say what the page set for that, so the document is asked, once, at the first step of its first pull. The
 * root element's value counts and not the body's, and only `none` is a no, as in WebKit. Asked in Plain's own world, so the page neither sees it nor can answer itself.
 */
internal class PageEdge(private val scripts: ScriptHost, private val scope: CoroutineScope, private val events: EngineViewEvents) {
    private var asked: FrameDocument? = null

    /** Only the last one is answered. */
    private var questions = 0
    private var mayReload: Boolean? = null

    /** Another document comes, or this one anew: an answer that is still under way is nobody's. */
    fun pageLeaves() {
        asked = null
        mayReload = null
        questions++
        events.pageLeaves()
    }

    fun pulled() {
        val document = scripts.mainFrame
        if (document == null || document !== asked) {
            asked = document
            mayReload = if (document == null) true else null
            if (document != null) ask(document)
        }
        events.pulled(mayReload)
    }

    private fun ask(document: FrameDocument) {
        val question = ++questions
        val _ = scope.launch {
            val answer = scripts.evaluate(document, ScriptWorld.ENGINE, QUESTION, FixedChoices.bridgeReplyTimeout)
            if (question != questions || scripts.mainFrame !== document) return@launch
            val may = (answer as? ScriptAnswer.Value)?.json != NO
            mayReload = may
            events.pullAnswered(may)
        }
    }

    /**
     * @param covered the height in question as a share of the view's width: the page counts in lengths of its own
     * @param then not for a document that has gone by then
     */
    fun askFoot(covered: Double, then: (PageFoot) -> Unit) {
        val document = scripts.mainFrame ?: return
        val _ = scope.launch {
            val answer = scripts.evaluate(document, ScriptWorld.ENGINE, "($FOOT)($covered)", FixedChoices.bridgeReplyTimeout)
            if (scripts.mainFrame !== document) return@launch
            val said = (answer as? ScriptAnswer.Value)?.json
            FEET[said]?.let(then)
        }
    }

    private companion object {
        /**
         * Three places in the lowest row and not the whole page: a page of any size answers in the time of a hit test. What is fixed there stands clear when nothing but its own
         * padding or an empty child lies in the covered part.
         *
         * No loop here is as long as the page likes: all of them together take [STEPS] steps, and a page that needs more is taken for one with a footer. Nor is a long text read.
         * What an element says of itself is asked of its class: a field's name lies over the same word of its form, and a picture's over the document's, in every world.
         */
        const val STEPS = 1000
        const val FOOT = """share => {
            const high = share * visualViewport.width, low = innerHeight - 1, most = {};
            let left = $STEPS;
            const step = () => { if (!left--) throw most; };
            const of = (kind, name) => {
                const get = Object.getOwnPropertyDescriptor(kind.prototype, name).get;
                return it => get.call(it);
            };
            const parent = of(Node, 'parentNode'), first = of(Node, 'firstChild'), next = of(Node, 'nextSibling'), name = of(Element, 'localName');
            const shadow = of(Element, 'shadowRoot'), slot = of(Element, 'assignedSlot'), host = of(ShadowRoot, 'host');
            const hit = (x, y) => {
                let at = Document.prototype.elementFromPoint.call(document, x, y);
                for (let root, inner; at && (root = shadow(at)) && (inner = ShadowRoot.prototype.elementFromPoint.call(root, x, y)) && inner !== at; at = inner) step();
                return at;
            };
            const over = at => {
                const around = slot(at) ?? parent(at);
                return around instanceof ShadowRoot ? host(around) : around instanceof Element ? around : null;
            };
            const footer = at => {
                for (; at; at = over(at)) {
                    step();
                    const style = getComputedStyle(at);
                    if (style.position === 'fixed' || style.position === 'sticky' && style.bottom !== 'auto') return at;
                }
            };
            const isEmpty = at => {
                if (at instanceof SVGElement || /^(a|button|input|select|textarea|img|video|canvas|iframe)$|-/.test(name(at))) return false;
                if (getComputedStyle(at).backgroundImage !== 'none' || ['::before', '::after'].some(part => getComputedStyle(at, part).content !== 'none')) return false;
                for (let inner = first(at); inner; inner = next(inner)) {
                    step();
                    if (inner instanceof Element || inner instanceof Text && (inner.length > 200 || inner.data.trim())) return false;
                }
                return true;
            };
            const makesRoom = () => {
                let said = null;
                const head = of(Document, 'head')(document);
                for (let at = head && first(head); at; at = next(at)) {
                    step();
                    if (at instanceof HTMLMetaElement && /^viewport$/i.test(at.name.slice(0, 20))) said = at.content.slice(0, 500);
                }
                return /viewport-fit\s*=\s*cover/i.test(said);
            };
            let said = 'none';
            try {
                for (const part of [.1, .5, .9]) {
                    const x = innerWidth * part, foot = footer(hit(x, low));
                    if (!foot) continue;
                    const isClear = [low, innerHeight - high / 2, innerHeight - high + 1].every(y => {
                        const at = hit(x, y);
                        return at === foot ? parseFloat(getComputedStyle(at).paddingBottom) >= high - 1 : !!at && isEmpty(at);
                    });
                    if (!isClear) return makesRoom() ? 'lifts' : 'stands';
                    said = 'clear';
                }
            } catch (e) {
                if (e !== most) throw e;
                return 'stands';
            }
            return said;
        }"""
        val FEET = mapOf("\"none\"" to PageFoot.None, "\"clear\"" to PageFoot.Clear, "\"lifts\"" to PageFoot.Lifts, "\"stands\"" to PageFoot.Stands)
        const val QUESTION = "getComputedStyle(Object.getOwnPropertyDescriptor(Document.prototype, 'documentElement').get.call(document)).overscrollBehaviorY"
        const val NO = "\"none\""
    }
}
