"""tools/web-scripts/: every rule of the build check broken once in a copy, and the two bridges with a stand-in for the engine's listener."""
import json
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.dont_write_bytecode = True
sys.path.insert(0, str(ROOT / "tools/web-scripts"))
tool = __import__("web-scripts")
READS = ["contract/web-scripts", "contract/blocklists/autoconsent.js", "contract/generated/fixed-choices.json",
         "core/browser-core/src/main/kotlin/com/plainbrowser/core/browsercore/FixedChoicesAndroid.kt", "engine/web/src/main/kotlin/com/plainbrowser/engine/web/scripts/HeldPopup.kt"]


def copied(folder):
    for name in READS:
        target = Path(folder, name)
        target.parent.mkdir(parents=True, exist_ok=True)
        (shutil.copytree if (ROOT / name).is_dir() else shutil.copy)(ROOT / name, target)
    return Path(folder)


class TheCheck(unittest.TestCase):
    """What a new copy from the iPhone may bring. Its digest is given anew each time: that one is a rule of its own."""

    def broken(self, file, old, new, said, sign=True):
        with tempfile.TemporaryDirectory() as folder:
            root = copied(folder)
            path = root / "contract/web-scripts" / file
            text = path.read_text()
            self.assertIn(old, text)
            path.write_text(text.replace(old, new, 1))
            if sign and file.endswith(".js"):
                for name in ("scripts.json", "cookie-banners.json"):
                    listed = path.parent / name
                    listed.write_text(listed.read_text().replace(tool.digest(text), tool.digest(path.read_text())))
            try:
                faults = tool.check(root)[1]
            except tool.Fault as fault:
                faults = [str(fault)]
            self.assertTrue(any(re.search(said, fault) for fault in faults), f"{said!r} is not in {faults}")

    def test_the_contract_as_it_is(self):
        self.assertEqual(tool.check(ROOT)[1], [])

    def test_a_text_that_is_not_the_listed_one(self):
        self.broken("dark-pages.js", "\n", "\n\n", "^dark-pages.js: another file than the list names", sign=False)

    def test_a_change_that_has_lost_its_place(self):
        self.broken("media.js", "  addEventListener('webkitpresentationmodechanged', (e) => {", "  addEventListener('webkitpresentationmodechanged', e => {", "media.js, WebKit's own event: its place is there 0 times")

    def test_a_handler_of_another_world(self):
        self.broken("readerable.js", "plainReaderAvailability", "plainMedia", "has no handler plainMedia")

    def test_webkit_in_the_pages_world(self):
        self.broken("popup-watch.js", "let posts = 0;", "let posts = 0, other = window.webkit;", "says webkit")

    def test_a_script_that_does_not_parse(self):
        self.broken("favicon-report.js", "(", "((", "favicon-report.js .*: it does not run")

    def test_a_script_that_says_nothing(self):
        self.broken("readerable.js", ".postMessage(", ".postMessage && (", "readerable.js .*: it (said nothing|does not run)")

    def test_a_watch_without_its_limit(self):
        self.broken("popup-watch.js", "if (++posts > 100) return;", "", "130 of 130 windows were told, not 100")

    def test_a_row_that_moved(self):
        self.broken("scripts.json", '"PlainTranslate"', '"PlainEngine"', "its world on the iPhone is PlainEngine")

    def test_a_row_that_nobody_knows(self):
        self.broken("scripts.json", '"row": 7,', '"row": 77,', "row 77 is not in the table")

    def test_a_file_in_no_list(self):
        with tempfile.TemporaryDirectory() as folder:
            root = copied(folder)
            (root / "contract/web-scripts/new.js").write_text("1")
            self.assertIn("new.js is in no list", tool.check(root)[1])

    def test_a_build_runs_every_script_it_ships(self):
        with tempfile.TemporaryDirectory() as folder:
            root = copied(folder)
            path = root / "contract/web-scripts/favicon-report.js"
            before = path.read_text()
            path.write_text(before.replace("(", "((", 1))
            listed = path.parent / "scripts.json"
            listed.write_text(listed.read_text().replace(tool.digest(before), tool.digest(path.read_text())))
            self.assertTrue(any("favicon-report.js" in fault for fault in tool.build(root, root / "out")))

    def test_what_runs_in_the_check_is_what_is_shipped(self):
        ran, own = [], tool.run_script
        try:
            tool.run_script = lambda command, script, text, folder, *more: ran.append((script.file, text)) or []
            tool.check(ROOT)
        finally:
            tool.run_script = own
        with tempfile.TemporaryDirectory() as folder:
            self.assertEqual(tool.build(ROOT, Path(folder)), [])
            for file in Path(folder, "scripts").iterdir():
                self.assertIn((file.name, file.read_text()), ran)

    def test_a_private_tab_that_tells_of_parcels(self):
        self.broken("language-private.js", "if (!false)", "if (false)", "language-private.js .*its first message is")

    def test_a_call_finds_the_changed_text_of_the_tree_that_is_checked(self):
        ran, own = [], tool.run_script
        try:
            tool.run_script = lambda command, script, text, folder, before="": ran.append((script.file, before)) or []
            with tempfile.TemporaryDirectory() as folder:
                root = copied(folder)
                path = root / "contract/web-scripts/hidden-items.js"
                path.write_text(path.read_text() + "\n// another tree")
                tool.check(root)
        finally:
            tool.run_script = own
        needed = {before for file, before in ran if "// another tree" in before}
        self.assertEqual(1, len(needed), "what row 14 finds")
        for file, before in ran:
            if before:
                self.assertEqual(1, before.count(max(before.splitlines(), key=len)), f"{file} finds a text twice")
        self.assertTrue(any("somebody may be in it already" in before for _, before in ran), "AutoFill's calls find the shipped text, not the iPhone's")

    def test_our_own_scripts_parse(self):
        with tempfile.TemporaryDirectory() as folder:
            own = Path(folder, "tools")
            shutil.copytree(tool.HERE, own)
            for name in ("bridge.js", "page.js", "fields.js", "blob.js", "ground.js", "kept.js", "wide.js"):
                path = own / name
                before = path.read_text()
                path.write_text(before + "\n(")
                here, tool.HERE = tool.HERE, own
                try:
                    faults = tool.check(ROOT)[1]
                finally:
                    tool.HERE = here
                    path.write_text(before)
                self.assertTrue(any("it does not parse" in fault or "ground.js (document start): it does not run" in fault for fault in faults), (name, faults))

    def test_a_check_that_fails_writes_nothing(self):
        with tempfile.TemporaryDirectory() as folder:
            root = copied(folder)
            (root / "contract/web-scripts/new.js").write_text("1")
            self.assertTrue(tool.build(root, root / "out"))
            self.assertFalse((root / "out").exists())


