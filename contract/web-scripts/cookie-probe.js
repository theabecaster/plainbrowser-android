(() => {
  if (window !== window.top || !/^https?:$/.test(location.protocol)) return;
  const h = globalThis.webkit && webkit.messageHandlers && webkit.messageHandlers.plainCookieBanners;
  if (!h || globalThis.__plainCookieProbe) return;
  globalThis.__plainCookieProbe = true;
  const hosts = ["cookielaw.org","onetrust.com","cookiepro.com","cookiebot.com","privacy-center.org","usercentrics.eu","trustarc.com","truste.com","consensu.org","quantcast.com","privacy-mgmt.com","sp-prod.net","consentmanager.net","fundingchoicesmessages.google.com","iubenda.com","termly.io","osano.com","cookieyes.com","cdn-cookieyes.com","axept.io","civiccomputing.com","cookiefirst.com","consentframework.com","commander1.com","ketchcdn.com","ketchjs.com","evidon.com","privacymanager.io","cookieinformation.com","cookiehub.net","cookie-script.com","clym-widget.net","clym-sdk.net"];
  const selector = "#onetrust-consent-sdk,#onetrust-banner-sdk,#CybotCookiebotDialog,#didomi-host,#usercentrics-root,#usercentrics-cmp-ui,#truste-consent-track,#consent_blackbar,.qc-cmp2-container,[id^='sp_message_container'],#cmpbox,#cmpwrapper,.fc-consent-root,#iubenda-cs-banner,#termly-code-snippet-support,.osano-cm-window,.cky-consent-container,#axeptio_overlay,#cookiefirst-root,#cookiescript_injected,#cookie-law-info-bar,#cookie-notice,#cmplz-cookiebanner-container,.cmplz-cookiebanner,#BorlabsCookieBox,#moove_gdpr_cookie_info_bar,#klaro,#shopify-pc__banner,#ccc,#ch2,#cookie-banner,#cookieBanner,#cookie-consent,#cookieConsent,#cookiebanner,.cookie-banner,.cookie-consent,.cookieconsent,.cc-window,#gdpr-cookie-message";
  const hide = new CSSStyleSheet();
  hide.replaceSync("#onetrust-consent-sdk,#onetrust-banner-sdk,#CybotCookiebotDialog,#didomi-host,#usercentrics-root,#usercentrics-cmp-ui,#truste-consent-track,#consent_blackbar,.qc-cmp2-container,[id^='sp_message_container'],#cmpbox,#cmpwrapper,.fc-consent-root,#iubenda-cs-banner,#termly-code-snippet-support,.osano-cm-window,.cky-consent-container,#axeptio_overlay,#cookiefirst-root,#cookiescript_injected,#cookie-law-info-bar,#cookie-notice,#cmplz-cookiebanner-container,.cmplz-cookiebanner,#BorlabsCookieBox,#moove_gdpr_cookie_info_bar,#klaro,#shopify-pc__banner { opacity: 0 !important; z-index: -1 !important; pointer-events: none !important; }");
  document.adoptedStyleSheets = [...document.adoptedStyleSheets, hide];
  let hideTimer = 0;
  const unhide = () => {
    clearTimeout(hideTimer);
    const list = document.adoptedStyleSheets;
    if (list.includes(hide)) document.adoptedStyleSheets = list.filter((s) => s !== hide);
  };
  globalThis.__plainCookieUnhide = unhide;
  const started = () => { clearTimeout(hideTimer); hideTimer = setTimeout(unhide, 2000); };
  // A deadline from the start: a page whose load never ends (a hanging request) is
  // never probed after DOMContentLoaded, and nothing may stay hidden for good.
  hideTimer = setTimeout(unhide, 5000);
  // `answered`: the app replied to the page message, so the engine was not started
  // for a site rule; a sign seen before that waits for the reply (one start a page).
  let done = false, answered = false, seen = null, observer = null;
  const stop = () => { done = true; if (observer) observer.disconnect(); };
  const fire = (reason) => {
    if (done) return;
    if (!answered) { seen = seen || reason; return; }
    stop();
    started();
    h.postMessage({ type: 'probe', url: location.href, reason }).catch(() => {});
  };
  const known = (name) => {
    let host;
    try { host = new URL(name).hostname; } catch (e) { return false; }
    return hosts.some((s) => host === s || host.endsWith('.' + s));
  };
  const look = () => { if (!done && document.querySelector(selector)) fire('page'); };
  h.postMessage({ type: 'page', url: location.href }).then((reply) => {
    if (reply && reply.stop) {
      if (reply.engine) started(); else unhide();
      return stop();
    }
    answered = true;
    if (seen) fire(seen);
  }, () => { answered = true; if (seen) fire(seen); });
  try {
    observer = new PerformanceObserver((list) => {
      if (list.getEntries().some((entry) => known(entry.name))) fire('host');
    });
    observer.observe({ type: 'resource', buffered: true });
  } catch (e) {}
  document.addEventListener('DOMContentLoaded', look, { once: true });
  addEventListener('load', () => {
    look();
    setTimeout(look, 1666);
    setTimeout(() => { look(); if (!done) { stop(); unhide(); } }, 5000);
  }, { once: true });
})();