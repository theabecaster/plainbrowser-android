// Plain hidden items
(() => {
  if (globalThis.__plainHidden) return;
  const all = JSON.parse("{\"example.com\":[\"#ad\",\"div > p:nth-child(2)\",\"@unlock-scroll\"]}");
  const maxShare = 0.8;
const unlockMark = '@unlock-scroll';
const engine = globalThis.__plainHidden = {
  site: '', list: [], extra: [], dropped: new Set(), style: null, observer: null, guarded: false, forced: [],
};
// The page itself: never hidden, and no ancestor of it either.
engine.keeps = () => {
  let keeps = [];
  try { keeps = [...document.querySelectorAll('main, [role=main]')]; } catch (e) {}
  try { keeps = keeps.concat([...document.querySelectorAll(':modal')]); } catch (e) {}
  return keeps;
};
engine.isProtected = (el, keeps) => {
  if (!el || el === document.documentElement || el === document.body) return true;
  for (const keep of keeps || engine.keeps()) {
    if (el === keep || el.contains(keep)) return true;
  }
  return false;
};
// Most of the screen: the share of the viewport the element covers.
engine.tooBig = (el) => {
  const r = el.getBoundingClientRect();
  const w = innerWidth, h = innerHeight;
  const x = Math.max(0, Math.min(r.right, w) - Math.max(r.left, 0));
  const y = Math.max(0, Math.min(r.bottom, h) - Math.max(r.top, 0));
  return w * h > 0 && (x * y) / (w * h) > maxShare;
};
engine.css = () => {
  let text = '';
  let unlock = false;
  for (const selector of engine.list.concat(engine.extra)) {
    if (selector === unlockMark) { unlock = true; continue; }
    if (engine.dropped.has(selector)) continue;
    text += selector + '{display:none!important}\n';
  }
  if (unlock) text += 'html,body{overflow:auto!important}\n';
  return text;
};
engine.attach = () => {
  const root = document.documentElement;
  if (!root) return;
  if (!engine.style) {
    engine.style = document.createElement('style');
    engine.style.setAttribute('data-plain', '');
  }
  if (engine.style.parentNode !== root) root.appendChild(engine.style);
  if (!engine.observer) {
    // A page that rebuilds its root's children (some single-page apps) gets the style back.
    engine.observer = new MutationObserver(() => {
      if (engine.style && engine.style.parentNode !== document.documentElement && engine.css()) engine.attach();
    });
    engine.observer.observe(root, { childList: true });
  }
};
// An item whose own inline style says `display: … !important` beats any sheet: the rule
// goes on the item itself then, and comes off again (the page's own value back) when the
// item is shown again.
engine.unforce = () => {
  for (const [el, value, priority] of engine.forced) {
    // Only where the value is still Plain's: a page that set its own since keeps it.
    if (el.style.getPropertyValue('display') !== 'none' || el.style.getPropertyPriority('display') !== 'important') continue;
    if (value) el.style.setProperty('display', value, priority); else el.style.removeProperty('display');
  }
  engine.forced = [];
};
engine.active = () => engine.list.concat(engine.extra).filter((s) => s !== unlockMark && !engine.dropped.has(s));
// One item: forced when its own inline style insists on showing.
engine.forceOne = (el) => {
  if (el.style.getPropertyPriority('display') !== 'important' || el.style.getPropertyValue('display') === 'none') return;
  engine.forced = engine.forced.filter((entry) => entry[0] !== el);
  engine.forced.push([el, el.style.getPropertyValue('display'), 'important']);
  el.style.setProperty('display', 'none', 'important');
};
// The matched items' own style is watched: a page that later writes `display: … !important`
// on one is answered at once (Plain's own write changes nothing it would act on).
engine.styleWatch = null;
engine.enforce = () => {
  if (!engine.styleWatch) {
    engine.styleWatch = new MutationObserver((records) => {
      const active = engine.active();
      for (const record of records) {
        const el = record.target;
        if (active.some((s) => { try { return el.matches(s); } catch (e) { return false; } })) engine.forceOne(el);
      }
    });
  }
  for (const selector of engine.active()) {
    let found;
    try { found = document.querySelectorAll(selector); } catch (e) { continue; }
    for (const el of found) {
      engine.styleWatch.observe(el, { attributes: true, attributeFilter: ['style'] });
      engine.forceOne(el);
    }
  }
};
engine.render = () => {
  engine.unforce();
  const text = engine.css();
  if (!text && !engine.style) return;
  if (!engine.style) engine.attach();
  if (engine.style.textContent !== text) engine.style.textContent = text;
  if (text) { engine.attach(); engine.enforce(); }
};
// Drops each rule that finds the page itself (once the document is parsed, and again after
// load). Structural only: a hidden element has no size to measure.
engine.guard = () => {
  // Nothing left to check (every rule dropped): no scan, no watching.
  if (!engine.list.some((s) => s !== unlockMark && !engine.dropped.has(s))) {
    if (engine.watcher) { engine.watcher.disconnect(); engine.watcher = null; }
    engine.unforce();
    return;
  }
  const keeps = engine.keeps();
  const total = document.body ? (document.body.textContent || '').length : 0;
  // Sizes are measured with the rules off for one moment, inside this task: nothing paints
  // in between, so nothing shows.
  engine.unforce();
  if (engine.style) engine.style.disabled = true;
  for (const selector of engine.list) {
    if (selector === unlockMark || engine.dropped.has(selector)) continue;
    let found;
    try { found = document.querySelectorAll(selector); } catch (e) { engine.dropped.add(selector); continue; }
    for (const el of found) {
      // The page itself, most of its text or most of the screen (a selector that now lands
      // on the article or a page-size view).
      if (engine.isProtected(el, keeps) || (total > 2000 && (el.textContent || '').length > total * 0.5)
        || engine.tooBig(el)) {
        engine.dropped.add(selector);
        break;
      }
    }
  }
  if (engine.style) engine.style.disabled = false;
  engine.render();
};
// A page that builds itself later (a single-page app) is checked again, at most once a second.
engine.watch = () => {
  if (engine.watcher || !document.documentElement) return;
  let pending = 0;
  engine.watcher = new MutationObserver(() => {
    if (pending || !engine.list.length) return;
    pending = setTimeout(() => { pending = 0; engine.guard(); }, 1000);
  });
  // The whole document: a page that swaps its body is watched too.
  engine.watcher.observe(document.documentElement, { childList: true, subtree: true });
};
engine.armGuard = () => {
  if (engine.guarded) return;
  engine.guarded = true;
  const start = () => { engine.guard(); engine.watch(); };
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', start, { once: true });
  } else {
    start();
  }
  addEventListener('load', engine.guard, { once: true });
};
// Replaces the site's list. `animate`: the items coming back fade in (Show Hidden Items).
engine.set = (list, animate, fade) => {
  const back = [];
  if (animate) {
    for (const selector of engine.list) {
      if (list.includes(selector) || selector === unlockMark) continue;
      try { for (const el of document.querySelectorAll(selector)) back.push(el); } catch (e) {}
    }
  }
  engine.list = list.slice();
  engine.dropped = new Set();
  if (engine.styleWatch) engine.styleWatch.disconnect();
  if (engine.list.length) engine.armGuard();
  engine.render();
  if (engine.list.length && document.readyState !== 'loading') { engine.guard(); engine.watch(); }
  for (const el of back) {
    const before = el.style.getPropertyValue('opacity');
    const priority = el.style.getPropertyPriority('opacity');
    const transition = el.style.getPropertyValue('transition');
    el.style.setProperty('opacity', '0', 'important');
    el.style.setProperty('transition', 'none', 'important');
    requestAnimationFrame(() => {
      el.style.setProperty('transition', 'opacity ' + fade + 'ms ease-out', 'important');
      el.style.setProperty('opacity', before || '1', before ? priority : 'important');
      setTimeout(() => {
        if (before) el.style.setProperty('opacity', before, priority); else el.style.removeProperty('opacity');
        if (transition) el.style.setProperty('transition', transition); else el.style.removeProperty('transition');
      }, fade + 50);
    });
  }
  return engine.list.length;
};
  let host = location.hostname.toLowerCase();
  if (host.startsWith('www.')) host = host.slice(4);
  engine.site = host;
  const own = all[host];
  if (own) engine.set(own, false);
})();