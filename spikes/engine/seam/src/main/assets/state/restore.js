// One restore, for one origin (docs/plan/02, 2.7, "Putting it back"). It stands before the page's own scripts. `saved` is put in by the app.
((saved) => {
  if (window !== top || location.origin !== saved.origin) return;
  if (sessionStorage.length === 0) for (const name in saved.storage) sessionStorage.setItem(name, saved.storage[name]);
  // The place belongs to the page it was read in.
  if (location.href !== saved.url || !saved.y) return;
  const go = () => scrollTo(saved.x, saved.y);
  if (saved.once) return void requestAnimationFrame(go);        // the control: once, at the commit
  let isOver = false;
  const end = () => { isOver = true; };
  addEventListener('touchstart', end, { once: true });
  addEventListener('load', () => setTimeout(end, 10000));
  const look = () => {
    if (isOver) return;
    if (document.documentElement && document.documentElement.scrollHeight - innerHeight >= saved.y - 1) return go();
    requestAnimationFrame(look);
  };
  look();
})(SAVED);
