// A file that a page made, held in this world, so that the page may let go of its address, and read piece by piece. The body of a call.
let held = globalThis.__plainFiles;
if (!held) {
  held = globalThis.__plainFiles = new Map();
  addEventListener('pagehide', () => held.clear());
}
if (step === 'open') {
  // A close, or the end of the page, may come before the file does, and wins.
  held.set(id, null);
  try {
    const answer = await (globalThis.__plain?.file(url) ?? fetch(url));
    const size = Number(answer.headers.get('Content-Length')), type = answer.headers.get('Content-Type') ?? '';
    if (!held.has(id)) return null;
    const sizes = [size, ...[...held.values()].map((file) => file?.size ?? 0)];
    // Beside the largest one only so much is held. This one is read at its address when its turn comes, if the page has not let go of that.
    if (sizes.reduce((all, one) => all + one, 0) - Math.max(...sizes) > most) {
      held.set(id, url);
      answer.body?.cancel();
      return { size, type };
    }
    held.set(id, { size });
    const file = await answer.blob();
    if (!held.has(id)) return null;
    held.set(id, file);
    return { size: file.size, type: file.type };
  } catch (error) {
    held.delete(id);
    throw error;
  }
}
if (step === 'close') return held.delete(id);
let file = held.get(id);
if (typeof file === 'string') {
  file = await (await fetch(file)).blob();
  if (!held.has(id)) return null;
  held.set(id, file);
}
const bytes = new Uint8Array(await file.slice(from, from + count).arrayBuffer());
let text = '';
// Of three bytes each time, so that the parts make one text. A call takes no more than some ten thousand values.
for (let at = 0; at < bytes.length; at += 8190) text += btoa(String.fromCharCode(...bytes.subarray(at, at + 8190)));
return text;
