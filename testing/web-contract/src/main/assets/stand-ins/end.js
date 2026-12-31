// The control: the same work as in start.js, at the end of the document. A page's first script must see nothing of it.
(() => {
  const root = document.documentElement, isPage = window.top === window, style = document.createElement('style');
  style.textContent = '#stand-in-end { opacity: 0 !important; }' + (isPage ? ' html { zoom: 1.5; }' : '');
  root.append(style);
  if (isPage) sessionStorage.setItem('stand-in-end', 'kept');
  root.setAttribute('data-stand-in-end', Date.now());
})();
