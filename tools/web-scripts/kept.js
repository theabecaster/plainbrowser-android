// Gives one page back what `place.js` told of it, before the page's own scripts. The app puts it in for one site and takes it away as the page comes.
((kept) => {
  if (window !== top || location.href !== kept.address) return;
  try {
    if (kept.storage && sessionStorage.length === 0) for (const [name, value] of JSON.parse(kept.storage)) sessionStorage.setItem(name, value);
  } catch {
    // The page may have none.
  }
  if (!kept.scroll) return;
  const [x, y] = kept.scroll;
  let isOver = false;
  const touches = ['touchstart', 'wheel', 'keydown'], how = { passive: true, capture: true };
  // Not `once`: a page may send such an event itself, and the person's comes after it.
  const end = (event) => {
    if (!event.isTrusted) return;
    isOver = true;
    for (const type of touches) removeEventListener(type, end, how);
  };
  for (const type of touches) addEventListener(type, end, how);
  // As far as the page goes, once it is all there. What comes later may make it longer. Not before the view has a size.
  addEventListener('load', () => {
    if (!isOver && innerHeight) scrollTo(x, y);
    setTimeout(() => { isOver = true; }, {{kept_wait}});
  }, { once: true });
  const look = () => {
    if (isOver) return;
    if (innerHeight && document.documentElement && document.documentElement.scrollHeight - innerHeight >= y - 1) {
      isOver = true;
      return scrollTo(x, y);
    }
    requestAnimationFrame(look);
  };
  look();
})({{kept}});
