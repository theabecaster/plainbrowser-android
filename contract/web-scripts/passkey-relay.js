(() => {
  let last = 0;
  document.addEventListener('plain-passkey-{{token}}', () => {
    const now = Date.now();
    if (now - last < 1000) return;
    last = now;
    try { webkit.messageHandlers.plainPasskey.postMessage(1); } catch (e) {}
  });
})();