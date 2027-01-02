// Lays a page out as wide as on a desktop, whatever its viewport tag says: one without a tag is that wide by itself. Before the page's own scripts, which read its width.
(() => {
  if (window !== top) return;
  const asWide = () => `width=${Math.max({{desktop_width}}, outerWidth || 0)}`;
  let wide = asWide(), sets = 0;
  const isViewport = (node) => node.localName === 'meta' && (node.getAttribute('name') ?? '').trim().toLowerCase() === 'viewport';
  // The engine fits a page to the screen only where its first scale changes, and keeps the one of a tag that said a width of its own.
  const fit = (node) => {
    node.setAttribute('content', `${wide}, initial-scale=1`);
    node.setAttribute('content', wide);
  };
  // A page that sets its own again each time has it in the end, or the two would never stop.
  const widen = (node) => {
    if (!isViewport(node) || node.getAttribute('content') === wide || sets >= 10) return;
    if (!sets++) setTimeout(() => { sets = 0; }, 1000);
    fit(node);
  };
  const lastTag = () => [...document.querySelectorAll('meta')].findLast(isViewport);
  new MutationObserver((changes) => {
    for (const change of changes) {
      if (change.type === 'attributes') widen(change.target);
      for (const node of change.addedNodes) {
        if (node.nodeType !== 1) continue;
        widen(node);
        node.querySelectorAll('meta').forEach(widen);
      }
    }
  }).observe(document, { childList: true, subtree: true, attributes: true, attributeFilter: ['content', 'name'] });
  // A page that is at scale 1 and not whole by its first frames is made whole again, until somebody touches it or a moment after its load: later its scale is a person's,
  // also by Find or a field.
  const hands = ['pointerdown', 'wheel', 'keydown'], view = visualViewport;
  const look = () => {
    if (Math.abs(view.scale - 1) > .001 || view.width >= innerWidth - 1) return;
    const tag = lastTag();
    if (tag) return fit(tag);
    // A page without one has it for this moment only.
    const own = document.createElement('meta');
    own.setAttribute('name', 'viewport');
    (document.head ?? document.documentElement)?.append(own);
    fit(own);
    own.remove();
  };
  // The window has another width: unfolded, turned or beside another app.
  addEventListener('resize', () => {
    if (!outerWidth || asWide() === wide) return;
    wide = asWide();
    const tag = lastTag();
    if (tag) fit(tag);
  });
  const leave = () => {
    view.removeEventListener('resize', look);
    for (const hand of hands) removeEventListener(hand, leave, true);
  };
  view.addEventListener('resize', look);
  for (const hand of hands) addEventListener(hand, leave, { capture: true, passive: true });
  addEventListener('load', () => setTimeout(leave, {{scale_wait}}), { once: true });
})();
