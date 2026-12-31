// Tells once that this document has a field in which AutoFill could work: then its world gets its script (docs/decisions.md, "Page scripts").
// It looks for the kinds that AutoFill's own `isField` takes, and reads nothing that somebody typed.
(() => {
  const kinds = {{skipped}}.map((type) => `:not([type="${type}" i])`).join('');
  const fields = `select,textarea,input${kinds}`;
  let isTold = false;
  const tell = () => {
    if (isTold) return;
    isTold = __plain.hasField = true;
    removeEventListener('focusin', focused, true);
    __plain.tellField();
  };
  const focused = (event) => {
    const at = event.composedPath()[0];
    if (event.isTrusted && at && at.matches && at.matches(fields)) tell();
  };
  const look = () => { if (!isTold && document.querySelector(fields)) tell(); };
  // One that comes later, or stands inside a component, counts when somebody goes into it.
  addEventListener('focusin', focused, true);
  const start = () => {
    look();
    // AutoFill looks at a frame a second time, for a payment provider that builds its fields late.
    if (window !== window.top) setTimeout(look, 1500);
  };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start, { once: true }); else start();
})();
