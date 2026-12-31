const textTypes = ['', 'text', 'search', 'email', 'url', 'tel', 'password', 'number', 'date',
  'datetime-local', 'month', 'week', 'time'];
const roots = (doc) => {
  const found = [doc];
  for (const el of doc.querySelectorAll('*')) if (el.shadowRoot) found.push(...roots(el.shadowRoot));
  return found;
};
const changedIn = (root) => {
  if (root.designMode === 'on') return true;
  for (const el of root.querySelectorAll('input, textarea, select')) {
    const type = (el.type || '').toLowerCase();
    if (el.tagName === 'SELECT') {
      // With no option marked selected, a single select shows its first one.
      const options = Array.from(el.options);
      const marked = options.some((option) => option.defaultSelected);
      if (el.multiple || marked) {
        if (options.some((option) => option.selected !== option.defaultSelected)) return true;
      } else if (el.selectedIndex > 0) {
        return true;
      }
    } else if (type === 'checkbox' || type === 'radio') {
      if (el.checked !== el.defaultChecked) return true;
    } else if (el.tagName === 'TEXTAREA' || textTypes.includes(type)) {
      if (el.value !== el.defaultValue) return true;
    } else if (type === 'file' && el.files && el.files.length) {
      return true;
    }
  }
  for (const frame of root.querySelectorAll('iframe')) {
    try { if (frame.contentDocument && changed(frame.contentDocument)) return true; } catch (e) {}
  }
  return false;
};
const changed = (doc) => roots(doc).some(changedIn);
const editingIn = (doc) => {
  const el = doc.activeElement;
  if (!el) return false;
  // Focus inside a web component: follow it into an open shadow root; a closed one can't
  // be read, so a focused custom element counts as editing.
  if (el.shadowRoot && el.shadowRoot.activeElement) return editingIn(el.shadowRoot);
  if (el.tagName.includes('-') && !el.shadowRoot) return true;
  if (el.isContentEditable) return true;
  if (el.tagName === 'TEXTAREA') return true;
  if (el.tagName === 'INPUT') {
    return !['button', 'submit', 'reset', 'image', 'hidden', 'checkbox', 'radio', 'range', 'color', 'file']
      .includes((el.type || '').toLowerCase());
  }
  if (el.tagName === 'IFRAME') {
    try { return el.contentDocument ? editingIn(el.contentDocument) : true; } catch (e) { return true; }
  }
  return false;
};
const edge = Math.max(0, topInset) + 1;
// The first element under the edge that scrolls with the page: a sticky or fixed header
// (or anything inside one) stays put, so it can't tell where the reader was.
const pinned = (node) => {
  for (let n = node; n && n !== document.body && n !== document.documentElement; n = n.parentElement) {
    const position = getComputedStyle(n).position;
    if (position === 'fixed' || position === 'sticky') return true;
  }
  return false;
};
// The edge can fall in the gap between two blocks (a margin is the body's): look a little
// lower for content, and remember how far above it the edge was.
const content = (node) => node !== document.body && node !== document.documentElement && !pinned(node);
let el = null;
for (const dy of [0, 8, 16, 32, 48, 64, 96]) {
  const y = Math.min(edge + dy, innerHeight - 1);
  el = document.elementsFromPoint(innerWidth / 2, y).find(content) || null;
  if (el) break;
}
let anchor = null;
if (el && el !== document.body && el !== document.documentElement) {
  const rect = el.getBoundingClientRect();
  // Negative when the edge is in the gap above the element.
  const into = rect.height > 0 ? Math.min(1, (edge - rect.top) / rect.height) : 0;
  let id = null, path = [], node = el;
  while (node && node !== document.body) {
    if (node.id) { id = node.id; break; }
    const parent = node.parentElement;
    if (!parent) break;
    path.unshift(Array.prototype.indexOf.call(parent.children, node));
    node = parent;
  }
  anchor = { id, path, into, text: (el.textContent || '').trim().slice(0, 40) };
}
const scroller = document.scrollingElement || document.documentElement;
const range = scroller.scrollHeight - innerHeight;
return {
  typed: changed(document),
  editing: editingIn(document),
  desktop: navigator.platform === 'MacIntel',
  anchor,
  fraction: range > 0 ? scrollY / range : 0,
  scrolled: scrollY > 0
};