(() => {
  addEventListener('pointerdown', (event) => {
    if (!event.isTrusted) return;
    globalThis.__plainPressed = event.target;
    globalThis.__plainPressedAt = Date.now();
  }, { passive: true, capture: true });
})();