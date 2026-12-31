const scroller = document.scrollingElement || document.documentElement;
const edge = Math.max(0, topInset) + 1;
const find = () => {
  if (!anchor) return null;
  let node = anchor.id ? document.getElementById(anchor.id) : document.body;
  for (const index of anchor.path) { node = node && node.children[index]; }
  return node && (node.textContent || '').trim().slice(0, 40) === anchor.text ? node : null;
};
const aim = () => {
  const node = find();
  if (node) {
    const rect = node.getBoundingClientRect();
    return scrollY + rect.top + rect.height * anchor.into - edge;
  }
  return fraction * Math.max(0, scroller.scrollHeight - innerHeight);
};
const goal = () => Math.min(Math.max(0, aim()), Math.max(0, scroller.scrollHeight - innerHeight));
const frames = () => new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done)));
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
const reading = globalThis.plainReading;
if (!reading || reading.time !== time) return;
for (let frame = 0; frame < 12 && !reading.moved && innerWidth === reading.width; frame++) {
  await new Promise((done) => requestAnimationFrame(done));
}
if (scrolled && !reading.moved && (innerWidth !== reading.width || innerHeight !== reading.height)) {
  const line = reading.line, top = line ? lineTop(line) : null;
  const y = (top === null ? aim() : scrollY + top - line.top) - shift;
  const place = {
    left: Math.min(reading.x, Math.max(0, scroller.scrollWidth - innerWidth)),
    top: Math.min(Math.max(0, y), Math.max(0, scroller.scrollHeight - innerHeight)), behavior: 'instant'
  };
  if (performance.now() - time < left) scrollTo(place);
}
reading.stop();
await frames();