const out = [];
for (const a of document.querySelectorAll(links)) {
  if (!a.href) continue;
  const heading = a.querySelector('h3, h2, .title');
  const title = (heading ? heading.textContent : a.textContent) || "";
  out.push({ href: a.href, title: title.trim().slice(0, titleLength), isAd: !!(ads && a.closest(ads)) });
  if (out.length >= max) break;
}
return JSON.stringify(out);