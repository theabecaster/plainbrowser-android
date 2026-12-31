const lazy = [...document.querySelectorAll('img[loading="lazy"]')];
for (const img of lazy) img.loading = 'eager';
const pending = lazy.filter((img) => !img.complete);
if (pending.length === 0) return 0;
await Promise.race([
  Promise.allSettled(pending.map((img) => img.decode())),
  new Promise((resolve) => setTimeout(resolve, 800)),
]);
return pending.length;