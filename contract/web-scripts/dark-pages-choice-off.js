const engine = globalThis.__plainDarkPages;
if (!engine) return null;
engine.setChoice('off', false);
await new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done)));
return engine.doc;