// The iPhone's hold on the line being read (contract/web-scripts/mode-place.js, put in at PLACE), and where the page's marks stand. Runs in Plain's own world beside lift.js.
(() => {
  const app = window.plainEdge;
  if (window.top !== window || !app) return;
  const place = (topInset, holds) => {
PLACE
  };
  app.addEventListener('message', (event) => {
    const word = JSON.parse(event.data);
    if (word.hold) {
      place(0, true);
      app.postMessage(JSON.stringify({ held: Boolean(globalThis.plainLineHold) }));
    }
    if (word.where) {
      const seen = [...document.querySelectorAll('b[id]')].map((node) => [node.id, Math.round(node.getBoundingClientRect().top * 100) / 100]).filter(([, top]) => top > -400 && top < innerHeight);
      app.postMessage(JSON.stringify({ where: word.where, seen: seen.slice(0, 40), inner: [innerWidth, innerHeight], y: scrollY }));
    }
  });
})();
