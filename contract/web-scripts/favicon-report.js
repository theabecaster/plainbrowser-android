const out = [];
for (const link of document.querySelectorAll('link[rel][href]')) {
  const rel = (link.getAttribute('rel') || '').toLowerCase().split(/\s+/);
  const touch = rel.includes('apple-touch-icon') || rel.includes('apple-touch-icon-precomposed');
  if (!touch && !rel.includes('icon')) continue;
  out.push({ href: link.href, touch: touch, sizes: link.getAttribute('sizes') || '',
             type: link.getAttribute('type') || '' });
  if (out.length >= 16) break;
}
return out;