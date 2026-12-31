// Plain's one script in the page's own world, the first of all in every document. The scripts of 3.7 for that world stand inside it, so
// that what they send with is a variable no page can reach. Nothing here is worth anything to a page that gets it all the same
// (docs/decisions.md, "Page scripts"): by the key it may ask for a held window, and say once that this world belongs to this document.
//   h key        this world is here, said when the app asks for it
(() => {
  // As in WebKit, where a page has none: gone, not empty, so that a page takes its other way. A page's empty frame still has it; what shuts
  // that door is `PlainApplication.checkCallingOrSelfPermission`.
  delete Navigator.prototype.vibrate;
  const name = {{object}}, asks = {{asks}}, offers = {{offers}};
  const port = window[name];
  if (!port) return;
  delete window[name];
  const page = document;
  // A page may change every global later: what is used after its first script is kept here.
  const apply = Reflect.apply, stringify = JSON.stringify, dispatch = EventTarget.prototype.dispatchEvent, Notice = CustomEvent;
  const key = Array.from(crypto.getRandomValues(new Uint8Array(16)), (byte) => byte.toString(16).padStart(2, '0')).join('');
  page.addEventListener(asks, () => { page.dispatchEvent(new CustomEvent(offers, { detail: key })); }, { once: true });
  // The object is called as its own method, and never handed to a function that a page may have changed in a frame's window before.
  page.addEventListener(key + 'h', () => { port.postMessage('h' + key); });
  const tell = (detail) => { apply(dispatch, page, [new Notice(key, { detail })]); };
  const plainPage = (message) => {
    if (message.type === 'passkey') return tell('k');
    const url = message.url, features = message.features;
    if (message.type !== 'popup' || typeof url !== 'string' || typeof features !== 'string' || url.length > {{url_limit}}) return;
    // Only plain texts are written as JSON: no `toJSON` of the page is asked.
    tell('p' + stringify(url) + '\n' + stringify(features.length > {{features_limit}} ? 'noopener,noreferrer' : features));
  };
/*{{scripts}}*/
})();
