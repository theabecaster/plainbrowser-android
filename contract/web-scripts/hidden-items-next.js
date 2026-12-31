const picker = globalThis.__plainHidden && globalThis.__plainHidden.picker;
if (!picker) return null;
return await picker.next();