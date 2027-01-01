// The first script of each of Plain's own worlds, in every document (docs/plan/02, 2.3). It gives the iPhone's scripts the
// `webkit.messageHandlers` they call, over the listener object of this world. One world is the anchor: it makes the document's token.
// A word is a letter, the token and the rest, apart by line breaks. Those of the first moment go together, apart by a zero:
//   h token [key]                this world is here, the key from the anchor alone
//   b token                      the document is going, and not into the cache for Back
//   f token                      there is a field that AutoFill could work in
//   m token handler id json      a message, with an id when an answer is wanted
//   a token call 1|0 json        the end of a call of callAsync
//   p token url features         a window the browser refused, both as JSON texts: the page's own word, passed on
// The token never enters the page's world. That one made a key, by which it asks for a held window and later says hello itself.
// The other worlds of Plain's say hello with their first word, or when the app wants something of them: most documents never need them.
// An answer of the app is `id`, 1|0 and JSON.
(() => {
  if (globalThis.__plain && globalThis.__plain.document === document) return;
  const name = {{object}}, port = globalThis[name];
  if (!port) return;
  // Somebody else's code in this world finds no way to speak past the handlers.
  delete globalThis[name];
  const asks = {{asks}}, offers = {{offers}}, tokenAsks = {{token_asks}}, tokenOffers = {{token_offers}}, others = {{others}}, wake = {{wake}}, wait = {{wait}};
  const isAnchor = !wake;
  // Asked by a DOM event under a name that nobody else knows, and answered before any script of the page has run.
  const askFor = (question, answer) => {
    let found = '';
    const take = (event) => { if (!found && /^[0-9a-f]{32}$/.test(event.detail)) found = event.detail; };
    document.addEventListener(answer, take);
    document.dispatchEvent(new CustomEvent(question));
    document.removeEventListener(answer, take);
    return found;
  };
  const token = isAnchor ? Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, '0')).join('') : askFor(tokenAsks, tokenOffers);
  if (!token) return;
  const key = isAnchor && asks ? askFor(asks, offers) : '';
  let left = Object.keys(others).length;
  if (left) {
    const give = () => {
      if (--left === 0) document.removeEventListener(tokenAsks, give);
      document.dispatchEvent(new CustomEvent(tokenOffers, { detail: token }));
    };
    document.addEventListener(tokenAsks, give);
  }
  let held = isAnchor ? [] : null, greeted = false, asked = 0, sleeps = false;
  const waiting = new Map();
  // The browser takes the keys from a page that goes, and it has the next page already: a word that a script of ours says to that is lost, and this page thrown out of
  // the cache for Back. The page cannot tell this from a finger beside the field. So what it says then waits a moment, in its order, and goes to sleep with the page.
  let doubt = null, doubtOver = 0;
  const tell = (word) => { if (held) held.push(word); else port.postMessage(word); };
  const send = (word) => { if (sleeps) return; if (doubt) doubt.push(word); else tell(word); };
  const stays = () => {
    if (!doubt) return;
    const words = doubt;
    doubt = null;
    clearTimeout(doubtOver);
    words.forEach(tell);
  };
  addEventListener('blur', (event) => { if (event.isTrusted && !doubt && !sleeps) { doubt = []; doubtOver = setTimeout(stays, {{blur_wait}}); } }, true);
  // Another field has the keys, or the page sets out only now and the next one is not there yet.
  addEventListener('focusin', (event) => { if (event.isTrusted) stays(); }, true);
  // What the page calls the files of its links, each until the app asks for that very address. The browser names none of a link to another site.
  const links = [], short = (text) => (text.length <= {{name_limit}} ? text : text.slice(0, {{name_limit}} / 2) + text.slice(-{{name_limit}} / 2));
  // What the page made itself: most let go of its address in the next turn, and the app hears of the file only after that (`blob.js`). The answer is held unread, so nothing is copied.
  const files = [];
  // The largest one counts for nothing: the page had room for it.
  const beside = () => files.reduce((all, { size }) => all + size, 0) - Math.max(...files.map(({ size }) => size));
  const hold = (url) => {
    if (files.length >= {{names_kept}}) return;
    const own = { url, size: 0, answer: fetch(url) };
    own.drop = () => {
      const at = files.indexOf(own);
      if (at < 0) return;
      files.splice(at, 1);
      own.answer.then((answer) => answer.body?.cancel(), () => {});
    };
    files.push(own);
    own.answer.then((answer) => {
      own.size = Number(answer.headers.get('Content-Length'));
      if (beside() > {{made_bytes}}) own.drop();
    }, own.drop);
    setTimeout(own.drop, {{name_wait}});
  };
  if (globalThis.navigation) navigation.addEventListener('navigate', (event) => {
    if (!event.isTrusted) return;
    stays();
    if (!isAnchor) return;
    const { url } = event.destination;
    if (url.startsWith('blob:')) hold(url);
    if (typeof event.downloadRequest !== 'string') return;
    links.push([url.length + ' ' + short(url), short(event.downloadRequest), Date.now(), event]);
    // Those that the page refused go first: they bring no file.
    if (links.length > {{names_kept}}) links.splice(Math.max(0, links.findIndex(([, , , earlier]) => earlier.defaultPrevented)), 1);
  });
  const hello = () => { greeted = true; send('h' + token + (key && '\n' + key)); };
  const say = (kind, ...parts) => {
    if (!greeted) hello();
    send(kind + [token, ...parts].join('\n'));
  };
  const text = (value) => { const json = JSON.stringify(value === undefined ? null : value); return json === undefined ? 'null' : json; };
  const settle = (id, isGood, json) => {
    const call = waiting.get(id);
    if (!call) return;
    waiting.delete(id);
    clearTimeout(call.timer);
    if (isGood) call.resolve(JSON.parse(json)); else call.reject(new Error(json));
  };
  const handlers = {};
  for (const [name, replies] of Object.entries({{handlers}})) {
    handlers[name] = Object.freeze({ postMessage(value) {
      const body = text(value);
      if (!replies) { say('m', name, '', body); return undefined; }
      return new Promise((resolve, reject) => {
        const id = ++asked;
        waiting.set(id, { resolve, reject, timer: setTimeout(() => settle(id, false, 'no answer'), wait) });
        say('m', name, id, body);
      });
    } });
  }
  if (Object.keys(handlers).length) globalThis.webkit = Object.freeze({ messageHandlers: Object.freeze(handlers) });
  port.onmessage = (event) => {
    const data = String(event.data), first = data.indexOf('\n'), second = data.indexOf('\n', first + 1);
    settle(Number(data.slice(0, first)), data.slice(first + 1, second) === '1', data.slice(second + 1));
  };
  if (key) {
    let windows = 0, refused = 0;
    document.addEventListener(key, ({ detail }) => {
      // The zero stands between two words.
      if (typeof detail !== 'string' || detail.includes('\0')) return;
      if (detail[0] === 'p' && detail.length <= {{notice_limit}} && ++windows <= {{windows}}) say('p', detail.slice(1));
      // A refused passkey, at most one in a second, as the iPhone's relay has it.
      if (detail === 'k' && handlers.plainPasskey && Date.now() - refused >= 1000) { refused = Date.now(); handlers.plainPasskey.postMessage(1); }
    });
  }
  // The engine keeps this page for Back, unless it says a word now: that one is lost, and the page with it. The app lets go of the document when the next
  // one is there. First of all listeners, so that no script of ours speaks either.
  addEventListener('pagehide', (event) => {
    if (!event.isTrusted) return;
    if (!event.persisted) { stays(); return; }
    sleeps = true;
    doubt = null;
    clearTimeout(doubtOver);
  }, true);
  const ran = new Set();
  globalThis.__plain = {
    document,
    // The last words of an evaluated script. The engine gives null for one that threw, as for one without a value.
    ran(id) { ran.add(id); if (ran.size > 100) ran.delete(ran.values().next().value); },
    hasRun: (id) => ran.delete(id),
    // The app wants to run something in another world, which has to say hello first.
    ask(world) {
      const name = world === 'page' ? key && key + 'h' : others[world];
      if (name) document.dispatchEvent(new CustomEvent(name));
    },
    tellField() { say('f'); },
    // A click that the page refused brings no file. One after [asked] is of a later file than the one that is asked about, for a busy page answers late, and after [until]
    // nobody waits. False: there is no such link. Null would be asked about once more.
    linkName(mark, asked, until) {
      if (Date.now() > until) return false;
      const at = links.findIndex(([own, , since, event]) => own === mark && since <= asked && asked - since < {{name_wait}} && !event.defaultPrevented);
      return at < 0 ? false : links.splice(at, 1)[0][1];
    },
    holds: (url) => files.some((file) => file.url === url),
    // The answer of such an address from the click, one for each.
    file(url) {
      const at = files.findIndex((file) => file.url === url);
      return at < 0 ? undefined : files.splice(at, 1)[0].answer;
    },
    run(given, call, body, values) {
      if (given !== token) return false;
      new Promise((resolve) => resolve(body(...values))).then(text)
        .then((json) => say('a', call, 1, json), (error) => say('a', call, 0, text(String((error && error.message) || error).slice(0, 500))));
      return true;
    },
  };
  // What the other scripts say after this one, as the page goes, still finds its document (`FrameBook.left`).
  addEventListener('pagehide', (event) => {
    if (!event.isTrusted) return;
    for (const id of [...waiting.keys()]) settle(id, false, 'the page went away');
    for (const file of [...files]) file.drop();
    if (isAnchor) say('b');
  });
  // Back from the cache: this script does not run again, and the app has let go of the document.
  addEventListener('pageshow', (event) => {
    if (!event.isTrusted || !event.persisted) return;
    sleeps = greeted = false;
    if (isAnchor) hello();
  }, true);
  if (wake) document.addEventListener(wake, hello);
  if (!isAnchor) return;
  hello();
  // What the scripts right behind this one say goes along: one trip to the app for each document.
  Promise.resolve().then(() => { const words = held; held = null; port.postMessage(words.join('\0')); });
})();
