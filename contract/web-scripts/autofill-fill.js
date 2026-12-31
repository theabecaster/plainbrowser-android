const api = globalThis.__plainAutoFill;
if (!api || api.doc !== doc) return { filled: 0, refused: 'document' };
return api.fill(key, origin, instructions, next, from);