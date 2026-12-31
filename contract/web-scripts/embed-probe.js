(() => {
  const handler = window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.plainEmbedProbe;
  // The blank frames a player makes for its own use tell nothing.
  if (!handler || location.protocol === "about:") return;
  let sent = 0;
  const send = (text) => { if (sent++ < 120) { try { handler.postMessage(String(text).slice(0, 400)); } catch (e) {} } };
  const top = window === window.top;
  const where = (top ? "host" : "frame") + " " + location.origin + location.pathname.slice(0, 40);
  const short = (n) => typeof n === "number" && isFinite(n) ? Math.round(n * 100) / 100 : "-";
  const media = (m) => {
    const kind = (m.currentSrc || "").startsWith("blob:") ? "blob" : ((m.currentSrc || "").split("?")[0].split(".").pop() || "-").slice(0, 8);
    return m.tagName.toLowerCase() + " muted=" + m.muted + " vol=" + short(m.volume) + " paused=" + m.paused
      + " ready=" + m.readyState + " t=" + short(m.currentTime) + "/" + short(m.duration)
      + " audioBytes=" + (typeof m.webkitAudioDecodedByteCount === "number" ? m.webkitAudioDecodedByteCount : "-")
      + " size=" + (m.videoWidth || 0) + "x" + (m.videoHeight || 0) + " inline=" + (m.playsInline === true) + " src=" + kind;
  };
  send(where + " | start t=" + Math.round(performance.now()) + " VideoDecoder=" + (typeof VideoDecoder) + " AudioContext=" + (typeof AudioContext)
    + " ManagedMediaSource=" + (typeof ManagedMediaSource) + " visible=" + document.visibilityState + " ua=" + navigator.userAgent.slice(-60));
  for (const name of ["loadstart", "loadedmetadata", "loadeddata", "canplay", "play", "playing", "pause", "waiting", "stalled", "ended", "volumechange", "error", "emptied"]) {
    document.addEventListener(name, (event) => {
      const target = event.target;
      if (!target || !("readyState" in target) || !("muted" in target)) return;
      const error = name === "error" && target.error ? " code=" + target.error.code : "";
      send(where + " | " + Math.round(performance.now()) + " " + name + error + " " + media(target));
    }, true);
  }
  window.addEventListener("error", (event) => {
    const target = event.target;
    if (target && target !== window && target.tagName) {
      const from = (target.src || target.href || "").split("?")[0].slice(0, 120);
      send(where + " | " + Math.round(performance.now()) + " load failed " + target.tagName.toLowerCase() + " " + from);
    } else {
      send(where + " | " + Math.round(performance.now()) + " script error " + String(event.message || "").slice(0, 160));
    }
  }, true);
  window.addEventListener("unhandledrejection", (event) => {
    const reason = event.reason;
    send(where + " | " + Math.round(performance.now()) + " rejected " + String(reason && (reason.name || "") + " " + (reason.message || reason)).slice(0, 200));
  });
  document.addEventListener("securitypolicyviolation", (event) => {
    send(where + " | " + Math.round(performance.now()) + " csp " + event.violatedDirective + " " + String(event.blockedURI).slice(0, 120));
  });
  let touches = 0, census = 0;
  const count = () => {
    const all = Array.from(document.querySelectorAll("video,audio"));
    send(where + " | " + Math.round(performance.now()) + " census media=" + all.length + " canvas=" + document.querySelectorAll("canvas").length
      + " requests=" + performance.getEntriesByType("resource").length + " active=" + (navigator.userActivation ? navigator.userActivation.isActive : "-")
      + all.slice(0, 3).map((m) => " [" + media(m) + "]").join(""));
    if (++census < 30) setTimeout(count, 2000);
  };
  document.addEventListener("pointerdown", (event) => {
    if (touches++ < 4) send(where + " | " + Math.round(performance.now()) + " touch trusted=" + event.isTrusted);
  }, true);
  if (!top) setTimeout(count, 1000);
})();