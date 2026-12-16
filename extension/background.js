"use strict";
/*
 * LibreSDAT – background.
 *
 * Podpora SDAT (změna identifikace prohlížeče a podpisové rozhraní) funguje jen po
 * výslovném zapnutí na stránce rozšíření (settings.js, welcome.html). Při instalaci se
 * ta stránka otevře sama.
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

// --- zapnutí podpory SDAT ---

let enabled = false;
/** Otevřená spojení se stránkami a jak je ukončit (při vypnutí). */
const openPages = new Map();

const apply = (value) => applyEnabled(browser, value, SIGNING_ORIGINS, sdatUserAgent(), SDAT_HOSTS)
  .catch((e) => console.error("LibreSDAT: nastavení podpory SDAT", e));

// Při každém probuzení backgroundu: stav z úložiště, content script a pravidlo podle něj
// (pravidlo pro hlavičky platí jen do restartu a verze Chromu se odvozuje z data).
const stateReady = readEnabled(browser)
  .catch(() => false)
  .then(async (value) => {
    enabled = value;
    await apply(value);
  });

browser.storage.onChanged.addListener((changes, area) => {
  if (area !== "local" || !(ENABLED_KEY in changes)) return;
  enabled = changes[ENABLED_KEY].newValue === true;
  apply(enabled);
  if (!enabled) {
    for (const close of [...openPages.values()]) close();
  }
});

// --- tlačítko v liště ---
// Kliknutí otevře okénko (popup.html) se zapnutím a vypnutím. Na kartách SDAT při vypnuté
// podpoře odznak „!“ a jednou za spuštění prohlížeče okénko samo (Firefox 149+), jinak
// systémové oznámení. Do stránky SDAT se před zapnutím nic nevkládá.

const SDAT_TAB_PATTERNS = SDAT_HOSTS.map((host) => "https://" + host + "/*");

browser.action.setBadgeBackgroundColor({ color: "#cf222e" }).catch(() => { /* nepodstatné */ });

function markTab(tabId) {
  const badge = sdatBadge(enabled);
  browser.action.setBadgeText({ tabId, text: badge.text }).catch(() => { /* karta zavřená */ });
  browser.action.setTitle({ tabId, title: badge.title }).catch(() => { /* karta zavřená */ });
}

function markSdatTabs() {
  browser.tabs.query({ url: SDAT_TAB_PATTERNS })
    .then((tabs) => tabs.forEach((tab) => markTab(tab.id)))
    .catch((e) => console.error("LibreSDAT: odznak na kartách SDAT", e));
}

// Upozornění při otevření SDAT s vypnutou podporou, jednou za spuštění prohlížeče
// (storage.session přežije uspání backgroundu, ne restart): okénko u tlačítka, a kde ho
// Firefox neotevře sám (před verzí 149, okno bez fokusu), systémové oznámení.
const NOTICE_ID = "libresdat-disabled";
const NOTICE_SHOWN_KEY = "disabledNoticeShown";

async function noticeDisabledOnce(tab) {
  const shown = await browser.storage.session.get(NOTICE_SHOWN_KEY);
  if (shown[NOTICE_SHOWN_KEY]) return;
  await browser.storage.session.set({ [NOTICE_SHOWN_KEY]: true });
  try {
    await browser.action.openPopup({ windowId: tab.windowId });
    return;
  } catch (e) {
    // Okénko nejde otevřít bez kliknutí: náhradou oznámení.
  }
  const notice = disabledNotice();
  await browser.notifications.create(NOTICE_ID, { type: "basic", title: notice.title, message: notice.message });
}

browser.notifications.onClicked.addListener((id) => {
  if (id !== NOTICE_ID) return;
  browser.notifications.clear(id);
  browser.runtime.openOptionsPage();
});

// Odznak podle karty platí do další navigace; po načtení stránky SDAT se nastaví znovu.
browser.tabs.onUpdated.addListener((tabId, change, tab) => {
  stateReady.then(() => {
    markTab(tabId);
    if (!enabled && change.status === "complete" && tab.active) {
      noticeDisabledOnce(tab).catch((e) => console.error("LibreSDAT: oznámení", e));
    }
  });
}, { urls: SDAT_TAB_PATTERNS, properties: ["status"] });
stateReady.then(markSdatTabs);
browser.storage.onChanged.addListener((changes, area) => {
  if (area === "local" && ENABLED_KEY in changes) markSdatTabs();
});

browser.runtime.onInstalled.addListener((details) => {
  if (details.reason === "install") {
    browser.tabs.create({ url: browser.runtime.getURL("welcome.html") });
  }
});

// --- spojení se stránkou ---

browser.runtime.onConnect.addListener((page) => {
  const origin = verifiedOrigin(page, browser.runtime.id, SIGNING_ORIGINS);
  if (!origin) {
    console.warn("LibreSDAT: spojení z nepovoleného odesílatele odmítnuto");
    page.disconnect();
    return;
  }
  // Zprávy, které přijdou dřív, než je znám stav zapnutí, počkají.
  const early = [];
  let gone = false;
  const collect = (m) => early.push(m);
  const leave = () => { gone = true; };
  page.onMessage.addListener(collect);
  page.onDisconnect.addListener(leave);
  stateReady.then(() => {
    page.onMessage.removeListener(collect);
    page.onDisconnect.removeListener(leave);
    if (gone) return;
    if (!enabled) {
      console.warn("LibreSDAT: podpora SDAT není zapnutá, spojení odmítnuto");
      page.disconnect();
      return;
    }
    servePage(page, origin, early);
  });
});

function servePage(page, origin, early) {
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
      console.error("LibreSDAT: verze rozšíření " + VERSION + ", verze nativní aplikace " + m.hostVersion);
      fail("rozšíření a nativní aplikace nejsou ze stejného vydání; nainstalujte obě části znovu"
        + " z jednoho libresdat.zip");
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
        // Text chyby od Firefoxu jen do konzole rozšíření; stránka dostane pevný text.
        send(errorMessage(ERR_HOST_UNAVAILABLE, "nativní aplikace není dostupná; je LibreSDAT nainstalovaný (install.sh)?"));
      }
    });
    native.postMessage({ type: "libresdat-hello", origin, extensionVersion: VERSION });
    helloTimer = setTimeout(() => fail("nativní aplikace neodpověděla; přeinstalujte LibreSDAT"), HELLO_TIMEOUT_MS);
    return native;
  };

  const closeNative = () => {
    clearTimeout(helloTimer);
    if (native) {
      if (ready) {
        try { native.postMessage({ type: "directive", content: "close" }); } catch (e) { /* už ukončen */ }
      }
      native.disconnect();
      native = null;
    }
  };

  const onPageMessage = (m) => {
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
  };

  // Vypnutí podpory SDAT ukončí i otevřená spojení (onDisconnect se při vlastním
  // disconnect() nevolá, proto úklid zvlášť).
  openPages.set(page, () => {
    openPages.delete(page);
    closeNative();
    try { page.disconnect(); } catch (e) { /* už odpojeno */ }
  });
  page.onMessage.addListener(onPageMessage);
  page.onDisconnect.addListener(() => {
    openPages.delete(page);
    closeNative();
  });
  for (const m of early) onPageMessage(m);
}
