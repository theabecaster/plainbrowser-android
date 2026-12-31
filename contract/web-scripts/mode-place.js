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
const answer = { anchor, fraction: range > 0 ? scrollY / range : 0, scrolled: scrollY > 0,
  width: innerWidth, y: Math.round(scrollY) };
// Never at the cost of the answer.
try { // A page's element of this name would answer here too.
const last = globalThis.plainLineHold instanceof Object && globalThis.plainLineHold.line ? globalThis.plainLineHold : null;
if (last) last.stop();
globalThis.plainLineHold = null;
const active = document.activeElement;
const typing = active && (active.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT', 'IFRAME'].includes(active.tagName));
const snaps = [document.documentElement, document.body].some((node) => {
  const type = node && getComputedStyle(node).scrollSnapType;
  return type && type !== 'none';
});
if (holds && scrollY > 0 && !typing && !snaps && Math.abs((visualViewport ? visualViewport.scale : 1) - 1) < 0.01) {
  // Where a letter's line is; null once the letter is gone or not shown.
const letterTop = (node, offset) => {
  if (!node.isConnected || offset >= node.length) return null;
  const letter = document.createRange();
  letter.setStart(node, offset);
  letter.setEnd(node, offset + 1);
  const rect = letter.getClientRects()[0];
  return rect && rect.height > 0 ? rect.top : null;
};
const letterAt = (x, y) => {
  const caret = document.caretRangeFromPoint(x, y);
  const node = caret && caret.startContainer;
  return node && node.nodeType === Node.TEXT_NODE && node.length > 0
    ? { node, offset: Math.min(caret.startOffset, node.length - 1) } : null;
};
const findLine = () => {
  // How far down a fixed or sticky header reaches: a line it cuts is not a whole one.
  let covered = 0;
  for (let y = 1; y < innerHeight * 0.4; y += 8) {
    if (pinned(document.elementFromPoint(innerWidth / 2, y))) { covered = y; continue; }
    const under = letterAt(innerWidth / 2, y);
    if (!under || pinned(under.node.parentElement)) continue;
    const top = letterTop(under.node, under.offset);
    if (top === null || top < covered || top > y + 8) continue;
    // The letter the line starts with: the text goes on from it at any width.
    let block = under.node.parentElement;
    while (block.parentElement && getComputedStyle(block).display.startsWith('inline')) block = block.parentElement;
    const box = block.getBoundingClientRect();
    const start = getComputedStyle(block).direction === 'rtl' ? Math.min(box.right, innerWidth) - 2 : Math.max(box.left, 0) + 2;
    const first = letterAt(start, top + 4);
    for (const step of [0, 1]) {
      if (first && block.contains(first.node) && Math.abs((letterTop(first.node, first.offset + step) ?? -99) - top) < 2) {
        return { node: new WeakRef(first.node), offset: first.offset + step, top };
      }
    }
    return { node: new WeakRef(under.node), offset: under.offset, top };
  }
  const box = document.elementsFromPoint(innerWidth / 2, 1).find(content);
  const rect = box && box.getBoundingClientRect();
  return rect && rect.height > 0 ? { node: new WeakRef(box), into: -rect.top / rect.height, top: 0 } : null;
};
// Where the line is now; null once it is gone or not shown.
const lineTop = (line) => {
  const node = line.node.deref();
  if (!node || !node.isConnected) return null;
  if (line.offset !== undefined) return letterTop(node, line.offset);
  const rect = node.getBoundingClientRect();
  return rect.height > 0 ? rect.top + rect.height * line.into : null;
};
  const line = last && Math.abs(scrollY - last.leftAt) < 1 && innerWidth === last.width && lineTop(last.line) !== null
    ? last.line : findLine();
  if (line) {
    // Frameless, or a reload, was putting the page back: the window's own change is this one's to answer.
    for (const other of [globalThis.plainReading, globalThis.plainRestore]) {
      if (other instanceof Object && other.stop instanceof Function) other.stop();
    }
    const hold = { line, leftAt: scrollY, width: innerWidth };
    const inputs = ['touchstart', 'wheel', 'pointerdown', 'keydown'];
    let until = 0, limit = 0, wide = innerWidth, drawing = false, stopped = false, moves = 0;
    const put = () => {
      const top = lineTop(line);
      // Gone, or something else keeps moving the page: it is theirs.
      if (top === null || moves > 12) return hold.stop();
      const end = Math.max(0, (document.scrollingElement || document.documentElement).scrollHeight - innerHeight);
      const goal = Math.min(Math.max(0, scrollY + top - line.top), end);
      if (Math.abs(goal - scrollY) >= 1) {
        moves += 1;
        scrollTo({ left: scrollX, top: goal, behavior: 'instant' });
      }
      hold.leftAt = scrollY;
      hold.width = innerWidth;
    };
    const renew = () => {
      const now = performance.now();
      // The hard end: only a width that is still changing (a divider, a window) moves it.
      if (!limit || innerWidth !== wide) { wide = innerWidth; limit = now + 1500; }
      until = Math.min(now + 250, limit);
      moves = 0;
    };
    const draw = () => {
      if (stopped) return;
      // A new width can reach a frame before its resize event; a frame can come late.
      if (innerWidth !== wide) renew();
      if (performance.now() >= limit) return hold.stop();
      put();
      if (!stopped && performance.now() < until) requestAnimationFrame(draw); else hold.stop();
    };
    const resized = () => {
      renew();
      if (performance.now() >= limit) return hold.stop();
      put();
      if (!drawing && !stopped) { drawing = true; requestAnimationFrame(draw); }
    };
    // After the page's own resize listeners: one that scrolled the page knows better.
    const answered = () => { if (Math.abs(scrollY - hold.leftAt) >= 1) hold.stop(); };
    // The new layout can be drawn a frame before the resize event comes, longer while the app
    // is busy with the fold: the observer answers in the frame of the layout itself.
    // A new height alone corrects the line and renews nothing: a page may grow for ever.
    const watch = new ResizeObserver(() => {
      if (innerWidth !== wide) resized(); else if (drawing && performance.now() < limit) put();
    });
    // Long enough for a divider dragged before the page gets its new width.
    const waited = setTimeout(() => { if (!drawing) hold.stop(); }, 10000);
    hold.stop = () => {
      stopped = true;
      clearTimeout(waited);
      watch.disconnect();
      removeEventListener('resize', resized, true);
      removeEventListener('resize', answered);
      for (const type of inputs) removeEventListener(type, hold.stop, { capture: true });
    };
    globalThis.plainLineHold = hold;
    addEventListener('resize', resized, true);
    addEventListener('resize', answered);
    watch.observe(document.documentElement);
    for (const type of inputs) addEventListener(type, hold.stop, { capture: true, passive: true });
  }
} } catch (e) {}
return answer;