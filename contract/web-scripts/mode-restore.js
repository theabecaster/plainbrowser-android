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
let reader = false;
const stop = () => { reader = true; };
// A newer keeper of the place (`holdLine`, `keepReadingPlace`) ends this one.
globalThis.plainRestore = { stop };
scrollTo(0, goal());
await frames();
// The result is not held for this: WebKit puts the reloaded page back where its history
// item says (the place the page had in the layout before the switch), and under load that
// can come after our scroll. A guard keeps watching a while after the return and puts the
// place back if the page left it, until the reader touches, wheels or types.
for (const type of ['touchstart', 'wheel', 'pointerdown', 'keydown']) {
  addEventListener(type, stop, { capture: true, passive: true });
}
(async () => {
  for (let check = 0; check < 12 && !reader; check++) {
    await frames();
    if (!reader && Math.abs(scrollY - goal()) > 2) scrollTo(0, goal());
  }
  for (const type of ['touchstart', 'wheel', 'pointerdown', 'keydown']) {
    removeEventListener(type, stop, { capture: true });
  }
})();
return scrollY;