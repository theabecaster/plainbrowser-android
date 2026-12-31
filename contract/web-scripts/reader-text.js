if (typeof Readability !== "function" || typeof isProbablyReaderable !== "function") return "missing";
const clean = s => s.replace(/[ \t\u00a0\u200b]+/g, " ").replace(/\s*\n\s*/g, "\n").trim();
let title = document.title || "", siteName = null, lang = document.documentElement.lang || null;
let root = null, isArticle = false;
try {
  if (document.body && isProbablyReaderable(document)) {
    const a = new Readability(document.cloneNode(true)).parse();
    if (a && a.content && (a.textContent || "").trim()) {
      const t = document.createElement("template");
      t.innerHTML = a.content;
      root = t.content;
      title = a.title || title;
      siteName = a.siteName || null;
      lang = a.lang || lang;
      isArticle = true;
    }
  }
} catch (e) {}
if (!root) root = document.querySelector("article, main, [role=main]") || document.body;
if (!root) return "none";
const blocks = "h1,h2,h3,h4,h5,h6,p,li,blockquote,pre,dd,dt,figcaption,td,th,div,section,article,main";
const skip = "nav,header,footer,aside,form,menu,dialog,[aria-hidden=true],[hidden]";
const never = "script,style,noscript,template,svg";
const parts = [];
let used = 0, block = null, run = "";
const end = () => {
  const s = clean(run);
  run = "";
  if (s.length < 2) return;
  parts.push(s);
  used += s.length + 2;
};
const doc = root.ownerDocument || root;
const walker = doc.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
for (let n = walker.nextNode(); n && used + run.length < limit; n = walker.nextNode()) {
  // A line break keeps the words on its two sides apart.
  if (n.nodeType === Node.ELEMENT_NODE) { if (n.tagName === "BR") run += "\n"; continue; }
  const el = n.parentElement;
  if (!el || el.closest(never)) continue;
  if (!isArticle && el.closest(skip)) continue;
  const b = el.closest(blocks) || root;
  if (b !== block) { end(); block = b; }
  run += n.nodeValue;
}
end();
const text = parts.join("\n\n").slice(0, limit);
if (!text) return "none";
return JSON.stringify({ title, siteName, text, lang, url: document.URL, isArticle });