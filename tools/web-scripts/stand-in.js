// The stand-in page of the build check: just enough of a document for each script to run once, and what each has to say or give.
// It proves that a script runs and speaks our bridge, not that it does its work: that is the contract cases' job, on the engine.
const standIn = (() => {
  const which = standInCase, faults = [], said = [];
  const print_ = globalThis.print || ((text) => console.log(text));
  const inFrame = which.frames === 'all' && which.file !== 'media.js' && which.file !== 'popup-watch.js' && !which.file.startsWith('embed-probe');
  const timers = new Map();
  let lastTimer = 0;
  const define = (name, value) => Object.defineProperty(globalThis, name, { value, writable: true, configurable: true });
  define('setTimeout', (act, ms, ...rest) => { timers.set(++lastTimer, () => act(...rest)); return lastTimer; });
  define('clearTimeout', (id) => { timers.delete(id); });
  define('setInterval', () => 0);
  define('clearInterval', () => {});
  define('requestAnimationFrame', (act) => setTimeout(() => act(16), 16));
  define('cancelAnimationFrame', (id) => clearTimeout(id));
  define('requestIdleCallback', (act) => setTimeout(() => act({ timeRemaining: () => 10, didTimeout: false }), 1));

  class Target {
    addEventListener(type, act, options) { ((this.heard_ ??= {})[type] ??= []).push({ act, once: options && options.once }); }
    removeEventListener(type, act) { if (this.heard_ && this.heard_[type]) this.heard_[type] = this.heard_[type].filter((one) => one.act !== act); }
    dispatchEvent(event) {
      for (const one of [...((this.heard_ ?? {})[event.type] ?? [])]) {
        if (one.once) this.removeEventListener(event.type, one.act);
        if (typeof one.act === 'function') one.act.call(this, event); else one.act.handleEvent(event);
      }
      return true;
    }
  }
  class Event_ { constructor(type, more = {}) { Object.assign(this, { type, isTrusted: false, target: null, composedPath: () => [this.target] }, more); } preventDefault() {} stopPropagation() {} }
  class Node extends Target {}
  Object.assign(Node, { TEXT_NODE: 3, ELEMENT_NODE: 1, DOCUMENT_NODE: 9 });
  const style = () => new Proxy({ setProperty() {}, removeProperty() {}, getPropertyValue: () => '', getPropertyPriority: () => '' }, { get: (own, name) => (name in own ? own[name] : '') });
  class Element extends Node {
    constructor(tag = 'div', about = {}) {
      super();
      Object.assign(this, { nodeType: 1, tagName: tag.toUpperCase(), localName: tag, nodeName: tag.toUpperCase(), children: [], childNodes: [], attributes: [], className: '', id: '',
        style: style(), dataset: {}, isConnected: true, shadowRoot: null, parentNode: null, parentElement: null, textContent: '', innerText: '', classList: { contains: () => false, add() {}, remove() {} } }, about);
    }
    get ownerDocument() { return document; }
    get firstChild() { return this.childNodes[0] ?? null; }
    get firstElementChild() { return this.children[0] ?? null; }
    get nextSibling() { return null; }
    get previousElementSibling() { return null; }
    get nextElementSibling() { return null; }
    getAttribute(name) { return this[name] ?? null; }
    hasAttributes() { return false; }
    hasAttribute(name) { return this.getAttribute(name) !== null; }
    setAttribute(name, value) { this[name] = value; }
    removeAttribute(name) { delete this[name]; }
    getBoundingClientRect() { return { x: 0, y: 0, left: 0, top: 0, right: 300, bottom: 40, width: 300, height: 40 }; }
    getClientRects() { return [this.getBoundingClientRect()]; }
    querySelector() { return null; }
    querySelectorAll() { return []; }
    getElementsByTagName() { return []; }
    matches() { return false; }
    closest() { return null; }
    contains(other) { return other === this; }
    appendChild(child) { this.childNodes.push(child); return child; }
    append() {} prepend() {} remove() {} removeChild(child) { return child; } insertBefore(child) { return child; }
    replaceChildren() {} attachShadow() { return new Element('shadow'); } focus() {} blur() {} scrollIntoView() {}
    animate() { return { finished: Promise.resolve(), cancel() {}, onfinish: null }; }
    cloneNode() { return new Element(this.localName); }
    getRootNode() { return document; }
  }
  class HTMLMediaElement extends Element {}
  class HTMLInputElement extends Element {}
  const words = 'Parcel 123456. ' + 'A sentence with enough words in it to be read as part of an article, and one more to be long. '.repeat(6);
  const text = { nodeType: 3, nodeValue: words, textContent: words, isConnected: true };
  const paragraph = new Element('p', { textContent: words, innerText: words, childNodes: [text] });
  const body = new Element('body', { children: [paragraph], childNodes: [paragraph], textContent: words, innerText: words });
  const root = new Element('html', { children: [body], childNodes: [body], lang: 'en', scrollHeight: 2000, clientHeight: 800, clientWidth: 400 });
  const embed = new Element('iframe', { id: 'embed', contentWindow: { postMessage() {} } });
  text.parentElement = text.parentNode = paragraph;
  text.ownerDocument = null;
  for (const [child, parent] of [[paragraph, body], [body, root]]) child.parentNode = child.parentElement = parent;
  const all = (selector) => (/(^|,\s*)(p|article)\b/.test(selector) ? [paragraph] : []);
  const document = Object.assign(new Node(), {
    nodeType: 9, documentElement: root, body, head: new Element('head'), readyState: 'complete', adoptedStyleSheets: [], styleSheets: [], baseURI: 'https://example.com/page',
    URL: 'https://example.com/page', title: 'A page', visibilityState: 'visible', hidden: false, activeElement: body, designMode: 'off', contentType: 'text/html', location: null, scrollingElement: root,
    documentURI: 'https://example.com/page', firstChild: root, childNodes: [root], children: [root], characterSet: 'UTF-8', compatMode: 'CSS1Compat', isConnected: true,
    fonts: { ready: Promise.resolve() }, getElementById: (id) => (id === 'embed' ? embed : null), querySelector: (s) => all(s)[0] ?? null, querySelectorAll: all,
    getElementsByTagName: (tag) => (tag === '*' ? [root, body, paragraph] : all(tag)), elementsFromPoint: () => [paragraph, body, root], elementFromPoint: () => paragraph,
    createElement: (tag) => new Element(tag), createTextNode: (value) => ({ nodeType: 3, nodeValue: value }), createDocumentFragment: () => new Element('fragment'), contains: () => true, hasFocus: () => true,
    createRange: () => ({ setStart() {}, setEnd() {}, collapse() {}, selectNodeContents() {}, getBoundingClientRect: () => paragraph.getBoundingClientRect(), getClientRects: () => [paragraph.getBoundingClientRect()] }),
    caretRangeFromPoint: () => null, caretPositionFromPoint: () => null, getSelection: () => null, implementation: { createHTMLDocument: () => document }, cloneNode: () => document,
    createTreeWalker: () => { let isDone = false; return { currentNode: text, nextNode() { const had = !isDone; isDone = true; return had ? text : null; } }; },
    createNodeIterator: () => ({ nextNode: () => null }),
  });
  const location = { href: 'https://example.com/page', protocol: 'https:', origin: 'https://example.com', host: 'example.com', hostname: 'example.com', pathname: '/page', search: '', hash: '', toString() { return this.href; } };
  document.location = location;
  class Observer { observe() {} disconnect() {} takeRecords() { return []; } unobserve() {} }
  class Near extends Observer {
    constructor(act) { super(); this.act = act; }
    observe(target) { setTimeout(() => this.act([{ target, isIntersecting: true, intersectionRatio: 1, boundingClientRect: paragraph.getBoundingClientRect() }], this)); }
  }
  class CSSStyleSheet { constructor() { this.cssRules = []; } replaceSync() {} insertRule() { return 0; } deleteRule() {} }
  const world = new Target();
  // A script's Evaluate form asks what a document script left behind; here nothing did.
  const top = inFrame ? { __plainDarkPages: { framesWanted: true, guardColor: '#121212' } } : globalThis;
  const names = {
    document, location, Node, Element, HTMLElement: Element, HTMLMediaElement, HTMLInputElement, HTMLVideoElement: HTMLMediaElement, Event: Event_, CustomEvent: Event_, EventTarget: Target,
    MutationObserver: Observer, IntersectionObserver: Near, ResizeObserver: Observer, PerformanceObserver: Observer, CSSStyleSheet, NodeFilter: { SHOW_TEXT: 4, SHOW_ELEMENT: 1, FILTER_ACCEPT: 1, FILTER_REJECT: 2, FILTER_SKIP: 3 },
    navigator: { userAgent: 'Mozilla/5.0 (Linux; Android 16) Mobile', language: 'en', userActivation: { isActive: false } }, performance: { now: () => 1, getEntriesByType: () => [], getEntriesByName: () => [], timing: {} },
    crypto: { randomUUID: () => 'an-id', getRandomValues: (array) => array.fill(7) }, matchMedia: () => Object.assign(new Target(), { matches: false }), getComputedStyle: () => (which.file === 'ground.js' ? { colorScheme: 'normal', backgroundColor: 'rgb(16, 32, 48)' } : style()), innerWidth: 400, innerHeight: 800,
    scrollX: 0, scrollY: 0, scrollTo() {}, scrollBy() {}, devicePixelRatio: 3, CSS: { supports: () => true, escape: (s) => s, highlights: new Map() }, Highlight: class { constructor(...ranges) { this.size = ranges.length; } },
    visualViewport: Object.assign(new Target(), { scale: 1, width: 400, height: 800, offsetTop: 0, offsetLeft: 0 }), XPathResult: {}, DOMException: Error, history: { scrollRestoration: 'auto', state: null },
    sessionStorage: { getItem: () => null, setItem() {}, removeItem() {} }, localStorage: { getItem: () => null, setItem() {}, removeItem() {} }, DOMRect: class {}, DOMParser: class { parseFromString() { return document; } }, Text: class {},
    PublicKeyCredential: { isConditionalMediationAvailable: () => Promise.resolve(true) }, CredentialsContainer: class { get() { return Promise.resolve(null); } create() { return Promise.resolve(null); } },
    fetch: () => Promise.resolve({ blob: () => Promise.resolve({ type: 'text/plain' }) }), FileReader: class { readAsDataURL() { this.result = 'data:text/plain;base64,YQ=='; this.onload(); } },
    open: () => null, ShadowRoot: class {}, HTMLIFrameElement: class {}, SVGElement: class {}, Document: class {}, Range: class {}, Image: class {}, addEventListener: world.addEventListener.bind(world),
    removeEventListener: world.removeEventListener.bind(world), dispatchEvent: world.dispatchEvent.bind(world), postMessage() {}, frames: [], length: 0,
  };
  class URL_ { constructor(address) { this.href = /^[a-z]+:/i.test(address) ? address : 'https://example.com/' + address.replace(/^\//, ''); this.origin = 'https://example.com'; this.protocol = 'https:'; this.hostname = 'example.com'; this.host = 'example.com'; this.pathname = '/'; this.search = ''; } toString() { return this.href; } }
  if (!globalThis.URL) names.URL = URL_;
  if (!globalThis.console) names.console = { log() {}, warn() {}, error() {}, debug() {}, info() {} };
  for (const [name, value] of Object.entries(names)) define(name, value);
  for (const name of ['window', 'self']) define(name, globalThis);
  define('top', top);
  define('parent', top);

  const handlers = {};
  for (const [name, replies] of Object.entries(which.handlers)) {
    handlers[name] = { postMessage(value) {
      said.push([name, JSON.parse(JSON.stringify(value === undefined ? null : value))]);
      return replies ? Promise.reject(new Error('nobody is there')) : undefined;
    } };
  }
  if (Object.keys(handlers).length && which.handlers.plainPopup === undefined) define('webkit', { messageHandlers: handlers });

  // What makes a script speak, and the form of its first message.
  const is = (value, form) => {
    if (typeof form === 'function') return form(value);
    if (form === null || typeof form !== 'object') return typeof form === 'string' && ['string', 'number', 'boolean', 'any'].includes(form) ? form === 'any' || typeof value === form : value === form;
    return value !== null && typeof value === 'object' && Object.keys(form).every((key) => is(value[key], form[key]));
  };
  const media = () => Object.assign(new HTMLMediaElement('video'), { muted: false, volume: 1, paused: false });
  const field = Object.assign(new Element('input'), { type: 'text', value: 'a', name: 'email', autocomplete: 'email', form: null, options: [], labels: [] });
  const send = (type, more) => () => world.dispatchEvent(new Event_(type, { isTrusted: true, ...more }));
  const wants = {
    'subframe-press.js': [send('input'), 'typed'],
    'media.js': [send('playing', { target: media() }), { id: 'string', playing: true, audible: true, pip: false }],
    'passkey-relay.js': [() => document.dispatchEvent(new Event_('plain-passkey-abc')), 1],
    'dark-pages.js': [() => {}, { state: 'string', doc: 'any' }],
    'dark-pages-with-choices.js': [() => {}, { state: 'string', doc: 'any' }],
    'dark-pages-frame.js': [() => {}, { frame: true }],
    'language.js': [() => {}, { type: 'language', lang: 'en', sample: 'string', codes: (found) => found.includes('123456') }],
    'language-private.js': [() => {}, { type: 'language', lang: 'en', sample: 'string', codes: '' }],
    'readerable.js': [() => {}, 'boolean'],
    'cookie-probe.js': [() => {}, { type: 'page', url: location.href }],
    'cookie-frame.js': [() => {}, { type: 'frame', url: location.href }],
    'autoconsent.js': [() => {}, { type: 'string' }],
    'embed-bridge-instagram.js': [() => embed.dispatchEvent(new Event_('load')), { kind: 'frameLoad', ms: 'number' }],
    'embed-bridge-youtube.js': [() => embed.dispatchEvent(new Event_('load')), { kind: 'frameLoad', ms: 'number' }],
    'embed-probe.js': [() => {}, (value) => typeof value === 'string' && value.startsWith('host https://example.com')],
    'popup-watch.js': [() => { for (let i = 0; i < 130; i++) if (globalThis.open('/next?' + i, '_blank', 'noopener') !== null) faults.push('open no longer says null'); }, { type: 'popup', url: 'https://example.com/next?0', features: 'noopener' }],
    'translate-start.js': [() => {}, { type: 'string' }],
    'ground.js': [() => document.dispatchEvent(new Event_('DOMContentLoaded')), '#102030'],
    'hide.js': [() => {}, (asked) => asked.length === 1 && asked[0] === location.href],
    'place.js': [send('pageshow', { persisted: true }), (told) => told.length === 3 && told[1] === 0],
  };
  const values = { url: 'https://example.com/a', query: 'sentence', limit: 100, context: 20, chunk: 1000, topInset: 0, holds: false, fraction: 0.5, anchor: null, links: 'a[href]', ads: '.ad', max: 5, titleLength: 80, index: 0,
    time: 10, wait: 10, shift: 0, scrolled: 0, left: 0, features: '', origin: 'https://example.com', again: false, key: 'a', indexes: [], instructions: [], doc: 'a', next: 0, from: 0, top: 0, bottom: 800, keyboard: 0,
    expected: 'https://example.com/page', contentfulOnly: false };
  return {
    arguments(list) { return list.map((name) => { if (!(name in values)) faults.push(`no stand-in value for ${name}`); return values[name]; }); },
    // Plain's sending function in the page's world.
    page(message) { said.push(['plainPopup', message]); },
    after() {
      const [act, form] = wants[which.file] ?? [];
      const speaks = which.runs !== 'body' && Object.keys(which.handlers).length > 0 && form !== undefined;
      let value = globalThis.__result, isOver = which.runs !== 'body';
      if (which.runs === 'body') value.then((given) => { value = given; isOver = true; }, (error) => { faults.push(`it threw ${error}`); isOver = true; });
      const finish = () => {
        if (!isOver) faults.push('it gave no answer');
        if (speaks && !said.length) faults.push('it said nothing');
        else if (speaks && !is(said[0][1], form)) faults.push(`its first message is ${JSON.stringify(said[0]).slice(0, 200)}`);
        if (which.file === 'popup-watch.js' && said.length !== 100) faults.push(`${said.length} of 130 windows were told, not 100`);
        const kind = value === undefined || value === null ? 'missing' : Array.isArray(value) ? 'list' : typeof value;
        print_(JSON.stringify({ faults, value: kind, said: said.length }));
      };
      if (act && which.runs !== 'body') act();
      // Everything that waits for a promise runs between two turns; a timer's time does not pass.
      let turns = 0;
      const turn = () => {
        for (const [id, act] of [...timers]) {
          if (!timers.delete(id)) continue;
          try { act(); } catch (error) { faults.push(`a timer threw ${error}`); }
        }
        if (++turns < 40) Promise.resolve().then(() => {}).then(() => {}).then(() => {}).then(turn); else finish();
      };
      Promise.resolve().then(() => {}).then(() => {}).then(turn);
    },
  };
})();
