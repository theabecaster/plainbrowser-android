const ensureStyle = () => {
  if (globalThis.__plainFindStyled === document) return;
  globalThis.__plainFindStyled = document;
  const css = '::highlight(plain-find){background-color:rgba(255,204,0,0.38);}'
    + '::highlight(plain-find-current){background-color:rgb(255,204,0);color:black;}';
  try {
    const sheet = new CSSStyleSheet();
    sheet.replaceSync(css);
    document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
  } catch (e) {
    const style = document.createElement('style');
    style.textContent = css;
    (document.head || document.documentElement).appendChild(style);
  }
};
const highlights = (globalThis.CSS && CSS.highlights) ? CSS.highlights : null;
// A newer search (or a clear) ends this one at its next pause.
const generation = (globalThis.__plainFindGeneration || 0) + 1;
globalThis.__plainFindGeneration = generation;
const state = globalThis.__plainFind = { ranges: [] };
if (highlights) { highlights.delete('plain-find'); highlights.delete('plain-find-current'); }
const needle = String(query).trim();
if (!needle || !document.body) return { matches: [], more: false };
// Case-insensitive by Unicode simple case folding: the indices stay the text's own.
const pattern = new RegExp(needle.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'giu');
const skip = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEMPLATE', 'TEXTAREA', 'SELECT', 'OPTION']);
const blocks = 'p,li,td,th,h1,h2,h3,h4,h5,h6,blockquote,figcaption,dd,dt,pre,article,section,div,body';
const shown = new Map();
// Style and geometry are read only for matches, never for every text node.
const isShown = (element) => {
  if (shown.has(element)) return shown.get(element);
  const rect = element.getClientRects()[0];
  // A visually hidden label (a 1 pt clipped box for screen readers) is not on the page.
  const value = !!rect && rect.width > 1 && rect.height > 1 && getComputedStyle(element).visibility !== 'hidden';
  shown.set(element, value);
  return value;
};
const clip = (value) => value.replace(/\s+/g, ' ');
// A block's own number or bullet ("3 Papermaking", "2.1. Pulp", "• Rags") is not words
// around the match: dropped when the context reaches back to the start of the block. A
// bare number goes only in a heading or list item; in a paragraph it is a word ("2024 was").
const marker = /^\s*(?:\d+(?:\.\d+)*[.)]|[\u2022\u00b7\u25aa\u25e6\u2023])\s+/u;
const bareNumber = /^\s*\d+(?:\.\d+)*\s+/u;
const numbered = new Set(['H1', 'H2', 'H3', 'H4', 'H5', 'H6', 'LI', 'DT']);
const lead = (value, block) => {
  const trimmed = value.replace(marker, '');
  return trimmed === value && numbered.has(block.tagName) ? value.replace(bareNumber, '') : trimmed;
};
const matches = [];
let more = false;
// One block's text nodes, joined: matches may cross inline tags, never blocks.
let group = null;
const position = (offset, end) => {
  // The text node and offset for a place in the group's text (an end stays in its node).
  let index = 0;
  while (index + 1 < group.starts.length && (end ? group.starts[index + 1] < offset : group.starts[index + 1] <= offset)) index += 1;
  return [group.nodes[index], offset - group.starts[index]];
};
const flush = () => {
  if (!group || more) return;
  const text = group.text;
  pattern.lastIndex = 0;
  for (let found = pattern.exec(text); found; found = pattern.exec(text)) {
    const at = found.index;
    const length = found[0].length;
    if (length === 0) { pattern.lastIndex += 1; continue; }
    const [startNode, startOffset] = position(at, false);
    if (!isShown(startNode.parentElement)) continue;
    if (matches.length >= limit) { more = true; return; }
    const [endNode, endOffset] = position(at + length, true);
    const range = document.createRange();
    range.setStart(startNode, startOffset);
    range.setEnd(endNode, endOffset);
    state.ranges.push(range);
    matches.push({
      before: (at <= context ? lead(clip(text.slice(0, at)), group.block) : clip(text.slice(at - context, at))).trimStart(),
      match: text.slice(at, at + length),
      after: clip(text.slice(at + length, at + length + context * 2)).trimEnd(),
    });
  }
};
const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, {
  acceptNode(node) {
    const parent = node.parentElement;
    if (!parent || skip.has(parent.tagName)) return NodeFilter.FILTER_REJECT;
    return node.nodeValue ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP;
  },
});
let visited = 0;
for (let node = walker.nextNode(); node && !more; node = walker.nextNode()) {
  // A huge page yields to the page now and then, and stops if a newer search began.
  visited += 1;
  if (visited % chunk === 0) {
    await new Promise((resolve) => setTimeout(resolve, 0));
    if (globalThis.__plainFindGeneration !== generation) return { matches: [], more: false, cancelled: true };
  }
  const parent = node.parentElement;
  const block = parent.closest(blocks) || parent;
  if (!group || group.block !== block) {
    flush();
    group = { block, nodes: [], starts: [], text: '' };
  }
  group.starts.push(group.text.length);
  group.nodes.push(node);
  group.text += node.nodeValue;
}
flush();
if (globalThis.__plainFindGeneration !== generation) return { matches: [], more: false, cancelled: true };
if (highlights && state.ranges.length && globalThis.Highlight) {
  ensureStyle();
  highlights.set('plain-find', new Highlight(...state.ranges));
}
return { matches, more };