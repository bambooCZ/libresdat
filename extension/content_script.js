"use strict";
/*
 * LibreSDAT – content script.
 *
 * Stránky používající knihovnu ICAPKIService.js ve Firefoxu nevolají rozšíření přímo,
 * ale přes funkce vložené do stránky:
 *   window.csConnectExtension(extensionId, onMessage, onDisconnect, connectMsg)
 *   window.csPostMessage(msg)
 * a příchozí zprávu čtou z window.contentMessage (nastavené před voláním onMessage).
 * Tady je vlastní implementace tohoto rozhraní, která zprávy předává do background.js.
 */

let port = null;
let pageOnMessage = null;
let pageOnDisconnect = null;

// Zprávy ze stránky jsou Xray objekty; JSON převod z nich udělá obyčejná data.
const plain = (value) => JSON.parse(JSON.stringify(value));

function csConnectExtension(extensionId, onMessage, onDisconnect, connectMsg) {
  pageOnMessage = onMessage;
  pageOnDisconnect = onDisconnect;
  if (port) {
    try { port.disconnect(); } catch (e) { /* už odpojeno */ }
  }
  port = browser.runtime.connect({ name: "libresdat-page" });
  port.onMessage.addListener((m) => {
    const forPage = cloneInto(m, window);
    window.wrappedJSObject.contentMessage = forPage;
    if (pageOnMessage) pageOnMessage(forPage);
  });
  port.onDisconnect.addListener(() => {
    port = null;
    if (pageOnDisconnect) pageOnDisconnect();
  });
  port.postMessage(plain(connectMsg));
  return true;
}

function csPostMessage(m) {
  if (!port) {
    console.warn("LibreSDAT: zpráva ze stránky bez spojení s rozšířením");
    return;
  }
  port.postMessage(plain(m));
}

/*
 * Manifest pouští content script i na localhost (kvůli testovací stránce), ale Firefox
 * v match patternu neumí omezit port. Rozhraní k podepisování proto dostane jen ČNB
 * a testovací stránka z test/serve.sh (port 8765), ne libovolná lokální aplikace.
 */
const TEST_PAGE_PORT = "8765";
const signingAllowed = location.protocol === "https:"
  ? location.hostname === "cnb.cz" || location.hostname.endsWith(".cnb.cz")
  : (location.hostname === "localhost" || location.hostname === "127.0.0.1")
    && location.port === TEST_PAGE_PORT;

if (signingAllowed) {
  exportFunction(csConnectExtension, window, { defineAs: "csConnectExtension" });
  exportFunction(csPostMessage, window, { defineAs: "csPostMessage" });
}

/*
 * SDAT pouští do ICAPKIService.js jen Chrome a Edge (podle User-Agentu). Když Firefox
 * hlásí UA Chromu, knihovna místo csConnectExtension volá chrome.runtime.connect(id)
 * a s vráceným portem pracuje přímo. Firefox stránkám objekt chrome nedává, takže
 * ho tady doplníme: port se chová jako chromový a zprávy jdou stejnou cestou
 * do background.js.
 */
function exposeChromeRuntime() {
  const page = window.wrappedJSObject;
  if (page.chrome && page.chrome.runtime && page.chrome.runtime.connect) return;

  const chromeObj = page.chrome || new window.Object();
  const runtime = new window.Object();

  exportFunction(function connect() {
    const msgListeners = [];
    const discListeners = [];
    const extPort = browser.runtime.connect({ name: "libresdat-page" });
    let alive = true;

    extPort.onMessage.addListener((m) => {
      const forPage = cloneInto(m, window);
      for (const fn of msgListeners.slice()) {
        try { fn(forPage); } catch (e) { console.error("LibreSDAT:", e); }
      }
    });
    extPort.onDisconnect.addListener(() => {
      alive = false;
      for (const fn of discListeners.slice()) {
        try { fn(pagePort); } catch (e) { console.error("LibreSDAT:", e); }
      }
    });

    const pagePort = new window.Object();
    const onMessage = new window.Object();
    const onDisconnect = new window.Object();
    exportFunction((fn) => { msgListeners.push(fn); }, onMessage, { defineAs: "addListener" });
    exportFunction((fn) => {
      const i = msgListeners.indexOf(fn);
      if (i >= 0) msgListeners.splice(i, 1);
    }, onMessage, { defineAs: "removeListener" });
    exportFunction((fn) => { discListeners.push(fn); }, onDisconnect, { defineAs: "addListener" });
    exportFunction((fn) => {
      const i = discListeners.indexOf(fn);
      if (i >= 0) discListeners.splice(i, 1);
    }, onDisconnect, { defineAs: "removeListener" });
    exportFunction((m) => {
      if (!alive) throw new window.Error("Attempting to use a disconnected port object");
      extPort.postMessage(plain(m));
    }, pagePort, { defineAs: "postMessage" });
    exportFunction(() => {
      if (alive) { alive = false; extPort.disconnect(); }
    }, pagePort, { defineAs: "disconnect" });
    pagePort.onMessage = onMessage;
    pagePort.onDisconnect = onDisconnect;
    pagePort.name = "";
    return pagePort;
  }, runtime, { defineAs: "connect" });

  chromeObj.runtime = runtime;
  page.chrome = chromeObj;
}

if (signingAllowed) exposeChromeRuntime();

/*
 * Na doménách SDAT se stránce hlásíme jako Chrome na Windows (viz sdat_ua.js).
 * Gettery se definují na Navigator.prototype stránky ještě před jejími skripty.
 */
function spoofNavigator() {
  if (!isSdatHost(location.hostname)) return;
  const ua = sdatUserAgent();
  const major = String(sdatChromeMajor());
  const page = window.wrappedJSObject;
  const proto = page.Navigator.prototype;
  const define = (name, value) => {
    Object.defineProperty(proto, name, {
      get: exportFunction(() => value, window),
      configurable: true,
      enumerable: true,
    });
  };
  define("userAgent", ua);
  define("appVersion", ua.slice("Mozilla/".length));
  define("platform", "Win32");
  define("vendor", "Google Inc.");
  define("oscpu", undefined);

  const brands = [
    { brand: "Chromium", version: major },
    { brand: "Google Chrome", version: major },
    { brand: "Not_A Brand", version: "24" },
  ];
  const uaData = cloneInto({ brands, mobile: false, platform: "Windows" }, window);
  exportFunction(() => page.Promise.resolve(cloneInto({
    brands, mobile: false, platform: "Windows", platformVersion: "15.0.0",
    architecture: "x86", bitness: "64", uaFullVersion: major + ".0.0.0",
  }, window)), uaData, { defineAs: "getHighEntropyValues" });
  exportFunction(() => cloneInto({ brands, mobile: false, platform: "Windows" }, window),
    uaData, { defineAs: "toJSON" });
  define("userAgentData", uaData);
}

spoofNavigator();
