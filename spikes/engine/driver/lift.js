// The lift of docs/plan/02, 2.15: while frameless is on, what is fixed or sticks to the page's lower edge stands above the strip that brings the bars back. Runs in Plain's own world.
// HOW is {zoom, fault}. The app says {on, strip, width}: the strip's height and the view's width, both in device pixels.
(() => {
  const how = HOW;
  const app = window.plainEdge;
  if (window.top !== window || !app) return;
  HIT;
  const ACROSS = [0.04, 0.1, 0.25, 0.5, 0.75, 0.9, 0.96], UP = [4, 15, 28, 40];
  if (how.zoom !== 1) document.documentElement.style.zoom = how.zoom;

  let now = null;
  const held = new Map();           // element: { was, by }, by in the element's own lengths
  const strip = () => now.strip * visualViewport.width / now.width * (how.fault === 'double' ? 2 : 1);
  const gap = (node) => innerHeight - node.getBoundingClientRect().bottom;

  const candidates = () => {
    const found = new Set(), shown = visualViewport, dp = strip() / 44;
    for (const up of UP) for (const across of ACROSS) {
      const node = hit(shown.offsetLeft + across * shown.width, innerHeight - up * dp);
      let outer = null;
      // The outermost one: moving it takes along what is fixed inside it.
      for (let at = node; at; at = above(at)) if (['fixed', 'sticky'].includes(getComputedStyle(at).position)) outer = at;
      if (outer && !(outer.shadowRoot === null && outer.localName.includes('-') && outer.getBoundingClientRect().height === 0)) found.add(outer);
    }
    return found;
  };

  /** A page's `transition: all` would carry the thing to its new place over 0.3 s, and every measure on the way would be wrong. So it is off for as long as we write and measure. */
  const still = (node, work) => {
    const was = [node.style.getPropertyValue('transition'), node.style.getPropertyPriority('transition')];
    node.style.setProperty('transition', 'none', 'important');
    const answer = work();
    gap(node);                      // the new place is taken before the transition is back
    if (was[0]) node.style.setProperty('transition', ...was); else node.style.removeProperty('transition');
    return answer;
  };
  const write = (node, by) => node.style.setProperty('translate', '0px ' + -by + 'px', 'important');
  /** Lifts it by what is missing, or lets it down by what is too much. Whether anything changed. */
  const settle = (node) => {
    const box = node.getBoundingClientRect(), mine = held.get(node);
    if (!mine && (box.height > innerHeight / 2 || gap(node) < -1)) return false;       // a ground, a drawer, or one that has slid away or is still in the text's flow
    const before = gap(node), missing = strip() - before, by = mine ? mine.by : 0;
    if (Math.abs(missing) < 0.25 || (missing < 0 && by === 0)) return false;
    if (!mine) held.set(node, { was: [node.style.getPropertyValue('translate'), node.style.getPropertyPriority('translate')], by: 0 });
    let next = Math.max(0, by + missing);
    write(node, next);
    // Zoom on the root scales what was written: once more, by what it came to.
    const came = gap(node) - before;
    if (Math.abs(came) > 0.25 && Math.abs(came - missing) > 0.25) {
      next = Math.max(0, by + missing * missing / came);
      write(node, next);
    }
    held.get(node).by = next;
    return true;
  };

  const put = (why) => {
    if (!now) return;
    const begun = performance.now();
    let rounds = 0, isDone = false;
    while (!isDone && rounds < 3) {
      rounds++;
      isDone = true;
      for (const node of new Set([...held.keys(), ...candidates()])) if (node.isConnected && still(node, () => settle(node))) isDone = false;
    }
    app.postMessage(JSON.stringify({ why, cost: Math.round((performance.now() - begun) * 1000), rounds, lifted: [...held].slice(0, 6).map(([node, { by }]) => [node.id || node.localName, Math.round(by * 10) / 10, Math.round(gap(node) * 10) / 10]) }));
  };
  const drop = () => {
    for (const [node, { was }] of held) still(node, () => { if (was[0]) node.style.setProperty('translate', ...was); else node.style.removeProperty('translate'); });
    held.clear();
  };

  let hasBegun = false, timer = 0, before = -Infinity;
  const again = (why, wait) => {
    if (!now || !hasBegun) return;
    clearTimeout(timer);
    timer = setTimeout(() => { before = performance.now(); put(why); watcher.takeRecords(); }, wait);
  };
  // While the document is still coming its first picture may be the next one: then the look is in the frame that shows the change, once a frame at most.
  let isAsked = false;
  const watcher = new MutationObserver(() => {
    if (document.readyState === 'complete') return again('change', Math.max(50, 500 - (performance.now() - before)));
    if (isAsked) return;
    isAsked = true;
    requestAnimationFrame(() => { isAsked = false; before = performance.now(); if (hasBegun) { put('coming'); watcher.takeRecords(); } });
  });
  app.onmessage = (event) => {
    const next = JSON.parse(event.data);
    if (!('on' in next)) return;         // a word for another script of ours
    if (!next.on) {
      now = null;
      hasBegun = false;
      clearTimeout(timer);
      watcher.disconnect();
      return drop();
    }
    if (!hasBegun) now = next; else { now = next; return put('on'); }
    if (how.fault === 'none') return;
    const start = () => { hasBegun = true; put('on'); if (now) watcher.observe(document, { childList: true, subtree: true, attributes: true }); };
    if (how.fault === 'late') setTimeout(start, 700); else start();
  };
  // While the person pinches nothing changes; at its end it is measured again.
  visualViewport.addEventListener('resize', () => again('size', 200));
  addEventListener('transitionend', () => again('motion', 50), { capture: true, passive: true });
  const hello = () => app.postMessage(JSON.stringify({ hello: 'lift' }));
  // A page that comes back whole from the cache does not know what became of the mode meanwhile.
  addEventListener('pageshow', (event) => { if (event.persisted) hello(); });
  // The mode of the window, baked in: a question to the app comes back after the page's first picture (rehearsals of 2026-12-29).
  const known = globalThis.plainStart;
  if (known && known.on && how.fault === '') {
    now = known;
    hasBegun = true;
    watcher.observe(document, { childList: true, subtree: true, attributes: true });
  }
  hello();                          // the app can answer only a page that spoke
})();