class TheOutput(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.folder = tempfile.TemporaryDirectory()
        assert tool.build(ROOT, Path(cls.folder.name)) == []

    @classmethod
    def tearDownClass(cls):
        cls.folder.cleanup()

    def read(self, name):
        return Path(self.folder.name, name).read_text()

    def test_every_order_has_its_files(self):
        lines = [line.split("\t") for line in self.read("index.tsv").splitlines()]
        for name, *_, sha256 in lines:
            self.assertEqual(tool.digest(self.read(f"scripts/{name}.js")), sha256)
        self.assertNotIn("PlainPopups", {line[1] for line in lines}, "row 37 is in no app")
        self.assertNotIn("passkey-relay", {line[0] for line in lines}, "nor is row 9")
        document = [line[0] for line in lines if line[2] in (tool.DS, tool.DE)]
        self.assertEqual(len(document), len(set(document)), "the app looks a document script up by its name")
        for line in self.read("orders.tsv").splitlines():
            for name in line.split("\t")[1].split(","):
                self.assertIn(name, document)

    def test_a_private_tab_gets_the_forms_that_tell_nothing(self):
        orders = {kind: names.split(",") for kind, names in (line.split("\t") for line in self.read("orders.tsv").splitlines())}
        for name in ("autofill", "language"):
            for kind, form in (("regular tab", name), ("private tab", f"{name}-private")):
                self.assertEqual([one for one in orders[kind] if one.startswith(name)], [form], kind)
        for form, captures in (("autofill", "true"), ("autofill-private", "false")):
            self.assertIn(f"CAPTURES = {captures},", self.read(f"scripts/{form}.js"))

    def test_our_own_document_script_is_the_last_in_every_tab(self):
        for line in self.read("orders.tsv").splitlines():
            self.assertTrue(line.endswith(",hide,ground,place"), line)
        self.assertIn("PlainEngine\tplainGround\t-", self.read("handlers.tsv").splitlines())
        self.assertIn("PlainEngine\tplainHide\treplies", self.read("handlers.tsv").splitlines())
        self.assertIn(["ground", "PlainEngine", "document start", "main", "plainGround"], [line.split("\t")[:5] for line in self.read("index.tsv").splitlines()])

    def test_no_slot_is_left(self):
        self.assertNotIn("{{", self.read("fields.js") + self.read("wide.js") + self.read("scripts/ground.js") + self.read("scripts/hide.js") + self.read("scripts/place.js"))
        self.assertEqual(re.findall(r"\{\{\w+\}\}", self.read("kept.js")), ["{{kept}}"])
        left = set(re.findall(r"\{\{\w+\}\}", self.read("bridge.js") + self.read("page.js")))
        self.assertEqual(left, {"{{object}}", "{{asks}}", "{{offers}}", "{{handlers}}", "{{scripts}}", "{{token_asks}}", "{{token_offers}}", "{{others}}", "{{wake}}"})

    def test_the_kinds_of_field_are_those_of_autofill(self):
        skipped = json.loads(re.search(r"const kinds = (\[.*?\])", self.read("fields.js"))[1])
        self.assertIn("password", skipped)
        self.assertEqual(len(skipped), 17)

    def test_a_desktop_page_is_made_whole_again_until_somebody_touches_it(self):
        path = Path(self.folder.name, "wide-case.js")
        path.write_text(f"const SCRIPT = {json.dumps(self.read('wide.js'))};\n" + r"""
        const page = (screen, width, hasTag = true) => {
          const heard = {}, waits = [], sets = [];
          const hears = { addEventListener: (type, act) => { (heard[type] ??= new Set()).add(act); }, removeEventListener: (type, act) => { heard[type]?.delete(act); } };
          const window = {}, view = { scale: screen / width, width, ...hears };
          let says = '', mutates;
          const meta = { localName: 'meta', getAttribute: (name) => name === 'name' ? 'viewport' : says, setAttribute: (name, text) => { if (name === 'content') sets.push(text); }, remove: () => { sets.push('gone'); } };
          const world = {
            window, top: window, innerWidth: width, visualViewport: view, ...hears, setTimeout: (act, ms) => { waits.push([act, ms]); },
            document: { querySelectorAll: () => hasTag ? [meta] : [], createElement: () => meta, head: { append: () => { sets.push('there'); } } }, MutationObserver: class { constructor(act) { mutates = act; } observe() {} },
          };
          globalThis.outerWidth = screen;
          new Function(...Object.keys(world), SCRIPT)(...Object.values(world));
          const fire = (type) => { for (const act of [...heard[type] ?? []]) act({}); };
          const at = (scale) => { sets.length = 0; view.scale = scale; view.width = screen / scale; globalThis.outerWidth = screen; fire('resize'); return sets.join('; '); };
          const isNow = (width) => { sets.length = 0; globalThis.outerWidth = width; fire('resize'); return sets.join('; '); };
          const says_ = (text) => { sets.length = 0; says = text; mutates([{ type: 'attributes', target: meta, addedNodes: [] }]); return sets.join('; '); };
          return { at, fire, waits, isNow, says: says_ };
        };
        const again = 'width=980, initial-scale=1; width=980', wrong = [];
        const check = (what, is, right) => { if (is !== right) wrong.push(`${what}: ${is}`); };
        const phone = page(412, 980);
        check('whole', phone.at(412 / 980), '');
        check('not whole', phone.at(1), again);
        check('and once more', phone.at(1), again);
        check('zoomed otherwise', phone.at(1.5), '');
        for (const hand of ['pointerdown', 'wheel', 'keydown']) { const it = page(412, 980); it.fire(hand); check(hand, it.at(1), ''); }
        check('without a tag', page(412, 980, false).at(1), `there; ${again}; gone`);
        check('a window of that width', page(980, 980).at(1), '');
        check('a wider one', page(1280, 1280).at(1), '');
        const other = page(412, 980);
        check('unfolded', other.isNow(1200), 'width=1200, initial-scale=1; width=1200');
        check('as wide as before', other.isNow(1200), '');
        check('not on the screen', other.isNow(0), '');
        check('shut', other.isNow(412), again);
        check('a page sets its own', other.says('width=device-width'), again);
        check('and hears of ours', other.says('width=980'), '');
        for (let i = 0; i < 9; i++) other.says('width=device-width');
        check('it insists', other.says('width=device-width'), '');
        other.waits[0][0]();
        check('later it is another word', other.says('width=device-width'), again);
        phone.fire('load');
        check('just loaded', phone.at(1), again);
        check('the moment', phone.waits.map(([, ms]) => ms).join(), '3000');
        phone.waits[0][0]();
        check('later', phone.at(1), '');
        (globalThis.print || console.log)(JSON.stringify(wrong));
        """)
        done = subprocess.run([*tool.javascript(), str(path)], capture_output=True, text=True, timeout=30)
        self.assertEqual(done.stdout.strip(), "[]", done.stderr)

    # The bridge of the engine's world, in a page with a clock of its own. What it says goes into `said`, without the token.
    BRIDGE = r"""
    const print_ = globalThis.print || ((text) => console.log(text));
    const checks = [], check = (what, is, right) => { if (String(is) !== String(right)) checks.push(`${what}: ${is}, not ${right}`); };
    let now = 0, waits = [], number = 0;
    const heard = {}, said = [], fetched = [], sizes = {}, cancelled = [];
    const hear = (type, act) => { (heard[type] ??= []).push(act); };
    const fire = (type, event = {}) => { event.isTrusted ??= true; for (const act of heard[type] ?? []) act(event); };
    const pass = (ms) => {
      for (const end = now + ms; ;) {
        waits.sort((a, b) => a.at - b.at);
        if (!waits.length || waits[0].at > end) { now = end; return; }
        const next = waits.shift();
        now = Math.max(now, next.at);
        next.act();
      }
    };
    const port = { postMessage: (text) => { for (const word of text.split('\0')) { const [first, name, , json] = word.split('\n'); said.push(first[0] === 'm' ? JSON.parse(json) : first[0]); } } };
    // Another world than the anchor's asks for the token, and has it in the same turn.
    const document = { addEventListener: (type, act) => { if (type === 'o') document.offered = act; }, removeEventListener() {}, dispatchEvent: ({ type }) => { if (type === 'a') document.offered({ detail: 'b'.repeat(32) }); } };
    const world = {
      globalThis: { port }, document, navigation: { addEventListener: hear }, addEventListener: hear, CustomEvent: class { constructor(type) { this.type = type; } }, crypto: { getRandomValues: (bytes) => bytes },
      fetch: (url) => { fetched.push(url); return url === 'blob:broken' ? Promise.reject(Error(url)) : Promise.resolve({ headers: { get: () => String(sizes[url] ?? 1) }, body: { cancel: () => { cancelled.push(url); } } }); },
      setTimeout: (act, ms) => { waits.push({ id: ++number, at: now + ms, act }); return number; }, clearTimeout: (id) => { waits = waits.filter((wait) => wait.id !== id); },
    };
    Date.now = () => now;
    world.globalThis.navigation = world.navigation;
    new Function(...Object.keys(world), SCRIPT)(...Object.values(world));
    const say = (word) => world.globalThis.webkit.messageHandlers.plainPress.postMessage(word);
    const since = (act) => { said.length = 0; act(); return said.join(); };
    """

    def bridge(self, steps, wake=""):
        text = self.read("bridge.js")
        for slot, value in {"object": '"port"', "asks": '""', "offers": '""', "token_asks": '"a"', "token_offers": '"o"', "others": "{}", "wake": json.dumps(wake), "handlers": '{"plainPress":false}'}.items():
            text = text.replace("{{%s}}" % slot, value)
        path = Path(self.folder.name, "bridge-case.js")
        path.write_text(f"const SCRIPT = {json.dumps(text)};\n{self.BRIDGE}\nPromise.resolve().then(() => {{ {steps} }}).then(() => print_(JSON.stringify(checks)));")
        done = subprocess.run([*tool.javascript(), str(path)], capture_output=True, text=True, timeout=30)
        self.assertEqual(done.stdout.strip(), "[]", done.stderr)

    def test_a_page_that_loses_the_keys_as_it_goes_says_nothing(self):
        # The browser has the next page already when it takes the keys: a word now is lost, and the page is thrown out of the cache for Back.
        self.bridge("""
        check('it speaks', since(() => say('field')), 'field');
        check('it goes to sleep', since(() => { fire('blur'); say('noField'); pass(20); fire('pagehide', { persisted: true }); pass(1000); }), '');
        check('it comes back', since(() => { fire('pageshow', { persisted: true }); pass(1000); }), 'h');
        check('and speaks at once', since(() => say('field')), 'field');
        """)

    def test_a_page_that_loses_the_keys_and_stays_tells_all_in_its_order(self):
        self.bridge("""
        const words = () => { fire('blur'); say('noField'); say('more'); };
        check('at first nothing', since(words), '');
        check('then all', since(() => pass(100)), 'noField,more');
        check('and at once again', since(() => say('field')), 'field');
        check('the next field does not wait', since(() => { words(); fire('focusin'); say('field'); }), 'noField,more,field');
        check('nothing comes twice', since(() => pass(1000)), '');
        check('nor does a page that sets out: the next one is not there yet', since(() => { words(); fire('navigate', { destination: { url: 'https://a.com/' } }); say('setsOut'); }), 'noField,more,setsOut');
        check('a page that the browser does not keep ends with all of it', since(() => { words(); fire('pagehide', { persisted: false }); }), 'noField,more,b');
        """)

    def test_what_waited_as_a_page_went_never_comes_after_its_return(self):
        # A finger may be in the next field at once: a late "no field" would take it away from the person.
        self.bridge("""
        check('it goes', since(() => { fire('blur'); say('noField'); pass(5); fire('pagehide', { persisted: true }); }), '');
        check('it is back, and a finger is in the next field', since(() => { fire('pageshow', { persisted: true }); fire('focusin'); say('field'); pass(1000); }), 'h,field');
        check('a loss after the return is told before the next field', since(() => { fire('blur'); say('noField'); pass(99); fire('focusin'); say('field'); pass(1000); }), 'noField,field');
        """)

    def test_a_page_cannot_hold_its_words_back(self):
        self.bridge("""
        check('its own event', since(() => { fire('blur', { isTrusted: false }); say('noField'); }), 'noField');
        fire('blur');
        check('or let them go', since(() => { say('noField'); fire('focusin', { isTrusted: false }); fire('navigate', { isTrusted: false }); }), '');
        check('one wait for two losses', since(() => { pass(60); fire('blur'); pass(40); }), 'noField');
        """)

    def test_a_link_names_the_file_of_its_address_once_and_for_a_while(self):
        self.bridge("""
        const click = (url, downloadRequest, more = {}) => fire('navigate', { destination: { url }, downloadRequest, ...more });
        const name = (url, asked = Date.now()) => world.globalThis.__plain.linkName(url.length + ' ' + (url.length <= 4096 ? url : url.slice(0, 2048) + url.slice(-2048)), asked);
        click('https://a.com/1', 'one.txt');
        check('another address', name('https://a.com/2'), false);
        check('its own', name('https://a.com/1'), 'one.txt');
        check('once', name('https://a.com/1'), false);
        click('https://a.com/1', 'first'); click('https://a.com/1', 'second');
        check('two clicks in their order', [name('https://a.com/1'), name('https://a.com/1')], 'first,second');
        const refused = { defaultPrevented: false };
        fire('navigate', Object.assign(refused, { destination: { url: 'https://a.com/1' }, downloadRequest: 'refused' }));
        refused.defaultPrevented = true;
        check('the page refused it after we heard', name('https://a.com/1'), false);
        const asked = Date.now();
        pass(1500);
        click('https://a.com/1', 'next');
        check('a question from before the click', name('https://a.com/1', asked), false);
        check('takes nothing', name('https://a.com/1'), 'next');
        click('https://a.com/1', 'made up', { isTrusted: false });
        check('an event of the page itself', name('https://a.com/1'), false);
        click('https://a.com/1', null);
        check('a link without a name', name('https://a.com/1'), false);
        click('https://a.com/1', '');
        check('an empty name is one', name('https://a.com/1') === '', true);
        click('https://a.com/1', 'late');
        pass(29999);
        check('a slow server', name('https://a.com/1'), 'late');
        click('https://a.com/1', 'late');
        pass(30000);
        check('too late', name('https://a.com/1'), false);
        for (let i = 0; i < 65; i++) click('https://a.com/' + i, 'n' + i);
        check('no more than 64', [name('https://a.com/0'), name('https://a.com/1'), name('https://a.com/64')], 'false,n1,n64');
        const long = 'data:,' + 'a'.repeat(5000) + 'b';
        click(long, 'x'.repeat(5000) + '.txt');
        check('another long one', name(long.slice(0, -1) + 'c'), false);
        check('a long name keeps its ending', name(long), 'x'.repeat(2048) + 'x'.repeat(2044) + '.txt');
        """)

    def test_the_page_goes_once_more_as_it_set_out(self):
        self.bridge("""
        const went = [];
        world.globalThis.location = { assign: (url) => went.push('assign ' + url), replace: (url) => went.push('replace ' + url) };
        globalThis.location = world.globalThis.location;
        globalThis.Element = class { getAttribute(name) { return this.says[name] ?? null; } };
        document.createElement = (name) => ({ click() { went.push(`${this.target} ${this.referrerPolicy} ${this.href}`); }, remove() { went.push('no ' + name); } });
        document.head = { append: ({ name, content }) => went.push(`${name} ${content}`) };
        const by = (says, more = {}) => Object.assign(new Element(), { says, localName: 'a', ...more });
        const goes = (sourceElement, more = {}) => {
          went.length = 0;
          fire('navigate', { destination: { url: 'http://a.com/' }, navigationType: 'push', sourceElement, ...more });
          world.globalThis.__plain.goes('https://a.com/', 'http://a.com/', now, Infinity);
          return went;
        };
        check('a script', goes(null), 'assign https://a.com/');
        check('in the place of its page', goes(null, { navigationType: 'replace' }), 'replace https://a.com/');
        check('there as its page says', goes(by({ referrerpolicy: 'origin' }), { navigationType: 'replace' }), 'replace https://a.com/');
        check('there as its link says', goes(by({ rel: 'noreferrer' }), { navigationType: 'replace' }), 'referrer no-referrer,replace https://a.com/,no meta');
        check('a link', goes(by({ rel: 'noopener' })), 'assign https://a.com/');
        check('that names nobody', goes(by({ rel: 'NoOpener noReferrer', referrerpolicy: 'origin' })), '_self no-referrer https://a.com/');
        const policies = ['no-referrer', 'same-origin', 'strict-origin', 'origin', 'Unsafe-URL ', 'no-referrer-when-downgrade', 'nonsense'];
        check('by its policy', policies.map((referrerpolicy) => goes(by({ referrerpolicy }))[0].split(' ').slice(0, -1).join(' ')),
          '_self no-referrer,_self same-origin,_self strict-origin,_self strict-origin,_self strict-origin-when-cross-origin,_self strict-origin-when-cross-origin,assign');
        check('a form, by its button', goes(by({}, { localName: 'button', form: by({ rel: 'noreferrer' }, { localName: 'form', getAttribute: 'a field' }) })), '_self no-referrer https://a.com/');
        went.length = 0;
        world.globalThis.__plain.goes('https://b.com/', 'http://b.com/', now, Infinity);
        check('one that nobody saw', went, '_self no-referrer https://b.com/');
        check('too late', world.globalThis.__plain.goes('https://a.com/', 'http://a.com/', now, now), false);
        goes(null);
        fire('navigate', { destination: { url: 'https://a.com/' }, sourceElement: null });
        went.length = 0;
        world.globalThis.__plain.goes('http://a.com/', 'http://a.com/', now, Infinity);
        check('and back from there', went, 'assign http://a.com/');
        const again = () => { went.length = 0; return [world.globalThis.__plain.goes('https://a.com/', 'http://a.com/', now, Infinity), ...went]; };
        const sets = (url, more = {}) => fire('navigate', { destination: { url }, sourceElement: null, ...more });
        sets('http://a.com/#here', { destination: { url: 'http://a.com/#here', sameDocument: true } });
        sets('http://a.com/file', { downloadRequest: 'a.bin' });
        sets('mailto:a@a.com');
        sets('http://c.com/', { defaultPrevented: true });
        check('what leaves it as it is', again(), 'true,assign https://a.com/');
        sets('http://c.com/');
        check('it has set out for elsewhere', again(), '0');
        pass(30000);
        sets('http://a.com/');
        sets('http://a.com/', { navigationType: 'reload' });
        check('it loads itself anew', again(), '0');
        pass(30000);
        sets('http://a.com/');
        sets('http://a.com/', { formData: {} });
        check('it sends a form there', again(), '0');
        pass(30000);
        sets('http://a.com/');
        const { assign } = location;
        location.assign = (url) => { assign(url); sets(url, { defaultPrevented: true }); };
        check('it refuses the second time', again(), '0,assign https://a.com/');
        location.assign = assign;
        const before = now;
        fire('pagehide', { persisted: true });
        fire('pageshow', { persisted: true });
        check('told before it went to sleep', world.globalThis.__plain.goes('https://a.com/', 'http://a.com/', before, Infinity), false);
        pass(1);
        check('and after', again(), 'true,assign https://a.com/');
        pass(30000);
        check('long ago', again(), 'true,_self no-referrer https://a.com/');
        """)

    MADE = """
        const click = (url, more = {}) => fire('navigate', { destination: { url }, downloadRequest: 'a.bin', ...more });
        const file = (url) => world.globalThis.__plain.file(url);
        const blob = (number) => 'blob:https://a.com/' + number;
        const settles = async () => { for (let i = 0; i < 5; i++) await null; };
    """

    def test_a_file_that_the_page_made_is_held_from_the_click(self):
        self.bridge(self.MADE + """
        click(blob(1));
        check('asked for in the same turn', fetched, blob(1));
        check('it says so', [1, 2].map((i) => world.globalThis.__plain.holds(blob(i))), 'true,false');
        check('held', file(blob(1)) !== undefined, true);
        check('not any more', world.globalThis.__plain.holds(blob(1)), false);
        check('once', file(blob(1)), undefined);
        click(blob(1)); click(blob(1));
        check('each click has its own', [file(blob(1)), file(blob(1)), file(blob(1))].map((one) => one !== undefined), 'true,true,false');
        click(blob(3), { downloadRequest: null });
        check('the page goes to it', file(blob(3)) !== undefined, true);
        """)

    def test_a_click_on_any_other_link_only_has_its_address_looked_at(self):
        self.bridge(self.MADE + """
        for (const url of ['https://a.com/1', 'http://a.com/blob:1', 'data:,blob:', 'about:blank', 'https://a.com/' + 'x'.repeat(100000)]) for (const downloadRequest of [null, 'a.bin']) click(url, { downloadRequest });
        click(blob(1), { isTrusted: false });
        check('nothing is asked for', fetched.length, 0);
        check('no timer waits', waits.length, 0);
        check('nothing is held', [file('https://a.com/1'), file(blob(1))], ',');
        """)

    def test_what_is_held_is_let_go(self):
        self.bridge(self.MADE + """
        click(blob(1));
        pass(29999);
        click(blob(1));
        pass(1);
        check('nobody asked for it', file(blob(1)) !== undefined, true);
        check('a second click has its own time', file(blob(1)), undefined);
        return settles().then(() => {
          check('its answer is given back to the browser', cancelled, blob(1));
          click(blob(2)); click('blob:broken');
          return settles();
        }).then(() => {
          check('one that failed is not held', file('blob:broken'), undefined);
          fire('pagehide', { persisted: true });
          check('it goes with its page', file(blob(2)), undefined);
          return settles();
        }).then(() => {
          check('and its answer too', cancelled, [blob(1), blob(2)]);
          pass(60000);
          check('no timer is left', waits.length, 0);
        });
        """)

    def test_a_page_cannot_have_more_held_than_the_limit(self):
        most = 256 << 20
        self.bridge(self.MADE + """
        for (let i = 0; i < 1000; i++) click(blob(i));
        check('a thousand in one turn', fetched.length, 64);
        check('the first ones, which the app asks for first', [0, 63, 64].map((i) => file(blob(i)) !== undefined), 'true,true,false');
        pass(30000);
        sizes[blob('whole')] = %(most)d * 3; sizes[blob('beside')] = %(most)d; sizes[blob('more')] = 1;
        click(blob('beside'));
        return settles().then(() => { click(blob('whole')); return settles(); }).then(() => { click(blob('more')); return settles(); }).then(() => {
          check('one file of any size, and the limit beside it', ['beside', 'whole', 'more'].map((i) => file(blob(i)) !== undefined), 'true,true,false');
          for (let i = 0; i < 6; i++) { sizes[blob('q' + i)] = %(most)d / 4; click(blob('q' + i)); }
          return settles();
        }).then(() => check('the largest, and no more than the limit beside it', [0, 1, 2, 3, 4, 5].map((i) => file(blob('q' + i)) !== undefined), 'true,true,true,true,true,false'));
        """ % {"most": most})

    # The body of a call of `blob.js`, over files of a page whose addresses are in `there`.
    def blob(self, steps):
        path = Path(self.folder.name, "blob-case.js")
        path.write_text(f"""const BODY = {json.dumps(self.read("blob.js"))};
        const print_ = globalThis.print || ((text) => console.log(text));
        const checks = [], check = (what, is, right) => {{ if (String(is) !== String(right)) checks.push(`${{what}}: ${{is}}, not ${{right}}`); }};
        const there = new Map(), read = [], goes = [];
        globalThis.addEventListener = (type, act) => {{ goes.push(act); }};
        globalThis.btoa = (text) => text;
        const made = (size) => ({{ size, type: 'a/b', slice: (from, to) => ({{ arrayBuffer: async () => new Uint8Array(Math.max(0, Math.min(to, size) - from)).buffer }}) }});
        const fetch = async (url) => {{ if (!there.has(url)) throw Error('gone'); const size = there.get(url); return {{ headers: {{ get: (name) => (name === 'Content-Length' ? size : 'a/b') }}, body: {{ cancel() {{}} }}, blob: async () => {{ read.push(url); return made(size); }} }}; }};
        const Call = Object.getPrototypeOf(async () => {{}}).constructor;
        const call = (step, url, id, from = 0) => new Call('step', 'url', 'id', 'from', 'count', 'most', 'fetch', BODY)(step, url, id, from, 10, 100, fetch);
        const held = () => [...globalThis.__plainFiles.values()].map((file) => file?.size ?? file);
        (async () => {{ {steps} }})().then(() => print_(JSON.stringify(checks)), (error) => print_(String(error && error.stack || error)));""")
        done = subprocess.run([*tool.javascript(), str(path)], capture_output=True, text=True, timeout=30)
        self.assertEqual(done.stdout.strip(), "[]", done.stderr)

    def test_a_page_s_own_file_is_let_go_at_its_end(self):
        self.blob("""
        there.set('one', 25);
        check('its size', (await call('open', 'one', 1)).size, 25);
        check('held', held(), 25);
        there.clear();
        check('without its address', [(await call('read', 'one', 1)).length, (await call('read', 'one', 1, 20)).length], '10,5');
        await call('close', 'one', 1);
        check('closed', held().length, 0);
        check('one that fails', await call('open', 'two', 2).catch((error) => error.message), 'gone');
        check('leaves nothing', held().length, 0);
        there.set('three', 5);
        const opening = call('open', 'three', 3);
        await call('close', 'three', 3);
        check('closed before it came', [await opening, held().length], ',0');
        await call('open', 'three', 4);
        goes.forEach((act) => act());
        check('the page goes', held().length, 0);
        """)

    def test_a_page_s_own_files_wait_within_the_limit(self):
        self.blob("""
        for (let i = 0; i < 1000; i++) there.set('u' + i, 30);
        const sizes = await Promise.all([...Array(1000).keys()].map((i) => call('open', 'u' + i, i)));
        check('each has its size', sizes.every(({ size, type }) => size === 30 && type === 'a/b'), true);
        check('one and the limit beside it are held, and the others only by address', [read.length, held().filter((one) => one === 30).length], '4,4');
        check('which is asked when its turn comes', (await call('read', 'u999', 999)).length, 10);
        there.delete('u998');
        check('or is gone', await call('read', 'u998', 998).catch((error) => error.message), 'gone');
        for (let i = 0; i < 1000; i++) await call('close', 'u' + i, i);
        there.set('large', 1000);
        await call('open', 'large', 'large');
        check('one of any size', held(), 1000);
        there.set('small', 100);
        await call('open', 'small', 'small');
        there.clear();
        check('and another beside it, also when the page lets go of both', [held(), (await call('read', 'small', 'small')).length], '1000,100,10');
        """)

    def test_only_the_world_that_the_app_asks_remembers_names(self):
        steps = """
        fire('navigate', { destination: { url: 'https://a.com/1' }, downloadRequest: 'one.txt' });
        check('its name', world.globalThis.__plain.linkName('15 https://a.com/1', Date.now()), %s);
        """
        self.bridge(steps % "'one.txt'")
        self.bridge(steps % "false", wake="up")

    # A page with a clock of its own: timers and idle moments come when the time is moved on, and each look at a style is counted.
    GROUND = r"""
    const print_ = globalThis.print || ((text) => console.log(text));
    const checks = [], check = (what, is, right) => { if (String(is) !== String(right)) checks.push(`${what}: ${is}, not ${right}`); };
    let now = 0, waits = [], looks = 0, told = 0, meta = null, pens = 0;
    const heard = {}, said = [], watched = [], observers = [];
    const hear = (type, act) => { (heard[type] ??= []).push(act); };
    const fire = (type, event = {}) => { for (const act of heard[type] ?? []) act(event); };
    const later = (act, ms) => { waits.push([now + ms, act]); };
    const pass = (ms) => {
      for (const end = now + ms; ;) {
        waits.sort((a, b) => a[0] - b[0]);
        if (!waits.length || waits[0][0] > end) { now = end; return; }
        const [at, act] = waits.shift();
        now = Math.max(now, at);
        act();
      }
    };
    const element = (backgroundColor, colorScheme = 'normal') => ({ style: { backgroundColor, colorScheme } });
    const CLEAR = 'rgba(0, 0, 0, 0)', html = element(CLEAR), body = element(CLEAR), night = { matches: false, addEventListener: (_, act) => hear('night', act) };
    const document = { documentElement: html, body, querySelector: () => meta && { content: meta }, addEventListener: hear };
    const world = {
      document, matchMedia: () => night, addEventListener: hear, performance: { now: () => now }, setTimeout: later, requestIdleCallback: (act) => later(act, 5),
      getComputedStyle: (of) => { looks++; return of.style; },
      webkit: { messageHandlers: { plainGround: { postMessage: (color) => { said.push(color); } } } },
      MutationObserver: class { constructor(act) { this.act = act; observers.push(this); } disconnect() { watched.length = 0; } observe(target) { watched.push(target); } },
      PerformanceObserver: class { constructor(act) { hear('paint', act); } observe() {} },
      OffscreenCanvas: class { getContext() { pens++; const fills = []; return { fillRect() { fills.push(this.fillStyle); }, getImageData: () => ({ data: fills.at(-1) === 'oklch(0.2 0 0)' ? [22, 22, 22, 255] : [1, 1, 1, 255] }) }; } },
    };
    const changed = (target) => { if (watched.includes(target)) { told++; observers[0].act(); } };
    new Function(...Object.keys(world), SCRIPT)(...Object.values(world));
    const shows = (root, own, more = {}) => {
      html.style = { backgroundColor: root, colorScheme: more.scheme ?? 'normal' };
      body.style = { backgroundColor: own };
      meta = more.meta ?? null;
      night.matches = more.night ?? false;
      changed(html);
      pass(1000);
      return said.at(-1);
    };
    """

    HIDE = r"""
    const print_ = globalThis.print || ((text) => console.log(text)), checks = [], settle = () => new Promise((done) => { let turns = 20; const turn = () => (turns-- ? Promise.resolve().then(turn) : done()); turn(); });
    const check = (what, found, wanted) => { if (JSON.stringify(found) !== JSON.stringify(wanted)) checks.push(`${what}: ${JSON.stringify(found)}, not ${JSON.stringify(wanted)}`); };
    class Element { constructor(names = {}, below = []) { Object.assign(this, { nodeType: 1, names, below }); } getAttribute(name) { return this.names[name] ?? null; } querySelectorAll() { return this.below; } }
    const open = (address, more = {}) => {
      const asked = [], heard = {}, frames = [], observers = [], root = new Element({}, more.elements ?? []);
      const at = { asked, root, answers: more.answers ?? { selectors: [], names: true }, fails: more.fails ?? false };
      const document = at.document = { contentType: more.type ?? 'text/html', documentElement: root, adoptedStyleSheets: [], querySelector: () => at.content ?? null };
      const world = {
        document, Element, location: { href: address, protocol: address.slice(0, address.indexOf(':') + 1), ancestorOrigins: more.around ?? [] }, addEventListener: (type, act) => { heard[type] = act; },
        requestAnimationFrame: (act) => { frames.push(act); }, CSSStyleSheet: class { cssRules = []; insertRule(rule) { if (rule.startsWith('bad')) throw new Error(rule); this.cssRules.push(rule); } },
        MutationObserver: class { constructor(act) { this.act = act; } observe() { observers.push(this); } disconnect() { observers.splice(observers.indexOf(this), 1); } },
        webkit: { messageHandlers: { plainHide: { postMessage: (question) => { asked.push(question); const fails = at.fails, answers = at.answers; return (at.waits ?? Promise.resolve()).then(() => { if (fails) throw new Error('gone'); return answers; }); } } } },
      };
      at.changes = async (...changes) => { for (const one of [...observers]) one.act(changes); await settle(); };
      at.adds = (...nodes) => at.changes({ type: 'childList', addedNodes: nodes });
      at.picture = async () => { for (const act of frames.splice(0)) act(); await settle(); };
      at.fires = async (type, event = {}) => { heard[type]({ isTrusted: true, ...event }); await settle(); };
      at.back = (event = {}) => at.fires('pageshow', { persisted: true, ...event });
      at.rules = () => document.adoptedStyleSheets.flatMap((one) => one.cssRules ?? []);
      new Function(...Object.keys(world), SCRIPT)(...Object.values(world));
      return at;
    };
    """

    def hide(self, steps):
        path = Path(self.folder.name, "hide-case.js")
        path.write_text(f"const SCRIPT = {json.dumps(self.read('scripts/hide.js'))};\n{self.HIDE}\n(async () => {{\n{steps}\n}})().catch((error) => checks.push(String(error))).then(() => print_(JSON.stringify(checks)));")
        done = subprocess.run([*tool.javascript(), str(path)], capture_output=True, text=True, timeout=30)
        self.assertEqual(done.stdout.strip(), "[]", done.stderr)

    def test_who_asks_what_to_hide(self):
        self.hide("""
        for (const [what, at, asks] of [
          ['a page', open('https://a.com/b'), [['https://a.com/b']]],
          ['XHTML', open('http://a.com/', { type: 'application/xhtml+xml' }), [['http://a.com/']]],
          ['what the blocker stopped', open('https://ad.com/', { type: 'text/plain' }), []],
          ['a picture', open('https://a.com/b.png', { type: 'image/png' }), []],
          ['a file', open('file:///a.html'), []],
          ['an empty frame', open('about:blank', { around: ['https://a.com'] }), []],
          ['a window without a page', open('about:blank'), []],
        ]) { await settle(); check(what, at.asked, asks); }
        for (const [address, around, asks] of [['about:srcdoc', ['https://a.com', 'https://top.com'], [['https://a.com']]], ['about:blank', ['https://a.com'], [['https://a.com']]], ['about:srcdoc', ['null'], []]]) {
          const at = open(address, { around });
          await at.adds(at.root);
          check(address + ' has its root alone', at.asked, []);
          at.content = new Element();
          await at.adds(at.content);
          await at.adds(at.content);
          check(address + ' with content, in ' + around, at.asked, asks);
        }
        """)

    def test_each_name_is_asked_for_once(self):
        self.hide("""
        const form = new Element({ id: 'sent', class: ' ad  box\\n' });
        form.id = form.classList = new Element();
        const at = open('https://a.com/', { elements: [form, new Element({ class: 'ad' }), new Element()], answers: { selectors: ['bad', '.ad'], names: true } });
        await settle();
        check('at the load', at.asked, [['https://a.com/'], ['https://a.com/', ['ad', 'box'], ['sent']]]);
        check('a selector that cannot be read', at.rules(), ['.ad{display:none!important}', '.ad{display:none!important}']);
        await at.adds(new Element({ class: 'box' }), { nodeType: 3 });
        await at.picture();
        check('nothing new', at.asked.length, 2);
        await at.adds(new Element({ class: 'late' }, [new Element({ id: 'below' })]));
        await at.changes({ type: 'attributes', target: new Element({ class: 'box changed' }) });
        check('before the next picture', at.asked.length, 2);
        await at.picture();
        check('with it', at.asked[2], ['https://a.com/', ['late', 'changed'], ['below']]);
        await at.adds(...Array.from({ length: 1201 }, (_, n) => new Element({ class: 'n' + n })));
        for (let n = 0; n < 5; n++) await at.picture();
        check('many', at.asked.slice(3).map((one) => one[1].length), [500, 500, 201]);
        const still = open('https://a.com/', { elements: [form], answers: { selectors: ['#a'], names: false } });
        await settle();
        check('a page with its own rules alone', [still.asked.length, still.rules()], [1, ['#a{display:none!important}']]);
        still.document.adoptedStyleSheets = [];
        await still.fires('load');
        check('its sheet is there again once the page is', still.rules(), ['#a{display:none!important}']);
        """)

    def test_a_page_that_makes_names_without_an_end(self):
        most = tool.numbers(ROOT)["hide_most"]
        self.hide(f"const MOST = {most};" + """
        let go;
        const at = open('https://a.com/', { answers: { selectors: ['.ad'], names: true } });
        await settle();
        at.waits = new Promise((done) => { go = done; });
        await at.adds(...Array.from({ length: 1201 }, (_, n) => new Element({ class: 'n' + n })));
        for (let n = 0; n < 5; n++) { await at.picture(); await at.adds(new Element({ class: 'm' + n })); }
        check('one question at a time', at.asked.slice(1).map((one) => one[1].length), [500]);
        at.waits = null;
        go();
        await settle();
        for (let n = 0; n < 5; n++) await at.picture();
        check('and then the next', at.asked.slice(1).map((one) => one[1].length), [500, 500, 206]);
        await at.adds(new Element({ class: 'x'.repeat(1025) + ' ' + 'y'.repeat(1024) }));
        await at.picture();
        check('a name that no rule can have', at.asked.at(-1)[1].map((name) => name.length), [1024]);
        for (let n = 0; n < MOST; n += 1000) await at.adds(new Element({ class: Array.from({ length: 1000 }, (_, i) => `k${n + i}`).join(' ') }));
        for (let n = 0; n < MOST / 500 + 5; n++) await at.picture();
        check('the most', new Set(at.asked.slice(1).flatMap((one) => one[1])).size, MOST);
        check('what is hidden stays', at.document.adoptedStyleSheets.length, 1);
        """)

    def test_a_question_that_gets_no_answer_stops_nobody(self):
        self.hide("""
        const at = open('https://a.com/', { answers: { selectors: [], names: true } });
        await settle();
        at.fails = true;
        await at.adds(...Array.from({ length: 700 }, (_, n) => new Element({ class: 'n' + n })));
        for (let n = 0; n < 5; n++) await at.picture();
        check('not again by itself', at.asked.length, 2);
        at.fails = false;
        await at.adds(new Element({ class: 'late' }));
        await at.picture();
        check('the others go first', [at.asked[2][1][0], at.asked[2][1].length], ['n500', 500]);
        await at.picture();
        check('and all of them have gone', new Set(at.asked.slice(2).flatMap((one) => one[1])).size, 701);
        """)

    def test_a_page_that_says_it_is_back(self):
        self.hide("""
        const at = open('https://a.com/', { fails: true });
        await settle();
        for (let n = 0; n < 5; n++) await at.back({ isTrusted: false });
        check('by itself', at.asked.length, 1);
        await at.back({ persisted: false });
        check('at its first show', at.asked.length, 1);
        await at.back();
        check('the engine', at.asked.length, 2);
        """)

    def test_a_page_that_comes_back_or_changes_its_sheets(self):
        self.hide("""
        const at = open('https://a.com/', { elements: [new Element({ class: 'ad' })], fails: true });
        await settle();
        check('it went before the answer', at.asked.length, 1);
        await at.back();
        at.fails = false;
        at.answers = { selectors: ['.ad'], names: true };
        await at.back();
        check('it asks anew', at.asked.slice(2), [['https://a.com/'], ['https://a.com/', ['ad'], []]]);
        at.fails = true;
        await at.adds(new Element({ class: 'late' }));
        await at.picture();
        at.fails = false;
        await at.back();
        await at.picture();
        check('names without an answer', at.asked.slice(4).map((one) => one[1]), [['late'], ['late']]);
        await at.back();
        await at.picture();
        check('nothing is open', at.asked.length, 6);
        let returns = 0;
        for (let n = 0; n < 20; n++) {
          at.document.adoptedStyleSheets = [{}];
          await at.changes();
          returns += at.document.adoptedStyleSheets.length - 1;
        }
        check('the sheet comes back', returns, 10);
        """)

    def ground(self, steps):
        path = Path(self.folder.name, "ground-case.js")
        path.write_text(f"const SCRIPT = {json.dumps(self.read('scripts/ground.js'))};\n{self.GROUND}\n{steps}\nprint_(JSON.stringify(checks));")
        done = subprocess.run([*tool.javascript(), str(path)], capture_output=True, text=True, timeout=30)
        self.assertEqual(done.stdout.strip(), "[]", done.stderr)

    def test_the_ground_is_what_is_drawn(self):
        self.ground("""
        fire('DOMContentLoaded');
        pass(5);
        check('an empty page', said, '#ffffff');
        check('the body', shows(CLEAR, 'rgb(17, 24, 39)'), '#111827');
        check('the body lies on the root', shows('rgb(255, 255, 255)', 'rgb(1, 2, 3)'), '#010203');
        check('the root alone', shows('rgb(4, 5, 6)', CLEAR), '#040506');
        check('half clear on white', shows(CLEAR, 'rgba(0, 0, 0, 0.5)'), '#808080');
        check('half clear on the root', shows('rgb(0, 0, 0)', 'rgba(255, 255, 255, 0.2)'), '#333333');
        check('hardly there', shows(CLEAR, 'rgba(0, 0, 0, 1e-7)'), '#ffffff');
        check('no pen for these', pens, 0);
        check('a colour written another way', shows(CLEAR, 'oklch(0.2 0 0)'), '#161616');
        shows(CLEAR, CLEAR);
        check('and again', shows(CLEAR, 'oklch(0.2 0 0)'), '#161616');
        check('one pen', pens, 1);
        """)

    def test_a_page_without_a_colour_has_that_of_its_scheme(self):
        self.ground("""
        fire('DOMContentLoaded');
        check('dark', shows(CLEAR, CLEAR, { scheme: 'dark' }), '#121212');
        check('both by day', shows(CLEAR, CLEAR, { scheme: 'light dark' }), '#ffffff');
        check('both by night', shows(CLEAR, CLEAR, { scheme: 'light dark', night: true }), '#121212');
        check('neither by night', shows(CLEAR, CLEAR, { night: true }), '#ffffff');
        check('by its head', shows(CLEAR, CLEAR, { meta: 'Dark' }), '#121212');
        check('the style wins', shows(CLEAR, CLEAR, { meta: 'dark', scheme: 'light' }), '#ffffff');
        """)

    def test_a_page_that_changes_at_every_frame_is_read_four_times_a_second(self):
        self.ground("""
        fire('DOMContentLoaded');
        pass(100);
        looks = said.length = told = 0;
        const began = now;
        for (let at = 0; at < 600; at++) {
          html.style.backgroundColor = `rgb(${at % 256}, 0, ${at >> 8})`;
          changed(html);
          pass(16);
        }
        // Ten seconds: the root is looked at twice each time, for its scheme and its colour, and the body once.
        check('looks', looks / 3 <= 1 + (now - began) / 250 && looks / 3 >= 30, true);
        check('words', said.length <= looks / 3, true);
        check('and hears one change for each look', told <= looks / 3 + 1, true);
        pass(300);
        check('the last one', said.at(-1), '#570002');
        const before = looks;
        pass(10000);
        check('then nothing', looks, before);
        """)

    def test_what_brings_another_look(self):
        self.ground("""
        fire('paint');
        pass(5);
        check('the first paint is enough', said, '#ffffff');
        const next = (what, act) => { html.style.backgroundColor = `rgb(0, 0, ${said.length})`; act(); pass(1000); check(what, said.at(-1), '#0000' + (said.length - 1).toString(16).padStart(2, '0')); };
        next('a change of the root', () => changed(html));
        next('a change of the body', () => changed(body));
        next('the end of the load', () => fire('load'));
        next('the night', () => fire('night'));
        next('a transition of the root', () => fire('transitionend', { target: html }));
        next('an animation of the body', () => fire('animationend', { target: body }));
        const other = element('rgb(9, 9, 9)');
        document.body = other;
        changed(html);
        pass(1000);
        check('another body', said.at(-1), '#090909');
        other.style.backgroundColor = 'rgb(8, 8, 8)';
        changed(other);
        pass(1000);
        check('is watched', said.at(-1), '#080808');
        const count = said.length, before = looks;
        fire('transitionend', { target: element(CLEAR) });
        pass(1000);
        check('others are none of its business', looks, before);
        changed(html);
        pass(1000);
        check('the same is not told twice', said.length, count);
        fire('pageshow', { persisted: false });
        pass(1000);
        check('nor when it is shown first', said.length, count);
        fire('pageshow', { persisted: true });
        pass(1000);
        check('but when it comes back', said.length, count + 1);
        """)

    # A page with a store and a scroll of its own.
    PLACE = r"""
    const print_ = globalThis.print || ((text) => console.log(text));
    const checks = [], check = (what, got, want) => { if (JSON.stringify(got) !== JSON.stringify(want)) checks.push(`${what}: ${JSON.stringify(got)}, not ${JSON.stringify(want)}`); };
    const heard = {}, said = [], fire = (type, event = {}) => [...(heard[type] ?? [])].forEach((act) => act({ isTrusted: true, target: page.document, ...event }));
    // As the engine does it: one that hears once is gone after any event, whoever sent it.
    const hear = (type, act, how) => { (heard[type] ??= []).push(how?.once ? function only(event) { dumb(type, only); act(event); } : act); };
    const dumb = (type, act) => { heard[type] = heard[type].filter((one) => one !== act); };
    let frames = [], waits = [];
    const frame = () => { const due = frames; frames = []; due.forEach((act) => act()); };
    const store = new Map();
    const page = {
      scrollX: 0, scrollY: 0, innerHeight: 800, location: { href: 'https://a.example/long' },
      document: { documentElement: { scrollHeight: 5000 }, visibilityState: 'visible', addEventListener: hear, removeEventListener: dumb }, addEventListener: hear, removeEventListener: dumb,
      sessionStorage: { get length() { return store.size; }, key: (at) => [...store.keys()][at], getItem: (name) => store.get(name) ?? null, setItem: (name, value) => { store.set(name, value); } },
      scrollTo(x, y) { page.scrollX = x; page.scrollY = Math.min(y, page.document.documentElement.scrollHeight - 800); }, requestAnimationFrame: (act) => { frames.push(act); }, setTimeout: (act) => { waits.push(act); },
      webkit: { messageHandlers: { plainPlace: { postMessage: (told) => { said.push(told); } } } },
    };
    page.window = page.top = page;
    const run = (script) => new Function('page', `with (page) { ${script} }`)(page);
    const brings = (kept) => run(KEPT.replace('{{kept}}', JSON.stringify(kept)));
    """

    def place(self, steps):
        path = Path(self.folder.name, "place-case.js")
        path.write_text(f"const PLACE = {json.dumps(self.read('scripts/place.js'))}, KEPT = {json.dumps(self.read('kept.js'))};\n{self.PLACE}\n{steps}\nprint_(JSON.stringify(checks));")
        done = subprocess.run([*tool.javascript(), str(path)], capture_output=True, text=True, timeout=30)
        self.assertEqual(done.stdout.strip(), "[]", done.stderr)

    def test_what_a_page_tells_of_its_place(self):
        self.place("""
        run(PLACE);
        store.set('a', '1');
        page.scrollY = 1200.5;
        fire('scrollend');
        check('at rest', said, [[0, 1200.5, 5000]]);
        fire('scrollend');
        fire('scrollend', { isTrusted: false });
        page.scrollY = 1300;
        fire('scrollend', { isTrusted: false });
        fire('scrollend', { target: {} });
        fire('visibilitychange');
        check('nothing of the page itself, nor of a list in it', said.length, 1);
        page.document.visibilityState = 'hidden';
        fire('visibilitychange');
        check('out of sight', said.at(-1), [0, 1300, 5000, [['a', '1']]]);
        store.set('__proto__', '2');
        check('when it is asked', globalThis.__plainPlace()[3], [['a', '1'], ['__proto__', '2']]);
        fire('pagehide');
        fire('visibilitychange');
        check('nothing at its end', said.length, 2);
        store.set('b', 'x'.repeat(1 << 20));
        check('too much is nothing', globalThis.__plainPlace()[3], []);
        Object.defineProperty(page, 'sessionStorage', { get() { throw new Error('no site'); } });
        check('a page without a site', globalThis.__plainPlace()[3], []);
        const count = said.length;
        fire('pageshow', { persisted: false });
        check('shown first', said.length, count);
        fire('pageshow', { persisted: true });
        check('back from the cache', said.length, count + 1);
        fire('visibilitychange');
        check('and out of sight', said.length, count + 2);
        """)

    def test_a_page_gets_back_what_it_had(self):
        self.place("""
        page.document.documentElement.scrollHeight = 900;
        brings({ address: page.location.href, scroll: [0, 1200], storage: '[["a","1"],["b","2"]]' });
        check('the store before the page', [...store], [['a', '1'], ['b', '2']]);
        frame();
        check('not yet tall enough', page.scrollY, 0);
        page.document.documentElement.scrollHeight = 3000;
        frame();
        check('tall enough', page.scrollY, 1200);
        page.scrollY = 5;
        frame();
        fire('load');
        check('once', page.scrollY, 5);
        """)
        self.place("""
        page.innerHeight = 0;
        brings({ address: page.location.href, scroll: [0, 1200], storage: null });
        frame();
        fire('load');
        check('no size yet', page.scrollY, 0);
        page.innerHeight = 800;
        frame();
        check('with its size', page.scrollY, 1200);
        """)
        self.place("""
        store.set('a', 'own');
        brings({ address: page.location.href, scroll: null, storage: '[["a","1"]]' });
        fire('load');
        check('a store in use', [...store], [['a', 'own']]);
        """)
        self.place("""
        brings({ address: 'https://a.example/other', scroll: [0, 1200], storage: '[["a","1"]]' });
        fire('load');
        check('another page of the site gets nothing', [store.size, page.scrollY], [0, 0]);
        """)
        self.place("""
        page.document.documentElement.scrollHeight = 1000;
        brings({ address: page.location.href, scroll: [0, 1200], storage: null });
        fire('load');
        check('as far as it goes', page.scrollY, 200);
        page.document.documentElement.scrollHeight = 3000;
        frame();
        check('and on when it grows', page.scrollY, 1200);
        """)
        self.place("""
        page.document.documentElement.scrollHeight = 1000;
        brings({ address: page.location.href, scroll: [0, 1200], storage: null });
        fire('touchstart', { isTrusted: false });
        fire('touchstart');
        page.document.documentElement.scrollHeight = 3000;
        frame();
        fire('load');
        check('a finger ends it', page.scrollY, 0);
        """)
        self.place("""
        page.top = {};
        brings({ address: page.location.href, scroll: [0, 1200], storage: '[["a","1"]]' });
        check('a frame gets nothing', [store.size, page.scrollY], [0, 0]);
        """)

    # What the engine does for a listener: an object for each world, and a document that all of them share.
    BRIDGES = r"""
    const print_ = globalThis.print || ((text) => console.log(text));
    const checks = [], check = (what, isSo) => { if (!isSo) checks.push(what); };
    class CustomEvent { constructor(type, more = {}) { this.type = type; this.detail = more.detail; this.isTrusted = false; } }
    class PageTransitionEvent { constructor(type, persisted, isTrusted) { this.type = type; this.persisted_ = persisted; this.isTrusted = isTrusted; } get persisted() { return this.persisted_; } }
    class EventTarget {
      addEventListener(type, act, more) { (this.heard ??= []).push([type, act, more && more.once]); }
      removeEventListener(type, act) { this.heard = (this.heard ?? []).filter((one) => one[0] !== type || one[1] !== act); }
      dispatchEvent(event) { for (const [type, act, isOnce] of [...(this.heard ?? [])]) if (type === event.type) { if (isOnce) this.removeEventListener(type, act); act(event); } return true; }
    }
    let made = 0;
    const crypto = { getRandomValues: (array) => { made += 1; return array.map((_, at) => at + 144 + 16 * made); } };
    // The page's script makes its key first, then the bridge its token.
    const key = 'a0a1a2a3a4a5a6a7a8a9aaabacadaeaf', token = 'b0b1b2b3b4b5b6b7b8b9babbbcbdbebf', timers = [], clock = { time: 5000, now: () => clock.time };
    const setTimeout = (act) => timers.push(act), clearTimeout = () => {};
    const document = new EventTarget(), said = {};
    const port = (name) => { said[name] = []; return { postMessage(text) { if (this !== ports[name]) throw new Error('this'); said[name].push(text); } }; };
    const ports = {}, open = (name) => (ports[name] = port(name));
    // The page's script runs first, as in the app.
    const isolated = (handlers, window = new EventTarget(), { name = 'engine', others = {}, wake = '' } = {}) => {
      window['p' + name] = open(name);
      new Function('globalThis', 'document', 'addEventListener', 'CustomEvent', 'crypto', 'setTimeout', 'clearTimeout', 'Date',
        BRIDGE.replace('{{object}}', JSON.stringify('p' + name)).replace('{{token_asks}}', '"token asks"').replace('{{token_offers}}', '"token offers"')
          .replace('{{others}}', JSON.stringify(others)).replace('{{wake}}', JSON.stringify(wake)).replace('{{asks}}', '"asks"').replace('{{offers}}', '"offers"').replace('{{handlers}}', JSON.stringify(handlers)))(
        window, document, window.addEventListener.bind(window), CustomEvent, crypto, setTimeout, clearTimeout, clock);
      return window;
    };
    class Navigator { vibrate() { return true; } }
    const inPage = (scripts) => {
      const window = Object.assign(new EventTarget(), { ppage: open('page') });
      new Function('window', 'addEventListener', 'document', 'CustomEvent', 'EventTarget', 'crypto', 'Navigator',
        PAGE.replace('{{object}}', '"ppage"').replace('{{asks}}', '"asks"').replace('{{offers}}', '"offers"').replace('/*{{scripts}}*/', () => scripts))(window, window.addEventListener.bind(window), document, CustomEvent, EventTarget, crypto, Navigator);
      return window;
    };
    const turns = async () => { for (let i = 0; i < 20; i++) await null; };
    """

    def bridges(self, steps):
        text = f"const BRIDGE = {json.dumps(self.read('bridge.js'))}, PAGE = {json.dumps(self.read('page.js'))};\n{self.BRIDGES}\n(async () => {{\n{steps}\n}})()" \
               ".then(() => print_(JSON.stringify(checks)), (error) => print_(JSON.stringify(['threw ' + error])));"
        path = Path(self.folder.name, "case.js")
        path.write_text(text)
        done = subprocess.run([*tool.javascript(), str(path)], capture_output=True, text=True, timeout=30)
        self.assertEqual(done.stdout.strip(), "[]", done.stderr)

    def test_a_page_has_no_vibrate_as_in_webkit(self):
        self.bridges("""
        const navigator = new Navigator();
        check('it was there', 'vibrate' in navigator);
        inPage('');
        check('gone, not empty', !('vibrate' in navigator));""")

    def test_a_document_says_hello_once_with_what_its_scripts_say_first(self):
        self.bridges("""
        const page = inPage('');
        check('the page keeps no object', !('ppage' in page) && Object.keys(page).filter((name) => name !== 'heard').length === 0);
        const engine = isolated({ plainMedia: false });
        engine.webkit.messageHandlers.plainMedia.postMessage({ a: '\\0' });
        check('nothing yet', said.engine.length === 0);
        await turns();
        check('one trip ' + said.engine, said.engine.join() === 'h' + token + '\\n' + key + '\\0m' + token + '\\nplainMedia\\n\\n{"a":"\\\\u0000"}');
        engine.webkit.messageHandlers.plainMedia.postMessage(1);
        check('the next at once', said.engine[1] === 'm' + token + '\\nplainMedia\\n\\n1');
        check('nothing for a stranger', !engine.webkit.messageHandlers.plainTranslate);
        check('the page is silent until it is asked', said.page.length === 0);
        engine.__plain.ask('page');
        check('and says one thing', said.page.join() === 'h' + key);
        """)

    def test_a_view_without_a_script_in_the_pages_world(self):
        self.bridges("""
        const engine = isolated({});
        await turns();
        engine.__plain.ask('page');
        check('a hello without a key', said.engine.length === 1 && /^h[0-9a-f]{32}$/.test(said.engine[0]));
        """)

    def test_nobody_is_told_the_key_twice_and_no_page_gives_one_later(self):
        self.bridges("""
        inPage('');
        const engine = isolated({});
        let heard = null;
        document.addEventListener('offers', (event) => { heard = event.detail; });
        document.dispatchEvent(new CustomEvent('asks'));
        check('told again', heard === null);
        document.dispatchEvent(new CustomEvent('offers', { detail: 'f'.repeat(32) }));
        document.dispatchEvent(new CustomEvent('f'.repeat(32), { detail: 'p"https://forged.example/"\\n""' }));
        await turns();
        check('another key ' + said.engine, said.engine.join() === 'h' + token + '\\n' + key);
        """)

    def test_an_answer_of_the_app(self):
        self.bridges("""
        const engine = isolated({ plainTranslate: true }), handler = engine.webkit.messageHandlers.plainTranslate;
        const good = handler.postMessage('a'), bad = handler.postMessage('b'), late = handler.postMessage('c'), gone = handler.postMessage('d');
        await turns();
        ports.engine.onmessage({ data: '1\\n1\\n{"a":"\\\\n"}' });
        ports.engine.onmessage({ data: '2\\n0\\nno' });
        ports.engine.onmessage({ data: '77\\n1\\n1' });
        check('a value', (await good).a === '\\n');
        check('a refusal', await bad.then(() => false, (error) => error.message === 'no'));
        timers[2]();
        check('no answer', await late.then(() => false, (error) => error.message === 'no answer'));
        engine.dispatchEvent(new PageTransitionEvent('pagehide', false, true));
        check('the page went', await gone.then(() => false, () => true));
        """)

    def test_a_call(self):
        self.bridges("""
        inPage('');
        const engine = isolated({});
        const run = engine.__plain.run;
        await turns();
        check('a stale token', run('f'.repeat(32), 1, () => 1, []) === false);
        check('taken', run(token, 2, async (a, b) => a + b, [1, 2]) === true);
        run(token, 3, () => { throw new Error('no'); }, []);
        run(token, 4, () => undefined, []);
        run(token, 5, () => { const a = {}; a.a = a; return a; }, []);
        await turns();
        const answers = said.engine.slice(1).sort();
        check('a sum ' + answers, answers[0] === 'a' + token + '\\n2\\n1\\n3');
        check('a throw', answers[1] === 'a' + token + '\\n3\\n0\\n"no"');
        check('nothing', answers[2] === 'a' + token + '\\n4\\n1\\nnull');
        check('no JSON', answers[3].startsWith('a' + token + '\\n5\\n0\\n'));
        """)

    def test_only_the_browser_ends_and_brings_back_a_document(self):
        self.bridges("""
        const page = inPage(''), engine = isolated({});
        await turns();
        for (const [type, persisted] of [['pagehide', true], ['pageshow', true]]) engine.dispatchEvent(new PageTransitionEvent(type, persisted, false));
        check('a false event', said.engine.length === 1);
        engine.dispatchEvent(new PageTransitionEvent('pageshow', false, true));
        check('a first show', said.engine.length === 1);
        engine.dispatchEvent(new PageTransitionEvent('pagehide', true, true));
        engine.dispatchEvent(new PageTransitionEvent('pageshow', true, true));
        check('no word as it goes to sleep, and hello', said.engine.slice(1).join() === 'h' + token + '\\n' + key);
        engine.__plain.ask('page');
        engine.__plain.ask('page');
        check('the page answers each time', said.page.join() === 'h' + key + ',h' + key);
        engine.dispatchEvent(new PageTransitionEvent('pagehide', false, true));
        check('bye, when it ends', said.engine.length === 3 && said.engine[2] === 'b' + token);
        """)

    def test_no_other_script_of_a_world_finds_the_raw_object(self):
        self.bridges("""
        const window = isolated({ plainMedia: false });
        check('it is gone ' + Object.keys(window), !('pengine' in window));
        await turns();
        window.webkit.messageHandlers.plainMedia.postMessage(1);
        check('and still speaks', said.engine.length === 2);
        """)

    def test_a_script_twice_in_one_world(self):
        self.bridges("""
        const window = isolated({}), first = window.__plain;
        await turns();
        isolated({}, window);
        await turns();
        check('it runs once', window.__plain === first && said.engine.length === 0);
        """)

    def test_what_the_pages_world_sends(self):
        self.bridges("""
        globalThis.spoiled = [];
        const { stringify } = JSON, { apply } = Reflect;
        globalThis.later = globalThis.passkey = null;
        inPage(`later = () => {
          Object.prototype.toJSON = String.prototype.toJSON = function () { spoiled.push(String(this)); return 'forged'; };
          JSON.stringify = (value) => { spoiled.push(value); return '"forged"'; };
          const own = Reflect.apply; Reflect.apply = (...all) => { spoiled.push('apply'); return own(...all); };
          plainPage({ type: 'popup', url: 'https://example.com/', features: 'a"b' });
          plainPage({ type: 'other', url: 'https://example.com/', features: '' });
          plainPage({ type: 'popup', url: 'a'.repeat(8193), features: '' });
          plainPage({ type: 'popup', url: { toString: () => 'x' }, features: '' });
          plainPage({ type: 'popup', url: 'b', features: 'c'.repeat(16385) });
          delete Object.prototype.toJSON; delete String.prototype.toJSON; };
          passkey = () => plainPage({ type: 'passkey' });`);
        isolated({ plainPasskey: false });
        await turns();
        later();
        Object.assign(JSON, { stringify });
        Object.assign(Reflect, { apply });
        // The bridge has a JSON of its own on an engine, and here it shares the page's.
        passkey();
        const told = said.engine.slice(1);
        check('two windows and a passkey ' + told.length, told.length === 3);
        check('the first', told[0] === 'p' + token + '\\n"https://example.com/"\\n"a\\\\"b"');
        check('long features', told[1] === 'p' + token + '\\n"b"\\n"noopener,noreferrer"');
        check('a refused passkey', told[2] === 'm' + token + '\\nplainPasskey\\n\\n1');
        check('the page itself says nothing', said.page.length === 0);
        check('nothing was asked of the page ' + spoiled, spoiled.length === 0);
        """)

    def test_a_page_with_its_key_may_only_tell_of_windows_and_passkeys(self):
        self.bridges("""
        inPage('');
        isolated({ plainMedia: false, plainPasskey: false });
        await turns();
        const tell = (detail) => document.dispatchEvent(new CustomEvent(key, { detail }));
        for (const word of [{ a: 1 }, 'p' + 'a'.repeat(200000), 'p"a"\\n""\\0b' + token, 'x', 'm' + token + '\\nplainMedia\\n\\n1', 'b' + token, 'kk', '']) tell(word);
        check('no other word ' + said.engine.slice(1), said.engine.length === 1);
        for (let i = 0; i < 130; i++) tell('p' + token + '\\nplainMedia\\n\\n1');
        check('a hundred ' + said.engine.length, said.engine.length === 101);
        check('all as windows', said.engine.slice(1).every((text) => text.startsWith('p' + token + '\\n')));
        for (let i = 0; i < 50; i++) { clock.time += 100; tell('k'); }
        check('one passkey in a second ' + (said.engine.length - 101), said.engine.length === 106 && said.engine.slice(101).every((text) => text === 'm' + token + '\\nplainPasskey\\n\\n1'));
        """)

    def test_a_tab_with_passkeys_hears_of_none(self):
        self.bridges("""
        inPage('');
        isolated({ plainMedia: false });
        await turns();
        document.dispatchEvent(new CustomEvent(key, { detail: 'k' }));
        check('no handler, no word', said.engine.length === 1);
        """)

    def test_a_page_that_changed_the_window_first_gets_no_object(self):
        self.bridges("""
        const seen = [], own = { apply: Reflect.apply, listen: EventTarget.prototype.addEventListener, dispatch: EventTarget.prototype.dispatchEvent, stringify: JSON.stringify };
        const look = (...all) => { for (const one of all) if (Array.isArray(one)) look(...one); else seen.push(one); };
        Reflect.apply = (...all) => { look(...all); return own.apply(...all); };
        JSON.stringify = (...all) => { look(...all); return own.stringify(...all); };
        EventTarget.prototype.addEventListener = function (...all) { look(this, ...all); return own.listen.call(this, ...all); };
        EventTarget.prototype.dispatchEvent = function (...all) { look(this, ...all); return own.dispatch.call(this, ...all); };
        globalThis.later = null;
        inPage("later = () => plainPage({ type: 'popup', url: 'https://example.com/', features: '' });");
        const engine = isolated({});
        await turns();
        later();
        engine.__plain.ask('page');
        Object.assign(Reflect, { apply: own.apply }); Object.assign(JSON, { stringify: own.stringify });
        check('it looked', seen.length > 3);
        check('both spoke', said.page.length === 1 && said.engine.length === 2);
        check('the raw object', !seen.includes(ports.page));
        check('the token', !seen.some((one) => String(one && one.detail || one).includes(token)));
        """)

    def test_a_world_that_stands_apart_is_silent_until_it_is_needed(self):
        self.bridges("""
        inPage('');
        const heard = [];
        for (const name of ['token asks', 'token offers']) document.addEventListener(name, (event) => heard.push(event.detail));
        const engine = isolated({ plainMedia: false }, undefined, { others: { Fill: 'wake fill', Consent: 'wake consent' } });
        const fill = isolated({ plainAutoFill: false }, undefined, { name: 'fill', wake: 'wake fill' });
        const consent = isolated({ plainCookieBanners: true }, undefined, { name: 'consent', wake: 'wake consent' });
        await turns();
        check('silent', said.fill.length === 0 && said.consent.length === 0 && said.engine.length === 1);
        check('its own handlers', Object.keys(fill.webkit.messageHandlers).join() === 'plainAutoFill');
        const given = heard.length;
        document.dispatchEvent(new CustomEvent('token asks'));
        check('the token is given once to each', heard.length === given + 1);
        fill.webkit.messageHandlers.plainAutoFill.postMessage(1);
        check('hello with the first word ' + said.fill, said.fill.join() === 'h' + token + ',m' + token + '\\nplainAutoFill\\n\\n1');
        engine.__plain.ask('Consent');
        check('hello when it is wanted ' + said.consent, said.consent.join() === 'h' + token);
        check('the other stays', said.fill.length === 2);
        engine.__plain.ask('Nobody');
        const speak = () => fill.webkit.messageHandlers.plainAutoFill.postMessage('too late');
        fill.addEventListener('pagehide', speak);
        for (const one of [engine, fill, consent]) one.dispatchEvent(new PageTransitionEvent('pagehide', true, true));
        fill.removeEventListener('pagehide', speak);
        speak();
        check('no word before the cache nor in it', said.engine.length === 1 && said.fill.length === 2 && said.consent.length === 1);
        for (const one of [engine, fill, consent]) one.dispatchEvent(new PageTransitionEvent('pageshow', true, true));
        check('silent after the cache', said.fill.length === 2 && said.consent.length === 1);
        fill.webkit.messageHandlers.plainAutoFill.postMessage(2);
        check('hello again', said.fill[2] === 'h' + token && said.fill.length === 4);
        """)

    def test_a_world_without_an_anchor_has_no_bridge(self):
        self.bridges("""
        const fill = isolated({ plainAutoFill: false }, undefined, { name: 'fill', wake: 'wake fill' });
        await turns();
        check('nothing', !fill.webkit && !fill.__plain && said.fill.length === 0);
        """)

    def fields(self, steps):
        self.bridges(f"const FIELDS = {json.dumps(self.read('fields.js'))};" + """
        let told = 0, found = false;
        const start = (state, isFrame = false) => {
          const window = new EventTarget(), page = Object.assign(new EventTarget(), { readyState: state, querySelector: () => found });
          window.top = isFrame ? {} : window;
          new Function('window', 'document', 'addEventListener', 'removeEventListener', 'setTimeout', '__plain', FIELDS)(
            window, page, window.addEventListener.bind(window), window.removeEventListener.bind(window), setTimeout, { tellField() { told += 1; } });
          return { window, page };
        };
        const into = (isField, isTrusted = true) => ({ type: 'focusin', isTrusted, composedPath: () => [{ matches: () => isField }] });
        """ + steps)

    def test_a_field_is_told_once(self):
        self.fields("""
        found = true;
        const { window, page } = start('loading');
        check('not before the page is read', told === 0);
        page.dispatchEvent(new CustomEvent('DOMContentLoaded'));
        window.dispatchEvent(into(true));
        check('once ' + told, told === 1);
        start('complete');
        check('a page that was read already', told === 2);
        """)

    def test_a_field_that_comes_later(self):
        self.fields("""
        const { window } = start('complete');
        window.dispatchEvent(into(false));
        window.dispatchEvent(into(true, false));
        check('no field, or no person', told === 0 && timers.length === 0);
        window.dispatchEvent(into(true));
        check('somebody is in it', told === 1);
        start('complete', true);
        found = true;
        timers[0]();
        check('a frame is looked at again', timers.length === 1 && told === 2);
        """)

    def test_whether_a_script_ran_to_its_end(self):
        self.bridges("""
        const { __plain } = isolated({});
        __plain.ran(1);
        check('it ran', __plain.hasRun(1) === true && __plain.hasRun(1) === false && __plain.hasRun(2) === false);
        for (let i = 0; i < 150; i++) __plain.ran(i);
        check('a hundred are kept', !__plain.hasRun(49) && __plain.hasRun(50));
        """)


if __name__ == "__main__":
    unittest.main()
