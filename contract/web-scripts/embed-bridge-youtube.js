(() => {
  const origin = "https:\/\/www.youtube-nocookie.com", platform = "youtube";
  const frame = document.getElementById("embed");
  if (!frame) return;
  const send = (m) => { try { window.webkit.messageHandlers.plainEmbed.postMessage(m); } catch (e) {} };
  let heard = false, lastClock = -1000;
  frame.addEventListener("load", () => {
    send({kind: "frameLoad", ms: performance.now()});
    if (platform !== "youtube") return;
    let tries = 0;
    const listen = () => {
      if (heard || tries++ > 20 || !frame.contentWindow) return;
      frame.contentWindow.postMessage(JSON.stringify({event: "listening", id: 1, channel: "widget"}), origin);
      setTimeout(listen, 250);
    };
    listen();
  });
  window.addEventListener("message", (event) => {
    if (event.origin !== origin) return;
    let data = event.data;
    if (typeof data === "string") {
      if (data.length > 20000) return;
      try { data = JSON.parse(data); } catch (e) { return; }
    }
    const clampHeight = (h) => Math.min(4000, Math.max(200, h));
    if (platform === "threads" && typeof data === "number" && isFinite(data)) {
      // Threads' embed tells its height as a bare number (its `embed.js` sets it as is).
      const height = clampHeight(data);
      frame.style.aspectRatio = "auto";
      frame.style.height = height + "px";
      send({kind: "measure", height: height, ms: performance.now()});
      return;
    }
    if (!data || typeof data !== "object") return;
    heard = true;
    if (platform === "reddit" && data.type === "resize.embed" && typeof data.data === "number" && isFinite(data.data)) {
      // Reddit's embed tells its height as `widgets.js` would hear it.
      const height = clampHeight(data.data);
      frame.style.aspectRatio = "auto";
      frame.style.height = height + "px";
      send({kind: "measure", height: height, ms: performance.now()});
    } else if (platform === "instagram" && data.type === "MEASURE" && data.details && typeof data.details.height === "number") {
      const height = clampHeight(data.details.height);
      frame.style.aspectRatio = "auto";
      frame.style.height = height + "px";
      send({kind: "measure", height: height, ms: performance.now()});
    } else if (platform === "x" && data["twttr.embed"] && typeof data["twttr.embed"] === "object"
        && data["twttr.embed"].method === "twttr.private.resize" && Array.isArray(data["twttr.embed"].params)
        && data["twttr.embed"].params[0] && typeof data["twttr.embed"].params[0].height === "number") {
      // X's embed tells its height as `widgets.js` would hear it.
      const height = clampHeight(data["twttr.embed"].params[0].height);
      frame.style.aspectRatio = "auto";
      frame.style.height = height + "px";
      send({kind: "measure", height: height, ms: performance.now()});
    } else if (platform === "tiktok" && data["x-tiktok-player"] === true && typeof data.type === "string") {
      // TikTok's embed player messages (developers.tiktok.com/doc/embed-player): ready,
      // state, error, and what tells a video that runs without sound (mute, volume) or
      // does not run at all (its clock, at most one message a second).
      const number = (v) => typeof v === "number" && isFinite(v) ? v : null;
      const now = performance.now();
      if (["onPlayerReady", "onStateChange", "onError"].includes(data.type)) {
        send({kind: "tiktok", type: data.type, value: number(data.value), ms: now});
      } else if (data.type === "onMute") {
        send({kind: "tiktok", type: "onMute", value: data.value ? 1 : 0, ms: now});
      } else if (data.type === "onVolumeChange") {
        send({kind: "tiktok", type: "onVolumeChange", value: number(data.value), ms: now});
      } else if (data.type === "onPlayerError" && data.value && typeof data.value === "object") {
        send({kind: "tiktok", type: "onPlayerError", value: number(data.value.errorCode), ms: now});
      } else if (data.type === "onCurrentTime" && data.value && typeof data.value === "object" && now - lastClock >= 1000) {
        lastClock = now;
        const at = number(data.value.currentTime);
        send({kind: "tiktok", type: "onCurrentTime", value: at === null ? null : Math.round(at * 1000), ms: now});
      }
    } else if (platform === "youtube" && typeof data.event === "string") {
      if (data.event === "onReady") send({kind: "youtube", type: "onReady", value: null, ms: performance.now()});
      else if ((data.event === "onStateChange" || data.event === "onError") && typeof data.info === "number")
        send({kind: "youtube", type: data.event, value: data.info, ms: performance.now()});
      else if (data.event === "infoDelivery" && data.info && typeof data.info.playerState === "number")
        send({kind: "youtube", type: "onStateChange", value: data.info.playerState, ms: performance.now()});
    }
  });
})();