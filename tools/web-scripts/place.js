// Tells the app what the page needs to come back once its view or Plain is gone: [x, y, height, storage]. How far it is scrolled is told whenever a scroll has
// come to rest. What the site keeps in `sessionStorage` changes without an event, so it is read as the page goes out of sight and when the app asks.
(() => {
  const most = {{place_limit}};
  const storage = () => {
    try {
      const all = [];
      let size = 0;
      for (let at = 0; at < sessionStorage.length; at++) {
        const name = sessionStorage.key(at), value = sessionStorage.getItem(name);
        if ((size += name.length + value.length) > most) return [];
        all.push([name, value]);
      }
      return all;
    } catch {
      return []; // a page without a site of its own
    }
  };
  const place = () => [scrollX, scrollY, document.documentElement?.scrollHeight ?? 0];
  globalThis.__plainPlace = () => [...place(), storage()];
  let last = '';
  const tell = (told) => {
    const text = JSON.stringify(told);
    if (text === last) return;
    last = text;
    webkit.messageHandlers.plainPlace.postMessage(told);
  };
  document.addEventListener('scrollend', (event) => { if (event.isTrusted && event.target === document) tell(place()); }, { passive: true });
  // A page that ends is hidden after its `pagehide`. The engine would not keep one for Back that speaks then, and the app needs the next page's place by that time.
  let isGoing = false;
  addEventListener('pagehide', (event) => { if (event.isTrusted) isGoing = true; });
  document.addEventListener('visibilitychange', (event) => { if (event.isTrusted && !isGoing && document.visibilityState === 'hidden') tell(globalThis.__plainPlace()); });
  // Back from there: the app has another page's place.
  addEventListener('pageshow', (event) => {
    if (!event.isTrusted || !event.persisted) return;
    isGoing = false;
    last = '';
    tell(place());
  });
})();
