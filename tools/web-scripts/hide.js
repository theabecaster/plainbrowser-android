// Hides what the lists of the content blocker name. The app has the lists, so each document asks it twice: what its site hides, and then which of the classes and ids
// that are on the page are in a rule for all sites. WebKit does this itself on the iPhone.
(() => {
  // A document without content never asks, and adverts bring many of them. What the blocker stopped comes as plain text.
  const isAbout = location.protocol === 'about:';
  if (!isAbout && !(/^https?:$/.test(location.protocol) && /html/.test(document.contentType))) return;
  // An empty frame that somebody writes into belongs to the page around it.
  const address = isAbout ? location.ancestorOrigins[0] : location.href;
  if (!/^https?:/.test(address)) return;
  const ask = (...names) => webkit.messageHandlers.plainHide.postMessage([address, ...names]);

  let sheet = null, back = 0;
  const adopt = () => { document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet]; };
  const hide = (selectors) => {
    if (!selectors.length) return;
    if (!sheet) { sheet = new CSSStyleSheet(); adopt(); }
    // A rule each: a selector that the engine cannot read spoils only itself.
    for (const selector of selectors) try { sheet.insertRule(selector + '{display:none!important}', sheet.cssRules.length); } catch {}
  };
  // A page that sets its list of sheets anew throws ours out. One that goes on doing so wins: no page is worth a loop.
  const stay = () => {
    if (!sheet || back >= {{hide_returns}} || document.adoptedStyleSheets.includes(sheet)) return;
    back++;
    adopt();
  };

  const seen = new Set();
  let fresh = [], isDue = false, isOut = false;
  // Not `element.id`: in a form that is a field of this name.
  const attribute = Element.prototype.getAttribute;
  // No page that somebody reads has as many names. One that makes new ones without an end keeps what is hidden, and its later names are not asked about.
  const isFull = () => seen.size >= {{hide_most}};
  const note = (name) => { if (name.length <= {{hide_longest}} + 1 && !seen.has(name) && !isFull()) { seen.add(name); fresh.push(name); } };
  const look = (element) => {
    const id = attribute.call(element, 'id'), classes = attribute.call(element, 'class');
    if (id) note('#' + id);
    if (classes) for (const name of classes.split(/\s+/)) if (name) note('.' + name);
  };
  const lookBelow = (root) => {
    if (root.nodeType !== 1 || isFull()) return;
    look(root);
    for (const element of root.querySelectorAll('[class], [id]')) look(element);
  };
  const send = () => {
    isDue = false;
    const part = isOut ? [] : fresh.splice(0, {{hide_names}});
    if (!part.length) return;
    isOut = true;
    const of = (sign) => part.filter((name) => name[0] === sign).map((name) => name.slice(1));
    // One question at a time. No answer: the page went into the cache for Back meanwhile. These are asked again behind the others, and not before something changes.
    ask(of('.'), of('#')).then((answer) => { isOut = false; hide(answer.selectors); due(); }, () => { isOut = false; fresh.push(...part); });
  };
  // With the next picture, so a page that nobody sees asks nothing.
  const due = () => { if (!isDue && !isOut && fresh.length) { isDue = true; requestAnimationFrame(send); } };
  const watch = () => {
    if (document.documentElement) lookBelow(document.documentElement);
    new MutationObserver((changes) => {
      stay();
      for (const change of changes) if (change.type === 'attributes') look(change.target); else change.addedNodes.forEach(lookBelow);
      due();
    }).observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ['class', 'id'] });
    send();
  };

  let isAnswered = false;
  const begin = () => ask().then((answer) => {
    if (isAnswered) return;
    isAnswered = true;
    hide(answer.selectors);
    if (answer.names) watch();
  }, () => {});
  const start = () => {
    begin();
    // The page can make such an event itself.
    addEventListener('pageshow', (event) => { if (event.isTrusted && event.persisted) if (isAnswered) due(); else begin(); });
    // Nothing tells of another list of sheets. Most pages that set one have done so by then.
    for (const type of ['DOMContentLoaded', 'load']) addEventListener(type, stay);
  };
  if (!isAbout) return start();
  const first = new MutationObserver(() => {
    if (!document.querySelector('body *')) return;
    first.disconnect();
    start();
  });
  first.observe(document, { subtree: true, childList: true });
})();
