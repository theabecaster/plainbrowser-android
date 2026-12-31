const engine = globalThis.__plainDarkPages;
if (!engine) return null;
engine.setChoice('dark', true);
await new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done)));
return engine.doc;