"use strict";
/*
 * LibreSDAT – background.
 *
 * Každá stránka (spojení z content scriptu) dostane vlastní instanci nativního hostu.
 * Původ stránky ověří background podle údajů Firefoxu o odesílateli (policy.js) a pošle
 * ho hostu v úvodní zprávě spolu s verzí rozšíření. Host odpoví svou verzí; dokud
 * se verze neshodují, nejde ke hostu nic dalšího. Direktivy, které obsluhuje samo
 * rozšíření (připojení, verze), vyřídí background; volání propustí jen v doložené
 * podobě (policy.js).
 */

const ERR_HOST_UNAVAILABLE = 11001;
const ERR_COOKIE = 11008;
/** Jak dlouho čekat na odpověď hostu na úvodní zprávu (start Javy). */
const HELLO_TIMEOUT_MS = 20000;
const VERSION = browser.runtime.getManifest().version;

function errorMessage(number, text) {
  return { type: "error", number, content: encodeB64("LibreSDAT: " + text) };
}

browser.runtime.onConnect.addListener((page) => {
  const origin = verifiedOrigin(page, browser.runtime.id, SIGNING_ORIGINS);
  if (!origin) {
    console.warn("LibreSDAT: spojení z nepovoleného odesílatele odmítnuto");
    page.disconnect();
    return;
  }

  let native = null;
  let ready = false;
  let failed = false;
  let pending = [];
  let helloTimer = null;

  const send = (m) => {
    try { page.postMessage(m); } catch (e) { /* stránka už je pryč */ }
  };

  const fail = (text) => {
    failed = true;
    clearTimeout(helloTimer);
    pending = [];
    console.error("LibreSDAT: " + text);
    send(errorMessage(ERR_HOST_UNAVAILABLE, text));
    if (native) {
      try { native.disconnect(); } catch (e) { /* už odpojeno */ }
      native = null;
    }
  };

  const onHello = (m) => {
    clearTimeout(helloTimer);
    if (!m || m.type !== "libresdat-hello" || typeof m.hostVersion !== "string") {
      fail("nativní aplikace neodpověděla podle protokolu; přeinstalujte LibreSDAT");
      return;
    }
    if (m.hostVersion !== VERSION || m.ok !== true) {
      fail("rozšíření (" + VERSION + ") a nativní aplikace (" + m.hostVersion + ") nejsou ze stejného"
        + " vydání; nainstalujte obě části znovu z jednoho libresdat.zip");
      return;
    }
    ready = true;
    for (const queued of pending) native.postMessage(queued);
    pending = [];
  };

  const nativePort = () => {
    if (native) return native;
    ready = false;
    native = browser.runtime.connectNative(LIBRESDAT_HOST);
    native.onMessage.addListener((m) => {
      if (!ready) onHello(m);
      else send(m);
    });
    native.onDisconnect.addListener((p) => {
      const err = p.error ? p.error.message : "";
      native = null;
      ready = false;
      clearTimeout(helloTimer);
      if (err && !failed) {
        console.error("LibreSDAT: nativní host:", err);
        send(errorMessage(ERR_HOST_UNAVAILABLE, "nativní aplikace není dostupná (" + err + ")"));
      }
    });
    native.postMessage({ type: "libresdat-hello", origin, extensionVersion: VERSION });
    helloTimer = setTimeout(() => fail("nativní aplikace neodpověděla; přeinstalujte LibreSDAT"), HELLO_TIMEOUT_MS);
    return native;
  };

  page.onMessage.addListener((m) => {
    if (failed) return;
    const decision = classifyPageMessage(m);
    switch (decision.action) {
      case "connect":
        send({ type: "directive", content: "connectExtension" });
        return;
      case "version":
        send({ type: "directive", content: { extensionVersion: VERSION } });
        return;
      case "cookie":
        // Rozšíření ČNB umí na žádost stránky vložit do volání hodnoty cookies (i HttpOnly).
        // SDAT to při podpisu nepoužívá, a tak to LibreSDAT záměrně neumí: žádná stránka
        // nedostane přes rozšíření cookies do nativní aplikace. Kdyby to SDAT začal
        // vyžadovat, uvidí se tahle chyba.
        console.warn("LibreSDAT: stránka žádá o předání cookies, to není podporováno");
        send(errorMessage(ERR_COOKIE, "předávání cookies není podporováno"));
        return;
      case "reply":
        console.warn("LibreSDAT: stránka volá operaci, kterou LibreSDAT neobsluhuje");
        send(decision.response);
        return;
      case "forward": {
        const port = nativePort();
        if (ready) port.postMessage(decision.message);
        else pending.push(decision.message);
        return;
      }
      default:
        if (decision.reason) console.warn("LibreSDAT: zpráva ze stránky zahozena: " + decision.reason);
    }
  });

  page.onDisconnect.addListener(() => {
    clearTimeout(helloTimer);
    if (native) {
      if (ready) {
        try { native.postMessage({ type: "directive", content: "close" }); } catch (e) { /* už ukončen */ }
      }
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
