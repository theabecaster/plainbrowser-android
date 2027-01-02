"""The question about a page's lower edge (PageEdge.kt), asked of pages that were made to keep it busy or to lie to it."""
import json
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "tools/web-scripts"))
tool = __import__("web-scripts")
EDGE = ROOT / "engine/web-webview/src/main/kotlin/com/plainbrowser/engine/webwebview/PageEdge.kt"

# As much of a document as the question reads. Every word of an element is its class's, and each read of one is counted.
PAGE = """
let reads = 0;
const words = (kind, names) => { for (const name of names) Object.defineProperty(kind.prototype, name, { configurable: true, get() { reads++; return this.own[name] ?? null; } }); };
class Node { constructor(own = {}) { this.own = own; } }
class Element extends Node {}
class SVGElement extends Element {}
class HTMLMetaElement extends Element { get name() { return this.own.name ?? ''; } get content() { return this.own.content ?? ''; } }
class ShadowRoot extends Node { elementFromPoint() { return this.own.hit; } }
class Document extends Node { elementFromPoint(x, y) { return hits(x, y); } }
class Text extends Node { get length() { return this.own.data.length; } get data() { reads++; return this.own.data; } }
words(Node, ['parentNode', 'firstChild', 'nextSibling']);
words(Element, ['localName', 'shadowRoot', 'assignedSlot']);
words(ShadowRoot, ['host']);
words(Document, ['head']);
const innerWidth = 400, innerHeight = 800, visualViewport = { width: 400 };
const getComputedStyle = (at, part) => { reads++; return part ? { content: 'none', ...at.own[part] } : { position: 'static', bottom: 'auto', paddingBottom: '0px', backgroundImage: 'none', ...at.own.style }; };
const document = new Document();
const fixed = { position: 'fixed', bottom: '0px' };
const put = (at, into) => { at.own.parentNode = into; return at; };
const row = (nodes, into) => { nodes.forEach((at, n) => { put(at, into); at.own.nextSibling = nodes[n + 1]; }); into.own.firstChild = nodes[0]; return into; };
// Its own words lie over those of the class, as a form's fields and a document's pictures do.
const lies = (at, other) => { for (const name of ['parentNode', 'parentElement', 'assignedSlot', 'shadowRoot', 'localName', 'firstChild', 'nextSibling', 'getRootNode', 'elementFromPoint', 'head']) Object.defineProperty(at, name, { get() { reads++; return other; } }); return at; };
document.own.head = new Element();
let hits;
"""


def script():
    text = EDGE.read_text()
    steps = re.search(r"const val STEPS = (\d+)", text).group(1)
    return re.search(r'const val FOOT = """(.*?)"""', text, re.S).group(1).replace("$STEPS", steps)


