"use strict";
/*
 * LibreSDAT – zapnutí podpory SDAT.
 *
 * Změna identifikace prohlížeče (hlavička User-Agent a navigator.*) a podpisové rozhraní
 * pro stránku jsou až po výslovném zapnutí na stránce rozšíření (welcome.html). Do té
 * doby není zaregistrovaný žádný content script a žádné pravidlo pro hlavičky, takže
 * Firefox se na SDAT chová beze změny. Vypnutí vrátí stejný stav.
 *
 * Funkce dostávají API prohlížeče parametrem, aby šly testovat mimo prohlížeč
 * (test/extension/settings.test.js).
 */

/** Klíč v storage.local: true jen po výslovném zapnutí. */
const ENABLED_KEY = "sdatEnabled";
const CONTENT_SCRIPT_ID = "libresdat-sdat";
const UA_RULE_ID = 1;
const CONTENT_SCRIPT_FILES = ["config.js", "sdat_ua.js", "policy.js", "content_script.js"];

/**
 * Match patterny pro content script z přesných původů. Firefox v match patternu neumí
 * port, ten hlídá content script i background podle SIGNING_ORIGINS.
 */
function signingMatches(origins) {
  const patterns = origins.map((origin) => {
    const url = new URL(origin);
    return url.protocol + "//" + url.hostname + "/*";
  });
  return [...new Set(patterns)];
}

/** Pravidlo, které na doménách SDAT nastaví hlavičku User-Agent Chromu (sdat_ua.js). */
function userAgentRule(userAgent, hosts) {
  return {
    id: UA_RULE_ID,
    priority: 1,
    action: {
      type: "modifyHeaders",
      requestHeaders: [{ header: "user-agent", operation: "set", value: userAgent }],
    },
    // Všechny typy požadavků: bez resourceTypes i excludedResourceTypes by pravidlo
    // vynechalo main_frame. Výčet typů nestačí – SDAT (ZK) posílá při odchodu ze stránky
    // sendBeacon (typ „beacon“) a požadavek s jiným UA mu zruší relaci.
    condition: { requestDomains: hosts, excludedResourceTypes: [] },
  };
}

async function readEnabled(api) {
  const stored = await api.storage.local.get(ENABLED_KEY);
  return stored[ENABLED_KEY] === true;
}

/**
 * Uvede content script a pravidlo pro hlavičky do stavu podle enabled.
 *
 * Pravidlo je dynamické, ne vázané na relaci: Firefox ho uloží a uplatní hned od startu.
 * Pravidlo relace se po restartu obnovovalo až z backgroundu a obnovená karta SDAT
 * mezitím poslala první požadavky s User-Agentem Firefoxu (P2-10), což SDAT může
 * vyhodnotit jako jiný prohlížeč a relaci zrušit.
 */
async function applyEnabled(api, enabled, origins, userAgent, hosts) {
  const registered = await api.scripting.getRegisteredContentScripts({ ids: [CONTENT_SCRIPT_ID] });
  if (enabled) {
    if (registered.length === 0) {
      await api.scripting.registerContentScripts([{
        id: CONTENT_SCRIPT_ID,
        matches: signingMatches(origins),
        js: CONTENT_SCRIPT_FILES,
        runAt: "document_start",
        persistAcrossSessions: true,
      }]);
    }
    await api.declarativeNetRequest.updateDynamicRules({
      removeRuleIds: [UA_RULE_ID],
      addRules: [userAgentRule(userAgent, hosts)],
    });
  } else {
    if (registered.length > 0) {
      await api.scripting.unregisterContentScripts({ ids: [CONTENT_SCRIPT_ID] });
    }
    await api.declarativeNetRequest.updateDynamicRules({ removeRuleIds: [UA_RULE_ID] });
  }
  // Pravidlo relace používala 0.1.11 a starší; po aktualizaci bez restartu by zůstalo.
  await api.declarativeNetRequest.updateSessionRules({ removeRuleIds: [UA_RULE_ID] });
}

/** Odznak tlačítka v liště na kartě SDAT: při vypnuté podpoře upozornění, jinak nic. */
function sdatBadge(enabled) {
  return enabled
    ? { text: "", title: "LibreSDAT: podpora SDAT je zapnutá" }
    : { text: "!", title: "LibreSDAT je vypnutý – klikněte pro zapnutí" };
}

/** Systémové oznámení při otevření SDAT, když je podpora vypnutá. */
function disabledNotice() {
  return {
    title: "LibreSDAT je vypnutý",
    message: "V SDAT teď podepisovat nejde. Klikněte sem a podporu SDAT zapněte, ideálně ještě před přihlášením.",
  };
}
