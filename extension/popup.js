"use strict";
// Okénko u tlačítka v liště: zapnutí a vypnutí podpory SDAT. Změnu v storage.local
// provede background (settings.js); okénko jen počká, až se projeví.
//
// Na kartě SDAT pak přejde na úvodní stránku SDAT. Změna identifikace prohlížeče během
// přihlášení SDAT relaci zruší a první načtení po změně (jakékoli URL) odmítne chybou 403;
// další už projde. Okénko proto úvodní stránku načte dvakrát.
const $ = (id) => document.getElementById(id);
let sdatTab = null;

function show(enabled) {
  $("off").hidden = enabled;
  $("on").hidden = !enabled;
}

/** Počká, až background zaregistruje (nebo odebere) content script a pravidlo pro hlavičky. */
async function applied(enabled) {
  for (let i = 0; i < 40; i++) {
    const scripts = await browser.scripting.getRegisteredContentScripts({ ids: [CONTENT_SCRIPT_ID] });
    const rules = await browser.declarativeNetRequest.getSessionRules();
    const done = enabled
      ? scripts.length === 1 && rules.some((r) => r.id === UA_RULE_ID)
      : scripts.length === 0 && !rules.some((r) => r.id === UA_RULE_ID);
    if (done) return;
    await new Promise((resolve) => setTimeout(resolve, 50));
  }
}

/** Načte url do karty a počká na dokončení (nejvýš 15 s). */
function navigate(tabId, url) {
  return new Promise((resolve) => {
    const done = () => {
      clearTimeout(timer);
      browser.tabs.onUpdated.removeListener(listener);
      resolve();
    };
    const listener = (id, change) => {
      if (id === tabId && change.status === "complete") done();
    };
    const timer = setTimeout(done, 15000);
    browser.tabs.onUpdated.addListener(listener);
    browser.tabs.update(tabId, { url });
  });
}

async function goToStartPage(tab) {
  const url = sdatStartPage(tab.url);
  await navigate(tab.id, url);
  await navigate(tab.id, url);
}

async function setEnabled(value) {
  for (const b of document.querySelectorAll("button")) b.disabled = true;
  await browser.storage.local.set({ [ENABLED_KEY]: value });
  await applied(value);
  if (sdatTab) await goToStartPage(sdatTab);
  window.close();
}

(async () => {
  // URL karty je vidět jen u stránek, ke kterým má rozšíření přístup, tedy u SDAT.
  const [tab] = await browser.tabs.query({ active: true, currentWindow: true });
  if (tab && typeof tab.url === "string" && SDAT_HOSTS.includes(new URL(tab.url).hostname)) {
    sdatTab = tab;
    $("enable").textContent = "Zapnout a přejít na přihlášení";
    $("disable").textContent = "Vypnout a přejít na úvod SDAT";
  }
  show(await readEnabled(browser));
})();

$("enable").addEventListener("click", () => setEnabled(true));
$("disable").addEventListener("click", () => setEnabled(false));
$("skip").addEventListener("click", () => window.close());
$("details").addEventListener("click", () => { browser.runtime.openOptionsPage(); window.close(); });
