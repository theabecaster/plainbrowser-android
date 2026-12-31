(() => {
  const id = Math.random().toString(36).slice(2);
  const playing = new Set();
  let pip = null;
  let sent = 'false,false,false';
  const heard = (el) => !el.muted && el.volume > 0;
  const post = () => {
    const audible = [...playing].some(heard);
    const state = { id, playing: playing.size > 0, audible, pip: pip !== null };
    const key = state.playing + ',' + audible + ',' + state.pip;
    if (key === sent) return;
    sent = key;
    try { webkit.messageHandlers.plainMedia.postMessage(state); } catch (e) {}
  };
  const isMedia = (target) => target instanceof HTMLMediaElement;
  addEventListener('playing', (e) => { if (isMedia(e.target)) { playing.add(e.target); post(); } }, true);
  addEventListener('volumechange', (e) => { if (isMedia(e.target)) post(); }, true);
  for (const type of ['pause', 'ended', 'emptied', 'abort', 'error']) {
    addEventListener(type, (e) => { if (isMedia(e.target)) { playing.delete(e.target); post(); } }, true);
  }
  addEventListener('enterpictureinpicture', (e) => { pip = e.target; post(); }, true);
  addEventListener('leavepictureinpicture', (e) => { if (pip === e.target) pip = null; post(); }, true);
  addEventListener('webkitpresentationmodechanged', (e) => {
    const target = e.target;
    if (target.webkitPresentationMode === 'picture-in-picture') pip = target;
    else if (pip === target) pip = null;
    post();
  }, true);
  addEventListener('pagehide', () => { playing.clear(); pip = null; post(); });
})();