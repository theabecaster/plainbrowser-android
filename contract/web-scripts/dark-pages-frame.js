// Plain dark frames
(() => {
  if (window === window.top || !/^https?:$/.test(location.protocol)) return;
  let top = null;
  try { top = window.top.__plainDarkPages || null; } catch (e) {}
  if (!top) return;
  let asked = false;
  const ask = () => {
    if (asked || globalThis.__plainDarkPages) return;
    asked = true;
    try { webkit.messageHandlers.plainDarkPages.postMessage({ frame: true }); } catch (e) {}
  };
  globalThis.__plainDarkFrame = ask;
  if (!top.framesWanted) return;
  const guard = new CSSStyleSheet();
  guard.replaceSync('html, body { background-color: ' + top.guardColor + ' !important; }');
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, guard];
  globalThis.__plainDarkFrameGuard = guard;
  ask();
})();