// What one document tells of itself for the tab's file (docs/plan/02, 2.7), and the few things that the probe asks of it. The same text on both
// engines. Main frame alone.
(() => {
  if (window !== top || !/^https?:$/.test(location.protocol)) return;
  const doc = Math.random().toString(36).slice(2);
  let say;
  const connect = () => {
    if (globalThis.plainState) {
      plainState.onmessage = (event) => hear(JSON.parse(event.data));
      say = (told) => plainState.postMessage(JSON.stringify({ doc, url: location.href, ...told }));
    } else {
      const port = browser.runtime.connectNative('plain');
      port.onMessage.addListener(hear);
      say = (told) => port.postMessage({ doc, url: location.href, ...told });
    }
  };
  const place = () => {
    const storage = {};
    for (let n = 0; n < sessionStorage.length; n++) storage[sessionStorage.key(n)] = sessionStorage.getItem(sessionStorage.key(n));
    const field = document.getElementById('field');
    return { field: field ? field.value : null, state: JSON.stringify(history.state), x: scrollX, y: scrollY, height: document.documentElement.scrollHeight, storage };
  };
  const hear = (asked) => {
    if (asked.do === 'scroll') scrollTo(0, asked.y);
    if (asked.do === 'store') sessionStorage.setItem('word', asked.word);
    if (asked.do === 'fill') document.getElementById('field').value = asked.word;
    if (asked.do === 'click') document.getElementById(asked.id).click();
    const box = asked.do === 'where' ? document.getElementById(asked.id).getBoundingClientRect() : null;
    say({ is: 'place', n: asked.n, ...place(), ...(box && { at: [box.x + box.width / 2, box.y + box.height / 2, innerWidth] }) });
  };
  connect();
  say({ is: 'hello' });
  if (document.readyState === 'complete') say({ is: 'loaded' });
  addEventListener('load', () => say({ is: 'loaded' }));
  addEventListener('pageshow', (event) => {
    if (!event.persisted) return;
    connect();
    say({ is: 'hello', back: true });
    say({ is: 'loaded' });
  });
  let due = 0;
  addEventListener('scroll', () => { clearTimeout(due); due = setTimeout(() => say({ is: 'changed' }), 100); }, { passive: true });
})();
