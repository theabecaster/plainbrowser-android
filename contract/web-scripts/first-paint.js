// Only the document the tab committed: never the empty one a web view starts with, a
// srcdoc, or the one before the commit (its paint is not the new page's).
const here = location.href.split('#')[0];
if (location.protocol === 'about:' || here !== expected) return false;
return await new Promise((done) => {
  let settled = false;
  const finish = (value) => { if (!settled) { settled = true; done(value); } };
  // Bounded: the caller asks again, so nothing waits on a page that never draws.
  setTimeout(() => finish(false), limit);
  const framesThen = () => requestAnimationFrame(() => requestAnimationFrame(() => finish('drawn')));
  try {
    const observer = new PerformanceObserver((list) => {
      if (list.getEntriesByName('first-contentful-paint').length) { observer.disconnect(); finish('contentful'); }
    });
    observer.observe({ type: 'paint', buffered: true });
  } catch (e) {}
  const area = (node) => { const r = node.getBoundingClientRect(); return r.width * r.height; };
  // A ground of its own (not clear, not plain white) is the page's look; else something
  // drawn: text as rendered, or a picture, a canvas, a video, an embedded frame.
  const plain = (color) => color === 'transparent' || /rgba\([^)]*,\s*0\)$/.test(color)
    || color === 'rgb(255, 255, 255)';
  const drawn = () => {
    const body = document.body;
    if (document.readyState === 'loading' || !body) return false;
    if (!plain(getComputedStyle(document.documentElement).backgroundColor)
      || !plain(getComputedStyle(body).backgroundColor)) return true;
    if ((body.innerText || '').trim().length > 0) return true;
    for (const node of body.querySelectorAll('img,svg,canvas,video,picture,iframe,embed,object')) {
      if (area(node) > 0) return true;
    }
    return false;
  };
  const check = () => {
    if (settled || contentfulOnly) return;
    if (drawn()) { framesThen(); return; }
    setTimeout(check, 50);
  };
  check();
});