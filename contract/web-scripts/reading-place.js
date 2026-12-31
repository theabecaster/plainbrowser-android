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
const kinds = ['touchstart', 'wheel', 'pointerdown', 'keydown'];
// One keeper: a line held through a fold, or a reload's way back, is let go where it is, and this one goes on.
for (const other of [globalThis.plainLineHold, globalThis.plainReading, globalThis.plainRestore]) {
  if (other instanceof Object && other.stop instanceof Function) other.stop();
}
const reading = { time: performance.now(), width: innerWidth, height: innerHeight, x: scrollX, moved: false };
const move = () => { reading.moved = true; };
reading.stop = () => { move(); for (const kind of kinds) removeEventListener(kind, move, { capture: true }); };
for (const kind of kinds) addEventListener(kind, move, { capture: true, passive: true });
// The line a fold would hold, or the part of a picture. Zoomed in, the share of the element stands for it.
try {
  if (Math.abs((visualViewport ? visualViewport.scale : 1) - 1) < 0.01) reading.line = findLine();
} catch (e) {}
globalThis.plainReading = reading;
return { anchor, fraction: range > 0 ? scrollY / range : 0, scrolled: scrollY > 0, time: reading.time };