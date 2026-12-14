"use strict";
/*
 * LibreSDAT – background.
 *
 * Každá stránka (spojení z content scriptu) dostane vlastní instanci nativního hostu
 * „libresdat“. Direktivy, které obsluhuje samo rozšíření (připojení, verze),
 * vyřídíme tady; vše ostatní jde beze změny hostu a jeho odpovědi zpět stránce.
 */

const HOST = "libresdat";
const ERR_HOST_UNAVAILABLE = 11001;
const ERR_COOKIE = 11008;

const encodeB64 = (text) => btoa(unescape(encodeURIComponent(text)));

function errorMessage(number, text) {
  return { type: "error", number, content: encodeB64("LibreSDAT: " + text) };
}

browser.runtime.onConnect.addListener((page) => {
  let native = null;

  const send = (m) => {
    try { page.postMessage(m); } catch (e) { /* stránka už je pryč */ }
  };

  const nativePort = () => {
    if (native) return native;
    native = browser.runtime.connectNative(HOST);
    native.onMessage.addListener(send);
    native.onDisconnect.addListener((p) => {
      const err = p.error ? p.error.message : "";
      native = null;
      if (err) {
        console.error("LibreSDAT: nativní host:", err);
        send(errorMessage(ERR_HOST_UNAVAILABLE, "nativní aplikace není dostupná (" + err + ")"));
      }
    });
    return native;
  };

  page.onMessage.addListener((m) => {
    if (m.type === "directive") {
      if (m.content === "connectExtension") {
        send({ type: "directive", content: "connectExtension" });
        return;
      }
      if (m.content === "extensionVersion") {
        send({ type: "directive", content: { extensionVersion: browser.runtime.getManifest().version } });
        return;
      }
      if (m.purpose === "cookie") {
        // Rozšíření ČNB umí na žádost stránky vložit do volání hodnoty cookies (i HttpOnly).
        // SDAT to při podpisu nepoužívá, a tak to LibreSDAT záměrně neumí: žádná stránka
        // nedostane přes rozšíření cookies do nativní aplikace. Kdyby to SDAT začal
        // vyžadovat, uvidí se tahle chyba.
        console.warn("LibreSDAT: stránka žádá o předání cookies, to není podporováno");
        send(errorMessage(ERR_COOKIE, "předávání cookies není podporováno"));
        return;
      }
    }
    nativePort().postMessage(m);
  });

  page.onDisconnect.addListener(() => {
    if (native) {
      try { native.postMessage({ type: "directive", content: "close" }); } catch (e) { /* už ukončen */ }
      native.disconnect();
      native = null;
    }
  });
});

// Hlavička User-Agent na doménách SDAT (viz sdat_ua.js). Session pravidlo se nastaví
// při každém probuzení backgroundu, takže verze Chromu drží krok s datem.
browser.declarativeNetRequest.updateSessionRules({
  removeRuleIds: [1],
  addRules: [{
    id: 1,
    priority: 1,
    action: {
      type: "modifyHeaders",
      requestHeaders: [{ header: "user-agent", operation: "set", value: sdatUserAgent() }],
    },
    // Všechny typy požadavků: bez resourceTypes i excludedResourceTypes by pravidlo
    // vynechalo main_frame. Výčet typů nestačí – SDAT (ZK) posílá při odchodu ze stránky
    // sendBeacon (typ „beacon“) a požadavek s jiným UA mu zruší relaci.
    condition: {
      requestDomains: SDAT_HOSTS,
      excludedResourceTypes: [],
    },
  }],
}).catch((e) => console.error("LibreSDAT: pravidlo pro User-Agent", e));
