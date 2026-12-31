(() => {
  const seen = new Set([location.origin]);
  const onDown = (event) => {
    const link = event.target && event.target.closest ? event.target.closest('a[href]') : null;
    if (!link) return;
    let origin;
    try { origin = new URL(link.href, location.href).origin; } catch (e) { return; }
    if (!origin.startsWith('http') || seen.has(origin)) return;
    seen.add(origin);
    const hint = document.createElement('link');
    hint.rel = 'preconnect';
    hint.href = origin;
    (document.head || document.documentElement).appendChild(hint);
  };
  addEventListener('touchstart', onDown, { passive: true, capture: true });
  addEventListener('pointerdown', onDown, { passive: true, capture: true });
})();