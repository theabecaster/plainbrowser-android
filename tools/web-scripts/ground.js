// Tells the app the colour that lies under the page: the backgrounds of the root and the body, laid over the colour of the empty canvas as the engine draws them.
// The iPhone has it from WebKit (`underPageBackgroundColor`). A page may change it at every frame, so it is read in an idle moment, at most once in {{ground_wait}} ms.
(() => {
  const wait = {{ground_wait}};
  const night = matchMedia('(prefers-color-scheme: dark)');
  let told = null, last = -Infinity, isAsked = false, root = null, body = null, pen = null;

  // Chromium's two colours of a page that has none.
  const canvas = () => {
    let scheme = getComputedStyle(root).colorScheme;
    if (scheme === 'normal') scheme = document.querySelector('meta[name="color-scheme" i]')?.content.toLowerCase() ?? '';
    const words = scheme.split(/\s+/);
    return words.includes('dark') && (night.matches || !words.includes('light')) ? [18, 18, 18] : [255, 255, 255];
  };
  const laid = (under, color) => {
    const plain = /^rgba?\((\d+), (\d+), (\d+)(?:, ([\d.e-]+))?\)$/.exec(color);
    if (plain) return under.map((part, at) => part + (plain[at + 1] - part) * (plain[4] ?? 1));
    // Every other way to write a colour (`oklch`, `color`): the engine's own pen knows it.
    pen ??= new OffscreenCanvas(1, 1).getContext('2d', { willReadFrequently: true });
    for (const next of [`rgb(${under.map(Math.round).join()})`, color]) {
      pen.fillStyle = next;
      pen.fillRect(0, 0, 1, 1);
    }
    return [...pen.getImageData(0, 0, 1, 1).data].slice(0, 3);
  };

  // Only until the first change: a look is due then, and what else changes until it comes is in it. A page may put another body in its place.
  const watcher = new MutationObserver(() => want());
  const watch = () => {
    root = document.documentElement;
    body = document.body;
    watcher.observe(document, { childList: true });
    if (root) watcher.observe(root, { attributes: true, childList: true });
    if (body) watcher.observe(body, { attributes: true });
  };
  const read = () => {
    isAsked = false;
    last = performance.now();
    watch();
    if (!root) return;
    const parts = [root, body].reduce((under, element) => (element ? laid(under, getComputedStyle(element).backgroundColor) : under), canvas());
    const color = '#' + parts.map((part) => Math.round(part).toString(16).padStart(2, '0')).join('');
    if (color !== told) webkit.messageHandlers.plainGround.postMessage(told = color);
  };
  const want = () => {
    if (isAsked) return;
    isAsked = true;
    watcher.disconnect();
    setTimeout(() => requestIdleCallback(read, { timeout: wait }), Math.max(0, last + wait - performance.now()));
  };

  // Whichever is first: something is drawn, or all of the document is there.
  new PerformanceObserver(want).observe({ type: 'paint', buffered: true });
  document.addEventListener('DOMContentLoaded', want, { once: true });
  addEventListener('load', want, { once: true });
  night.addEventListener('change', want);
  // The value during a transition is one on the way.
  for (const type of ['transitionend', 'animationend']) addEventListener(type, (event) => { if (event.target === root || event.target === body) want(); }, true);
  addEventListener('pageshow', (event) => { if (event.persisted) { told = null; want(); } });
})();
