// A press in an iframe never reaches this document, so an old press here is not this
// menu's: only one from the last two seconds (a long press takes about half of one).
if (!globalThis.__plainPressedAt || Date.now() - globalThis.__plainPressedAt > 2000) return null;
const at = globalThis.__plainPressedAt;
const target = globalThis.__plainPressed;
const image = target && target.closest ? target.closest('img') : null;
if (!image || !image.isConnected) return { src: null, href: null, at };
const link = image.closest('a[href]');
return { src: image.currentSrc || image.src, href: link ? link.href : null, at };