// The first script of every page here, put into its head by the server: what a page can see of Plain before anything else of it ran.
window.seen = (() => {
  const strange = (name) => /plain|webkit$/i.test(name) || /^p[0-9a-f]{32}$/.test(name);
  const names = [...Object.getOwnPropertyNames(window), ...Object.getOwnPropertyNames(document)].filter(strange);
  return { names, webkit: 'webkit' in window, wrapped: !/\[native code\]/.test(Function.prototype.toString.call(window.open)), sheets: document.adoptedStyleSheets.length, at: performance.now() };
})();
// How often something happened here, for a page that comes back.
window.shown = 0;
addEventListener('pageshow', (event) => { window.shown += 1; window.wasCached = event.persisted; });
