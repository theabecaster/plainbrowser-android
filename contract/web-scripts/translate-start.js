(() => {
  if (globalThis.__plainTranslate) return;
  const h = webkit.messageHandlers.plainTranslate;
  // Never translated: code, scripts, form fields' text, media, frames' own elements (a
  // same-origin frame's document is walked on its own).
  const SKIP = new Set(['SCRIPT','STYLE','NOSCRIPT','TEMPLATE','CODE','PRE','KBD','SAMP','VAR','TEXTAREA',
    'INPUT','SELECT','OPTION','SVG','MATH','CANVAS','IFRAME','FRAME','OBJECT','EMBED','VIDEO','AUDIO']);
  // Inline elements: their text is part of the sentence around them (a link, a bold word).
  const INLINE = new Set(['A','ABBR','ACRONYM','B','BDI','BDO','BIG','CITE','DATA','DEL','DFN','EM','FONT',
    'I','INS','LABEL','MARK','Q','S','SMALL','SPAN','STRIKE','STRONG','SUB','SUP','TIME','TT','U']);
  // Words people read that live in attributes: hints, tooltips, image descriptions, the
  // names VoiceOver speaks, and a button input's label (its `value`).
  const ATTRIBUTES = ['placeholder', 'title', 'alt', 'aria-label'];
  const BUTTON_INPUTS = new Set(['button', 'submit', 'reset']);
  const OBSERVE = { childList: true, characterData: true, subtree: true, attributes: true,
    attributeFilter: [...ATTRIBUTES, 'value'] };
  const BATCH_CHARS = 1500;
  const BATCH_COUNT = 40;
  const IN_FLIGHT = 2;
  const MUTATION_DELAY = 250;
  const LETTER = /\p{L}/u;
  // Translations by original text (a unit's runs), for this document: a repeated label or
  // a second Translate after Show Original costs nothing.
  const cache = new Map();
  let active = false, reported = false, failed = false, firstCheck = false;
  // Each start is a new run; answers from an earlier run are dropped.
  let run = 0;
  // A target is a text node, or { el, name } for an attribute (one object per pair).
  let originals = new Map();   // target -> its value before Plain touched it
  let written = new Map();     // target -> the value Plain wrote (to tell our writes apart)
  let waiting = new Map();     // element on watch -> its units, until it nears the screen
  let queue = [];              // units ready to translate, nearest the screen first
  let pending = new Set();     // targets waiting or queued
  let attributeTargets = new WeakMap();
  let watched = new WeakSet(); // the document, open shadow roots and same-origin frames' documents
  let frames = new Set();      // frame elements with a load listener
  let inFlight = 0, flushScheduled = false, mutationTimer = 0, records = [];
  let visible, mutations;

  const isText = (t) => t.nodeType === Node.TEXT_NODE;
  const read = (t) => isText(t) ? t.nodeValue : t.el.getAttribute(t.name);
  const write = (t, value) => { if (isText(t)) t.nodeValue = value; else t.el.setAttribute(t.name, value); };
  // In the page: connected, and if in a frame, the frame still in the page (a removed
  // frame's document keeps its nodes connected to itself).
  const live = (node) => {
    if (!node.isConnected) return false;
    const doc = node.ownerDocument;
    if (!doc || doc === document) return true;
    try {
      const frame = doc.defaultView && doc.defaultView.frameElement;
      return !!frame && live(frame);
    } catch (e) { return false; }
  };
  const connected = (t) => live(isText(t) ? t : t.el);
  const attributeTarget = (el, name) => {
    let names = attributeTargets.get(el);
    if (!names) { names = new Map(); attributeTargets.set(el, names); }
    let t = names.get(name);
    if (!t) { t = { el, name }; names.set(name, t); }
    return t;
  };

  const marked = (el) => el.getAttribute('translate') === 'no' ||
    (el.classList && el.classList.contains('notranslate')) || el.isContentEditable;
  const skipElement = (el) => SKIP.has(el.tagName) || marked(el);

  // The element above `node`: its parent, a shadow root's host, or a frame's own element
  // (true: only its marks count, not its tag).
  const above = (node) => {
    if (node.parentElement) return [node.parentElement, false];
    const parent = node.parentNode;
    if (parent && parent.host) return [parent.host, false];
    const doc = node.nodeType === Node.DOCUMENT_NODE ? node
      : parent && parent.nodeType === Node.DOCUMENT_NODE ? parent : null;
    if (doc) {
      try { const frame = doc.defaultView && doc.defaultView.frameElement; if (frame) return [frame, true]; } catch (e) {}
    }
    return [null, false];
  };

  // Inside code, a form field, translate="no" or an editor: never translated. `own`: the
  // node is the element whose attribute is translated, and only its marks count (an
  // input's placeholder is translated, its text never).
  const excluded = (node, own) => {
    let [el, frame] = node.nodeType === Node.ELEMENT_NODE ? [node, !!own] : above(node);
    while (el) {
      if (frame ? marked(el) : skipElement(el)) return true;
      [el, frame] = above(el);
    }
    return false;
  };
  const outOfBounds = (t) => isText(t) ? excluded(t) : excluded(t.el, true);

  // The block a text belongs to: its nearest ancestor that is not inline.
  const blockOf = (node) => {
    let el = node.parentElement;
    while (el && INLINE.has(el.tagName)) el = el.parentElement;
    return el || node.parentElement || (node.parentNode && node.parentNode.host) || null;
  };

  // `targets` as one unit, translated together: a block's sentence across its links and
  // bold words keeps its context. Waits for its element to near the screen.
  const consider = (targets, block) => {
    const fresh = targets.filter((t) => {
      const value = read(t);
      return value && written.get(t) !== value && !pending.has(t);
    });
    if (!fresh.some((t) => LETTER.test(read(t)))) return;
    const first = fresh[0];
    const el = block || (isText(first) ? first.parentElement : first.el);
    if (!el) return;
    for (const t of fresh) pending.add(t);
    let units = waiting.get(el);
    if (!units) { units = []; waiting.set(el, units); visible.observe(el); }
    units.push(fresh);
  };

  const attributes = (el) => {
    if (!el.hasAttributes()) return;
    for (const name of ATTRIBUTES) {
      const value = el.getAttribute(name);
      if (value && LETTER.test(value)) consider([attributeTarget(el, name)], el);
    }
    // A named submit button sends its value with the form: that value is the site's, not
    // a label to translate.
    const type = (el.getAttribute('type') || '').toLowerCase();
    if (el.tagName === 'INPUT' && BUTTON_INPUTS.has(type) && !(type === 'submit' && el.hasAttribute('name'))) {
      const value = el.getAttribute('value');
      if (value && LETTER.test(value)) consider([attributeTarget(el, 'value')], el);
    }
  };

  const watch = (root) => {
    if (watched.has(root)) return false;
    watched.add(root);
    mutations.observe(root, OBSERVE);
    return true;
  };

  // An open shadow root's text and attributes, watched like the document. Collected each
  // time its host is (a host the page takes away and puts back); what is translated or
  // waiting already is skipped.
  const enter = (el) => {
    if (!el.shadowRoot) return;
    watch(el.shadowRoot);
    collect(el.shadowRoot);
  };

  // A same-origin frame's document (a cross-origin one can't be reached), now and after
  // each load. A load is a new document: the last one's text is let go first.
  const frame = (el) => {
    if (!frames.has(el)) { frames.add(el); el.addEventListener('load', onFrameLoad); }
    let doc = null;
    try { doc = el.contentDocument; } catch (e) {}
    if (!doc || !doc.documentElement) return;
    watch(doc);
    collect(doc.body || doc.documentElement);
  };
  const onFrameLoad = (event) => {
    if (!active) return;
    prune();
    frame(event.currentTarget);
  };

  const collect = (root) => {
    if (!root) return;
    if (root.nodeType === Node.TEXT_NODE) {
      if (!excluded(root)) consider([root], blockOf(root));
      return;
    }
    if (root.nodeType === Node.ELEMENT_NODE) {
      if (excluded(root, SKIP.has(root.tagName))) return;
      if (root.tagName === 'IFRAME' || root.tagName === 'FRAME') return frame(root);
      attributes(root);
      if (SKIP.has(root.tagName)) return;
      enter(root);
    } else if (root.nodeType !== Node.DOCUMENT_FRAGMENT_NODE) {
      return;
    }
    let unit = [], block = null;
    const close = () => { if (unit.length) consider(unit, block); unit = []; block = null; };
    const doc = root.ownerDocument || root;
    const walker = doc.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, { acceptNode: (n) => {
      if (n.nodeType !== Node.ELEMENT_NODE) return NodeFilter.FILTER_ACCEPT;
      // A block, a line break or code ends the sentence.
      if (!INLINE.has(n.tagName)) close();
      if (marked(n)) return NodeFilter.FILTER_REJECT;
      if (n.tagName === 'IFRAME' || n.tagName === 'FRAME') { frame(n); return NodeFilter.FILTER_REJECT; }
      attributes(n);
      if (SKIP.has(n.tagName)) return NodeFilter.FILTER_REJECT;
      enter(n);
      return NodeFilter.FILTER_ACCEPT;
    } });
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
      if (n.nodeType !== Node.TEXT_NODE) continue;
      const b = blockOf(n);
      if (unit.length && b !== block) close();
      if (!unit.length) block = b;
      unit.push(n);
    }
    close();
  };

  const nearScreen = (entries) => {
    for (const entry of entries) {
      if (!entry.isIntersecting) continue;
      const units = waiting.get(entry.target) || [];
      waiting.delete(entry.target);
      visible.unobserve(entry.target);
      for (const unit of units) queue.push(unit);
    }
    // The first check found nothing near the screen to translate (the text is hidden or
    // far below): the first pass is done, so the tab leaves Translating. What comes
    // into view later is translated as it does.
    if (firstCheck) {
      firstCheck = false;
      if (!reported && queue.length === 0 && inFlight === 0) { reported = true; report('translated'); }
    }
    scheduleFlush();
  };

  const scheduleFlush = () => {
    if (flushScheduled || !active) return;
    flushScheduled = true;
    setTimeout(() => { flushScheduled = false; flush(); }, 0);
  };

  // Writes a unit's translated runs back, each to the target it came from. A lone text
  // keeps its own spaces around the translation; a block's runs keep the translation's
  // spacing between them (a language without spaces between words has none to give),
  // with the block's own space at its two ends. A target the page changed meanwhile
  // keeps the page's text; a run that came back empty keeps its original (a link never
  // goes blank).
  const apply = (unit, before, after) => {
    if (!active) return;
    const lead = (s) => s.match(/^\s*/)[0], trail = (s) => s.match(/\s*$/)[0];
    unit.forEach((t, i) => {
      const original = before[i];
      if (!connected(t) || read(t) !== original || outOfBounds(t)) return;
      const run = after[i] || '';
      const core = run.trim();
      let value = core;
      if (!core) {
        // A run of only spaces between a block's runs may go: the translation's spacing
        // decides (a language without spaces between words). A run with words never
        // goes blank.
        if (!isText(t) || unit.length === 1 || LETTER.test(original)) return;
        value = run.replace(/\s+/g, ' ');
        if (value === original) return;
      } else if (isText(t)) {
        if (unit.length === 1) value = lead(original) + core + trail(original);
        else value = (i === 0 ? lead(original) : lead(run).replace(/\s+/g, ' ')) + core
          + (i === unit.length - 1 ? trail(original) : trail(run).replace(/\s+/g, ' '));
      }
      if (!originals.has(t)) originals.set(t, original);
      written.set(t, value);
      write(t, value);
    });
  };

  // A text longer than a batch, cut after sentences (or spaces) into pieces that fit.
  const split = (text) => {
    if (text.length <= BATCH_CHARS) return [text];
    const parts = [];
    let rest = text;
    while (rest.length > BATCH_CHARS) {
      const head = rest.slice(0, BATCH_CHARS);
      let cut = Math.max(head.lastIndexOf('. '), head.lastIndexOf('! '), head.lastIndexOf('? '));
      if (cut < BATCH_CHARS / 2) cut = head.lastIndexOf(' ');
      cut = cut < BATCH_CHARS / 2 ? BATCH_CHARS : cut + 1;
      parts.push(rest.slice(0, cut).trim());
      rest = rest.slice(cut);
    }
    if (rest.trim()) parts.push(rest.trim());
    return parts;
  };

  const report = (type) => h.postMessage({ type }).catch(() => {});

  // Sends units in batches. A unit is one run (a lone text or attribute, trimmed) or a
  // block's runs with their spacing, so the translator sees the whole sentence.
  const flush = () => {
    while (active && inFlight < IN_FLIGHT && queue.length > 0) {
      const batch = [], units = [];
      let chars = 0;
      while (queue.length > 0 && batch.length < BATCH_COUNT) {
        const unit = queue[0].filter((t) => {
          const value = read(t);
          return connected(t) && value && written.get(t) !== value && !outOfBounds(t);
        });
        const before = unit.map(read);
        const runs = unit.length === 1 ? [before[0].trim()] : before.map((v) => v.replace(/\s+/g, ' '));
        const size = runs.reduce((n, r) => n + r.length, 0);
        // A batch stays under the size; a text longer than a batch goes alone, in pieces.
        if (batch.length > 0 && chars + size > BATCH_CHARS) break;
        for (const t of queue.shift()) pending.delete(t);
        if (!runs.some((r) => LETTER.test(r))) continue;
        const key = runs.join('\u0001');
        if (cache.has(key)) { apply(unit, before, cache.get(key)); continue; }
        if (unit.length > 1 && size > BATCH_CHARS) {
          // A block too long for one request: its runs go one by one.
          for (const t of unit) pending.add(t);
          queue.unshift(...unit.map((t) => [t]));
          continue;
        }
        const pieces = unit.length === 1 ? split(runs[0]) : null;
        if (pieces && pieces.length > 1) {
          batch.push({ unit, before, key, pieces: pieces.length });
          for (const piece of pieces) units.push([piece]);
        } else {
          batch.push({ unit, before, key, pieces: 0 });
          units.push(runs);
        }
        chars += size;
      }
      // Nothing left to send: the first pass is done, also when none of it had letters.
      if (batch.length === 0) { if (!reported && (originals.size > 0 || inFlight === 0)) { reported = true; report('translated'); } continue; }
      inFlight++;
      const mine = run;
      h.postMessage({ type: 'translate', units }).then((answer) => {
        if (!active || mine !== run) return;
        if (!Array.isArray(answer) || answer.length !== units.length ||
            answer.some((runs, i) => !Array.isArray(runs) || runs.length !== units[i].length)) return fail(mine);
        let at = 0;
        for (const { unit, before, key, pieces } of batch) {
          let translated;
          if (pieces) { translated = [answer.slice(at, at + pieces).map((runs) => runs[0]).join(' ')]; at += pieces; }
          else { translated = answer[at]; at += 1; }
          cache.set(key, translated);
          apply(unit, before, translated);
        }
        if (!reported) { reported = true; report('translated'); }
      }, () => fail(mine)).finally(() => {
        if (mine !== run) return;
        inFlight--;
        scheduleFlush();
      });
    }
  };

  // A batch that can't be translated puts the whole page back: half a translation is
  // worse than none.
  const fail = (mine) => {
    if (!active || failed || mine !== run) return;
    failed = true;
    restore();
    report('failed');
  };

  const onMutations = (list) => {
    records.push(...list);
    if (mutationTimer) return;
    mutationTimer = setTimeout(() => {
      mutationTimer = 0;
      // A copy for the reader is made inside one dispatch; one left open was the page's.
      swapped = null;
      const batch = records; records = [];
      let removed = false;
      for (const record of batch) {
        if (record.type === 'characterData') {
          const node = record.target;
          if (written.get(node) === node.nodeValue) continue;
          // The page changed text Plain had translated: its new text is the original now.
          originals.delete(node); written.delete(node);
          if (live(node) && !excluded(node)) consider([node], blockOf(node));
        } else if (record.type === 'attributes') {
          const el = record.target;
          const names = attributeTargets.get(el);
          const t = names && names.get(record.attributeName);
          if (t && written.get(t) === el.getAttribute(record.attributeName)) continue;
          if (t) { originals.delete(t); written.delete(t); }
          if (live(el) && !excluded(el, true)) attributes(el);
        } else {
          for (const node of record.addedNodes) if (live(node)) collect(node);
          if (record.removedNodes.length > 0) removed = true;
        }
      }
      if (removed) prune();
    }, MUTATION_DELAY);
  };

  // What left the page (removed, or in a frame that left or loaded another document) is
  // let go, so an endless page doesn't keep it alive. A text Plain translated gets its
  // original back first, in case the page puts it back.
  const prune = () => {
        for (const el of frames) {
          if (live(el)) continue;
          el.removeEventListener('load', onFrameLoad);
          frames.delete(el);
        }
        for (const [t, original] of originals) {
          if (connected(t)) continue;
          if (read(t) === written.get(t)) write(t, original);
          originals.delete(t); written.delete(t);
        }
        for (const [el, units] of waiting) {
          if (!live(el)) {
            for (const unit of units) for (const t of unit) pending.delete(t);
            waiting.delete(el); visible.unobserve(el);
            continue;
          }
          const kept = units.map((unit) => unit.filter((t) => {
            if (connected(t)) return true;
            pending.delete(t);
            return false;
          })).filter((unit) => unit.length > 0);
          waiting.set(el, kept);
        }
  };

  const start = () => {
    if (active) return;
    active = true; reported = false; failed = false; firstCheck = true; run++; inFlight = 0;
    visible = new IntersectionObserver(nearScreen, { rootMargin: '150% 0px' });
    mutations = new MutationObserver(onMutations);
    watched = new WeakSet();
    const top = document.body || document.documentElement;
    watched.add(document);
    mutations.observe(top, OBSERVE);
    collect(top);
    if (waiting.size === 0) report('translated');
  };

  const restore = () => {
    active = false;
    if (visible) visible.disconnect();
    if (mutations) mutations.disconnect();
    clearTimeout(mutationTimer); mutationTimer = 0; records = [];
    for (const el of frames) el.removeEventListener('load', onFrameLoad);
    frames = new Set();
    for (const [t, original] of originals) {
      if (read(t) === written.get(t)) write(t, original);
    }
    originals = new Map(); written = new Map(); waiting = new Map(); queue = []; pending = new Set();
  };

  // The reader reads the article from a copy of the page, made by its own world between
  // these two events (ReaderExtractor). Event listeners of every world run at once,
  // inside the dispatch: the original text is in place for the copy and the translation
  // back before anything paints, so the reader (and a reading-list copy) gets the
  // site's own words, and the reader then follows the translation itself. A page that
  // sends the first event alone changes nothing for long: the observer sees the text
  // change under Plain's writes and translates it again.
  let swapped = null;
  document.addEventListener('plain-translate-original', () => {
    if (!active || swapped) return;
    swapped = [];
    for (const [t, original] of originals) {
      if (read(t) !== written.get(t)) continue;
      write(t, original);
      swapped.push(t);
    }
  });
  document.addEventListener('plain-translate-translated', () => {
    if (!swapped) return;
    for (const t of swapped) if (read(t) === originals.get(t) && written.has(t)) write(t, written.get(t));
    swapped = null;
  });

  globalThis.__plainTranslate = { start, restore };
})();globalThis.__plainTranslate.start();
true;