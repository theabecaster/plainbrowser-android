globalThis.__plainFindGeneration = (globalThis.__plainFindGeneration || 0) + 1;
globalThis.__plainFind = { ranges: [] };
if (globalThis.CSS && CSS.highlights) {
  CSS.highlights.delete('plain-find');
  CSS.highlights.delete('plain-find-current');
}