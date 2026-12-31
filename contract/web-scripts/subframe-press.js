(() => {
  // The first time someone types in this document or frame (a field, an editable area, a
  // shadow root, any origin), once: a fold never reloads typed text away
  // (`WebViewPool+ContentMode`). `input` comes only from the user and editing commands.
  // A page back from the back-forward cache keeps what was typed: it says so again.
  let typed = false;
  const tell = () => {
    try { webkit.messageHandlers.plainPress.postMessage('typed'); } catch (e) {}
  };
  addEventListener('input', () => { if (!typed) { typed = true; tell(); } }, { passive: true, capture: true });
  addEventListener('pageshow', (e) => { if (e.persisted && typed) tell(); });
  // A field took the keys, or lost them, in any frame: the shell shows the site's address
  // before anything is typed (frameless mode). The keyboard's own notices do not come with a
  // hardware keyboard.
  const takesText = (e) => {
    const el = e.composedPath ? e.composedPath()[0] : e.target;
    if (!el || el.nodeType !== 1) return false;
    if (el.isContentEditable || el.tagName === 'TEXTAREA') return true;
    // A list opens a menu: nothing is typed.
    // An element that keeps its inside to itself (a closed shadow root) is all that shows of a
    // field in it: whatever may have one counts as a field, unless it says it is a plain control.
    // The page's own focus does not (body cannot be told apart, and `tabindex="-1"` is where pages
    // put it themselves: a skip link's target, a heading, a dialog).
    const mayHold = el.tagName.includes('-')
      || /^(ARTICLE|ASIDE|BLOCKQUOTE|DIV|FOOTER|H[1-6]|HEADER|MAIN|NAV|P|SECTION|SPAN)$/.test(el.tagName);
    const isControl = /^(button|link|checkbox|radio|switch|tab|menuitem(checkbox|radio)?|option|treeitem|slider)$/
      .test((el.getAttribute('role') || '').trim().toLowerCase());
    const isPages = !el.tagName.includes('-') && parseInt(el.getAttribute('tabindex'), 10) < 0;
    if (!el.shadowRoot && mayHold && !isControl && !isPages) return true;
    return el.tagName === 'INPUT'
      && !['button', 'submit', 'reset', 'image', 'checkbox', 'radio', 'range', 'color', 'file'].includes(el.type);
  };
  const tellFocus = (word) => (e) => {
    if (!takesText(e)) return;
    try { webkit.messageHandlers.plainPress.postMessage(word); } catch (err) {}
  };
  addEventListener('focusin', tellFocus('field'), { passive: true, capture: true });
  addEventListener('focusout', tellFocus('noField'), { passive: true, capture: true });
  // Whether a field has the keys now; null where it can't be told (they are in a frame).
  globalThis.plainFieldHasKeys = () => {
    let el = document.activeElement;
    while (el && el.shadowRoot && el.shadowRoot.activeElement) el = el.shadowRoot.activeElement;
    return el && el.tagName === 'IFRAME' ? null : takesText({ target: el });
  };
  if (window === window.top) return;
  let last = 0;
  addEventListener('pointerdown', (event) => {
    if (!event.isTrusted) return;
    // At most one message per 100 ms, so a page can't flood the app.
    const now = Date.now();
    if (now - last < 100) return;
    last = now;
    const target = event.target;
    const image = target && target.closest ? target.closest('img') : null;
    const press = { at: now };
    const src = image ? (image.currentSrc || image.src) : '';
    // A huge inline (`data:`) picture is not sent with every press.
    if (src && src.length <= 65536) {
      const link = image.closest('a[href]');
      press.src = src;
      press.href = link ? link.href : null;
    }
    try { webkit.messageHandlers.plainPress.postMessage(press); } catch (e) {}
  }, { passive: true, capture: true });
})();