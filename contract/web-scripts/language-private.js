(() => {
  if (window !== window.top || !/^https?:$/.test(location.protocol)) return;
  const h = globalThis.webkit && webkit.messageHandlers && webkit.messageHandlers.plainTranslate;
  if (!h) return;
  const SKIP = /^(SCRIPT|STYLE|NOSCRIPT|TEMPLATE|CODE|PRE|TEXTAREA|SVG|MATH)$/;
  const sample = () => {
    const root = document.body || document.documentElement;
    if (!root) return '';
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, { acceptNode: (n) =>
      n.parentElement && SKIP.test(n.parentElement.tagName) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT });
    let text = '';
    while (text.length < 2000 && walker.nextNode()) {
      const t = walker.currentNode.nodeValue.trim();
      if (t.length > 1) text += t + ' ';
    }
    return text.slice(0, 2000);
  };
  // Text that may hold a package tracking code (six digits, spaced or not): a few short
  // pieces, read by the app for the page menu's Save Package (tracking-codes §7.4). Never
  // in a private tab, whose script has none of this.
  const codes = () => {
    if (!false) return '';
    const root = document.body;
    if (!root) return '';
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, { acceptNode: (n) =>
      n.parentElement && SKIP.test(n.parentElement.tagName) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT });
    const found = [];
    let read = 0;
    while (found.length < 30 && read < 200000 && walker.nextNode()) {
      const t = walker.currentNode.nodeValue;
      read += t.length;
      if ((t.match(/[0-9]/g) || []).length >= 6) found.push(t.trim().slice(0, 300));
    }
    return found.join('\n');
  };
  const report = (text) => h.postMessage({ type: 'language', lang: document.documentElement.lang || '', sample: text, codes: codes() }).catch(() => {});
  // A page shown again from the back-forward cache commits as a new page: its translation
  // (if any) is undone and its language reported again.
  addEventListener('pageshow', (event) => {
    if (!event.persisted) return;
    if (globalThis.__plainTranslate) globalThis.__plainTranslate.restore();
    report(sample());
  });
  const first = sample();
  // A page that builds its text with script has little at document end: wait for load.
  if (first.length >= 500 || document.readyState === 'complete') report(first);
  else addEventListener('load', () => report(sample()), { once: true });
})();