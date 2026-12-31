// The hide rules of one document (docs/plan/02, 2.4, "Cosmetic rules, step by step"). First form, for the spike: the same text on both engines.
// It asks the app for the rules of its address, then for more by the classes and ids that are on the page, now and later.
(() => {
  if (!/^https?:$/.test(location.protocol)) return;
  const MOST = 500;     // names in one question
  let ask;
  if (globalThis.plainHide) {
    const port = plainHide, waiting = [];
    port.onmessage = (event) => { waiting.shift()(JSON.parse(event.data)); };
    ask = (question) => new Promise((answer) => { waiting.push(answer); port.postMessage(JSON.stringify(question)); });
  } else {
    ask = (question) => browser.runtime.sendNativeMessage('plain', JSON.stringify(question)).then(JSON.parse);
  }
  let sheet = null, how = '';
  // One rule for each selector: one that the engine cannot read spoils only itself.
  const add = (selectors) => {
    if (!selectors.length) return;
    if (!sheet) {
      try {
        sheet = new CSSStyleSheet();
        document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
        how = 'adopted';
      } catch (e) {
        sheet = document.documentElement.appendChild(document.createElement('style')).sheet;
        how = 'element, since ' + e;
      }
    }
    for (const selector of selectors) try { sheet.insertRule(selector + ' { display: none !important; }', sheet.cssRules.length); } catch (e) {}
  };
  const seen = [new Set(), new Set()], fresh = [[], []];
  const note = (n, name) => {
    if (!name || seen[n].has(name)) return;
    seen[n].add(name);
    fresh[n].push(name);
  };
  const look = (element) => {
    note(1, element.id);
    for (const name of element.classList) note(0, name);
  };
  const lookBelow = (root) => {
    if (root.nodeType !== 1) return;
    look(root);
    for (const element of root.querySelectorAll('[class], [id]')) look(element);
  };
  let isDue = false, watches = true;
  const send = () => {
    isDue = false;
    if (!fresh[0].length && !fresh[1].length) return;
    const classes = fresh[0].splice(0, MOST), ids = fresh[1].splice(0, MOST - classes.length);
    ask({ is: 'names', url: location.href, classes, ids }).then((answer) => { add(answer.selectors); });
    if (fresh[0].length || fresh[1].length) due();
  };
  const due = () => {
    if (isDue) return;
    isDue = true;
    requestAnimationFrame(send);
  };
  ask({ is: 'rules', url: location.href }).then((answer) => {
    add(answer.selectors);
    watches = answer.watches;
    if (!answer.names) return;
    lookBelow(document.documentElement);
    send();
    const start = () => {
      new MutationObserver((changes) => {
        for (const change of changes) {
          if (change.type === 'attributes') look(change.target); else change.addedNodes.forEach(lookBelow);
        }
        due();
      }).observe(document, { subtree: true, childList: true, attributes: true, attributeFilter: ['class', 'id'] });
    };
    if (watches) return start();
    // The control: the page as it is at its end, and nothing later.
    addEventListener('DOMContentLoaded', () => { lookBelow(document.documentElement); send(); });
  });
  addEventListener('load', () => { setTimeout(() => ask({ is: 'end', url: location.href, how, rules: sheet ? sheet.cssRules.length : 0, names: seen[0].size + seen[1].size }), 500); });
})();
