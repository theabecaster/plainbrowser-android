(() => {
  if (window === window.top || !/^https?:$/.test(location.protocol)) return;
  const h = globalThis.webkit && webkit.messageHandlers && webkit.messageHandlers.plainCookieBanners;
  if (h) h.postMessage({ type: 'frame', url: location.href }).catch(() => {});
})();