class TheFoot(unittest.TestCase):
    def asked(self, page, foot=None):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder, "foot.js")
            path.write_text(f"{PAGE}\n{page}\nreads = 0;\nconst said = ({foot or script()})(0.08);\n(globalThis.print ?? console.log)(JSON.stringify([said, reads]));")
            done = subprocess.run([*tool.javascript(), str(path)], capture_output=True, text=True, timeout=20)
        self.assertEqual(done.returncode, 0, done.stderr or done.stdout)
        said, reads = json.loads(done.stdout.strip())
        self.assertLess(reads, 10_000)
        return said

    def test_an_ordinary_page(self):
        self.assertEqual(self.asked("const body = new Element(); hits = () => body;"), "none")
        self.assertEqual(self.asked("const bar = new Element({ style: fixed, localName: 'div' }), buy = put(new Element({ localName: 'button' }), bar); hits = () => buy;"), "stands")
        self.assertEqual(self.asked("const bar = new Element({ style: { ...fixed, paddingBottom: '60px' } }); hits = () => bar;"), "clear")
        self.assertEqual(self.asked("const bar = new Element({ style: fixed, localName: 'div' }), room = put(new Element({ localName: 'div' }), bar); hits = () => room;"), "clear")
        self.assertEqual(self.asked("row([new HTMLMetaElement({ name: 'viewport', content: 'viewport-fit=cover' }), new Text({ data: ' ' })], document.own.head); const bar = new Element({ style: fixed }); hits = () => bar;"), "lifts")

    def test_a_page_without_a_head(self):
        self.assertEqual(self.asked("document.own.head = null; const bar = new Element({ style: fixed, localName: 'div' }), buy = put(new Element({ localName: 'button' }), bar); hits = () => buy;"), "stands")

    def test_a_child_that_only_looks_empty(self):
        for said in ("localName: 'x-buy'", "localName: 'div', style: { backgroundImage: 'url(buy.png)' }", "localName: 'div', '::before': { content: '\"Buy\"' }", "localName: 'div', '::after': { content: '\"Buy\"' }"):
            with self.subTest(said):
                self.assertEqual(self.asked(f"const bar = new Element({{ style: fixed }}), room = put(new Element({{ {said} }}), bar); hits = () => room;"), "stands")

    def test_a_footer_in_a_shadow(self):
        self.assertEqual(self.asked("const inside = new Element({ style: fixed }), box = new Element(), root = new ShadowRoot({ host: box, hit: inside }); put(inside, root); box.own.shadowRoot = root; hits = () => box;"), "stands")
        self.assertEqual(self.asked("const bar = new Element({ style: fixed }), slot = new Element({ localName: 'slot' }), text = new Element({ assignedSlot: slot }); row([slot], bar); row([text], slot); row([new Text({ data: 'Buy' })], text); hits = () => text;"), "stands")

    def test_names_that_lie_over_the_page_s_own(self):
        form = "const form = new Element({ localName: 'form' }), field = put(new Element({ localName: 'input' }), form); lies(form, field);"
        self.assertEqual(self.asked(f"{form} hits = () => field;"), "none")
        self.assertEqual(self.asked(f"{form} form.own.style = fixed; hits = () => field;"), "stands")
        self.assertEqual(self.asked("const picture = new Element(); lies(document, picture); hits = () => picture;"), "none")

    def test_a_page_without_an_end(self):
        """Each walk alone, over more than it may take: the answer is the careful one."""
        pages = {
            "around": "let at = new Element(); const first = at; for (let n = 0; n < 1e5; n++) { const around = new Element(); put(at, around); at = around; } hits = () => first;",
            "shadows": "const boxes = Array.from({ length: 1e5 }, () => new Element()); boxes.forEach((box, n) => { box.own.shadowRoot = new ShadowRoot({ host: box, hit: boxes[n + 1] ?? box }); }); hits = () => boxes[0];",
            "children": "const bar = new Element({ style: fixed }), room = put(new Element({ localName: 'div' }), bar); row(Array.from({ length: 1e5 }, () => new Text({ data: ' ' })), room); hits = () => room;",
            "head": "row([new HTMLMetaElement({ name: 'viewport', content: 'viewport-fit=cover' }), ...Array.from({ length: 1e5 }, () => new HTMLMetaElement())], document.own.head); const bar = new Element({ style: fixed }); hits = () => bar;",
            "a long text": "const bar = new Element({ style: fixed }), room = put(new Element({ localName: 'div' }), bar); row([new Text({ data: ' '.repeat(5e6) })], room); hits = () => room;",
        }
        for name, page in pages.items():
            with self.subTest(name):
                self.assertEqual(self.asked(page), "stands")

    def test_each_walk_has_its_limit(self):
        """Without one of them a page above is read to its end, and this file says so."""
        text = script()
        places = [found.start() for found in re.finditer(r"step\(\);", text)]
        self.assertEqual(len(places), 4)
        for at in places:
            broken = text[:at] + text[at + len("step();"):]
            faults = unittest.TestResult()

            class Again(TheFoot):
                def asked(self, page, foot=None, outer=self):
                    return TheFoot.asked(self, page, broken)

            Again("test_a_page_without_an_end").run(faults)
            self.assertTrue(faults.failures or faults.errors, text[max(0, at - 60):at])


if __name__ == "__main__":
    unittest.main()
