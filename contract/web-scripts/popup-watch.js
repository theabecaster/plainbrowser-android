(() => {
  const open = window.open;
  if (typeof open !== 'function') return;
  // The page's own globals may change later: what the watch needs is kept now.
  const apply = Reflect.apply, toText = String, URLType = URL, activation = navigator.userActivation;
  const handlers = window.webkit && window.webkit.messageHandlers;
  let posts = 0;
  const tapped = () => activation ? activation.isActive : true;
  const post = (url, features) => {
    // A page that tries in a loop: past this many, nothing more is sent.
    if (++posts > 100) return;
    try { (handlers || window.webkit.messageHandlers).plainPopup.postMessage({ url, features }); } catch (e) {}
  };
  const resolve = (text) => {
    if (!text.trim()) return null;
    try { return new URLType(text, document.baseURI).href; } catch (e) { return null; }
  };
  // The plain substring rule HeldPopup.protections uses: a call naming noopener or
  // noreferrer anywhere may return null although it opened.
  const severs = (features) => /noopener|noreferrer/i.test(features);
  const wrapped = { open(...args) {
    const active = tapped();
    // Read once, before the call, as the browser reads them.
    const url = args.length > 0 && args[0] !== undefined ? toText(args[0]) : '';
    const features = args.length > 2 && args[2] !== undefined ? toText(args[2]) : '';
    const call = [url, args.length > 1 ? args[1] : undefined, features].slice(0, Math.max(args.length, 1));
    const opened = apply(open, this === undefined || this === null ? window : this, call);
    if (opened) return opened;
    try {
      if (active && severs(features)) return opened;
      const address = resolve(url);
      if (address) post(address, features);
    } catch (e) {}
    return opened;
  } }.open;
  try { Object.defineProperty(window, 'open', { value: wrapped, writable: true, configurable: true, enumerable: true }); } catch (e) {}
})();