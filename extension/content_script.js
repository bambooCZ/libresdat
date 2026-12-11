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

exportFunction(csConnectExtension, window, { defineAs: "csConnectExtension" });
exportFunction(csPostMessage, window, { defineAs: "csPostMessage" });
