if (typeof Readability !== "function" || typeof isProbablyReaderable !== "function") return "missing";
const id = globalThis.__plainReaderDocument ??= Math.random().toString(36).slice(2) + Date.now().toString(36);
globalThis.__plainReaderChanges ??= 0;
let token = id + "\n" + globalThis.__plainReaderChanges;
try {
  if (!document.body) return token + "\nnone";
  // An earlier read's watch stops before the copy: a change it saw still counts, the
  // translation's swap around the copy (below) is no change.
  const earlier = globalThis.__plainReaderWatch;
  if (earlier) {
    if (earlier.takeRecords().length) globalThis.__plainReaderChanges += 1;
    earlier.disconnect();
    globalThis.__plainReaderWatch = null;
  }
  // The check and the parse both read the site's words (a translation can shorten
  // paragraphs under the check's threshold).
  const copy = (() => { document.dispatchEvent(new Event("plain-translate-original"));
  try { return document.cloneNode(true); }
  finally { document.dispatchEvent(new Event("plain-translate-translated")); } })();
  // From the copy on, the page's first change in place makes what is read now stale:
  // one observer callback, then none.
  const watch = new MutationObserver(() => {
    watch.disconnect();
    if (globalThis.__plainReaderWatch === watch) globalThis.__plainReaderWatch = null;
    globalThis.__plainReaderChanges += 1;
  });
  watch.observe(document, { subtree: true, childList: true, characterData: true,
                            attributeFilter: ["hidden", "aria-hidden"] });
  globalThis.__plainReaderWatch = watch;
  token = id + "\n" + globalThis.__plainReaderChanges;
  if (!isProbablyReaderable(copy)) return token + "\nnone";
  const a = new Readability(copy).parse();
  if (!a || !a.content || !(a.textContent || "").trim()) return token + "\nnone";
  const t = document.createElement("template");
  t.innerHTML = a.content;
  t.content.querySelectorAll(
    "script,style,link,meta,base,iframe,frame,frameset,object,embed,applet,form,input,button," +
    "select,textarea,noscript,template,dialog,foreignObject,animate,set,animateMotion,animateTransform"
  ).forEach(e => e.remove());
  const urlAttrs = ["href", "src", "xlink:href", "action", "formaction", "poster", "srcset",
                    "background", "cite", "data", "ping"];
  for (const el of t.content.querySelectorAll("*")) {
    for (const { name, value } of Array.from(el.attributes)) {
      const n = name.toLowerCase();
      const v = value.replace(/[\s\u0000-\u001f]+/g, "").toLowerCase();
      if (n.startsWith("on") || n === "style" || n === "srcdoc" || n === "http-equiv" || n === "formaction") {
        el.removeAttribute(name);
      } else if (urlAttrs.includes(n) && /^(javascript|vbscript|data):/.test(v)
                 && !(n === "src" && el.localName === "img" && v.startsWith("data:image/"))) {
        el.removeAttribute(name);
      }
    }
  }
  // Heading permalinks ("#", "¶", "§") are page chrome, not text.
  t.content.querySelectorAll("h1 a, h2 a, h3 a, h4 a, h5 a, h6 a").forEach(link => {
    const text = link.textContent.trim();
    const href = link.getAttribute("href") || "";
    const here = href.startsWith("#") || (href.includes("#") && href.split("#")[0] === document.URL.split("#")[0]);
    if ((text === "" || text === "#" || text === "¶" || text === "§") && here) link.remove();
  });
  // Opening blocks some sites put before the article: a short section label ending in a
  // dash ("Biz & IT —", the eyebrow) and a one-sentence summary heading (the dek, often the
  // page's description). They move to the reader's header instead of reading as headings.
  // Only headings among the first few blocks count, so a first paragraph always stays.
  const norm = s => (s || "").replace(/\s+/g, " ").trim();
  const excerpt = norm(a.excerpt);
  let eyebrow = null, dek = null;
  const lead = Array.from(t.content.querySelectorAll("h1,h2,h3,h4,h5,h6,p")).slice(0, 3);
  for (const [i, el] of lead.entries()) {
    const text = norm(el.textContent);
    if (!text) continue;
    const heading = /^H[1-6]$/.test(el.tagName);
    if (!heading) break;
    // The title, if Readability kept it, is the header's already: look past it.
    if (text === norm(a.title)) continue;
    const next = lead[i + 1];
    const nextIsDek = next && /^H[1-6]$/.test(next.tagName) && norm(next.textContent).length >= 40;
    if (!eyebrow && !dek && text.length <= 40 && text.split(" ").length <= 5
        && (/\s[\u2014\u2013|:-]$/.test(text) || /[\u2014\u2013]$/.test(text) || nextIsDek)) {
      eyebrow = text.replace(/\s*[\u2014\u2013|:-]\s*$/, "");
      el.remove();
      continue;
    }
    if (!dek && ((excerpt && text === excerpt) || (text.length >= 40 && /[.!?\u2026]$/.test(text)))) {
      dek = text;
      el.remove();
      continue;
    }
    break;
  }
  const box = document.createElement("div");
  box.appendChild(t.content);
  return token + "\n" + JSON.stringify({
    eyebrow: eyebrow || null,
    dek: dek || null,
    title: a.title || document.title || "",
    byline: a.byline || null,
    siteName: a.siteName || null,
    contentHTML: box.innerHTML,
    textLength: a.length || 0,
    lang: a.lang || document.documentElement.lang || null,
    dir: a.dir || null,
    excerpt: a.excerpt || null,
    url: document.URL
  });
} catch (e) {
  return token + "\nnone";
}