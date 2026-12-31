// Stands in for scripts of document start that Plain has not got yet: the zoom rule and the stored values of a tab that comes back (docs/plan/02, 2.3).
// A sheet in every frame, zoom and storage in the page alone. When it ran stands on the root.
(() => {
  const root = document.documentElement, isPage = window.top === window, style = document.createElement('style');
  style.textContent = '#stand-in-start { opacity: 0 !important; }' + (isPage ? ' html { zoom: 1.25; }' : '');
  root.append(style);
  if (isPage) sessionStorage.setItem('stand-in-start', 'kept');
  root.setAttribute('data-stand-in-start', Date.now());
})();
