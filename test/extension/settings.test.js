"use strict";
// Testy extension/settings.js (P1-10): změna identifikace a podpisové rozhraní jen po zapnutí.
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const root = path.join(__dirname, "..", "..");
function load(configFile = "extension/config.js") {
  const context = vm.createContext({ URL });
  for (const file of [configFile, "extension/sdat_ua.js", "extension/settings.js"]) {
    vm.runInContext(fs.readFileSync(path.join(root, file), "utf8"), context, { filename: file });
  }
  return vm.runInContext(`({ readEnabled, applyEnabled, signingMatches, sdatBadge, disabledNotice, ENABLED_KEY,
    origins: SIGNING_ORIGINS, hosts: SDAT_HOSTS, ua: sdatUserAgent() })`, context);
}
const s = load();

/** Náhrada API prohlížeče se stavem, jaký by viděl Firefox. */
function fakeBrowser(stored = {}) {
  const state = { scripts: new Map(), rules: new Map(), sessionRules: new Map(), stored: { ...stored } };
  return {
    state,
    storage: { local: { get: async (key) => (key in state.stored ? { [key]: state.stored[key] } : {}) } },
    scripting: {
      getRegisteredContentScripts: async ({ ids }) => ids.filter((id) => state.scripts.has(id)).map((id) => state.scripts.get(id)),
      registerContentScripts: async (list) => list.forEach((cs) => {
        if (state.scripts.has(cs.id)) throw new Error("už registrovaný: " + cs.id);
        state.scripts.set(cs.id, cs);
      }),
      unregisterContentScripts: async ({ ids }) => ids.forEach((id) => state.scripts.delete(id)),
    },
    declarativeNetRequest: {
      updateDynamicRules: async ({ removeRuleIds = [], addRules = [] }) => {
        removeRuleIds.forEach((id) => state.rules.delete(id));
        addRules.forEach((r) => state.rules.set(r.id, r));
      },
      updateSessionRules: async ({ removeRuleIds = [], addRules = [] }) => {
        removeRuleIds.forEach((id) => state.sessionRules.delete(id));
        addRules.forEach((r) => state.sessionRules.set(r.id, r));
      },
    },
  };
}
const apply = (api, enabled) => s.applyEnabled(api, enabled, s.origins, s.ua, s.hosts);

test("po instalaci je podpora SDAT vypnutá", async () => {
  assert.equal(await s.readEnabled(fakeBrowser()), false);
  assert.equal(await s.readEnabled(fakeBrowser({ [s.ENABLED_KEY]: "true" })), false, "jen přesně true");
  assert.equal(await s.readEnabled(fakeBrowser({ [s.ENABLED_KEY]: true })), true);
});

test("vypnuto: žádný content script ani změna User-Agentu", async () => {
  const api = fakeBrowser();
  await apply(api, false);
  assert.equal(api.state.scripts.size, 0, "stránka nemá rozhraní ani změněné navigator.*");
  assert.equal(api.state.rules.size, 0, "odchází User-Agent Firefoxu");
});

test("zapnuto: content script na SDAT a User-Agent Chromu jen na doménách SDAT", async () => {
  const api = fakeBrowser();
  await apply(api, true);
  const cs = api.state.scripts.get("libresdat-sdat");
  assert.deepEqual([...cs.matches], ["https://sdat.cnb.cz/*", "https://sdatt.cnb.cz/*"]);
  assert.deepEqual([...cs.js], ["config.js", "sdat_ua.js", "policy.js", "content_script.js"]);
  assert.equal(cs.runAt, "document_start");
  assert.notEqual(cs.allFrames, true, "jen hlavní rámec");
  const rule = api.state.rules.get(1);
  assert.deepEqual([...rule.condition.requestDomains], ["sdat.cnb.cz", "sdatt.cnb.cz"]);
  assert.match(rule.action.requestHeaders[0].value, /Chrome\/\d+/);
});

test("opakované zapnutí nic nezdvojí", async () => {
  const api = fakeBrowser();
  await apply(api, true);
  await apply(api, true);
  assert.equal(api.state.scripts.size, 1);
  assert.equal(api.state.rules.size, 1);
});

test("vypnutí vrátí stav jako před zapnutím", async () => {
  const api = fakeBrowser();
  await apply(api, true);
  await apply(api, false);
  assert.equal(api.state.scripts.size, 0);
  assert.equal(api.state.rules.size, 0);
});

test("vývojové sestavení: match pattern bez portu, port hlídá SIGNING_ORIGINS", () => {
  const dev = load("tools/dev-config.js");
  assert.deepEqual([...dev.signingMatches(dev.origins)],
    ["https://sdat.cnb.cz/*", "https://sdatt.cnb.cz/*", "http://localhost/*", "http://127.0.0.1/*"]);
});

test("odznak na kartě SDAT upozorní jen na vypnutou podporu", () => {
  assert.equal(s.sdatBadge(false).text, "!");
  assert.match(s.sdatBadge(false).title, /vypnutý/);
  assert.equal(s.sdatBadge(true).text, "");
});

test("oznámení o vypnuté podpoře je krátké a bez technických podrobností", () => {
  const n = s.disabledNotice();
  assert.match(n.title, /vypnutý/);
  assert.ok(n.message.length < 140, "systémová oznámení text zkracují");
  assert.doesNotMatch(n.message, /User-Agent|403/);
});

test("pravidlo pro hlavičky je dynamické (platí hned od startu), ne vázané na relaci", async () => {
  const api = fakeBrowser();
  await apply(api, true);
  assert.equal(api.state.rules.size, 1);
  assert.equal(api.state.sessionRules.size, 0);
});

test("pravidlo relace ze starší verze se odebere při zapnutí i vypnutí", async () => {
  for (const enabled of [true, false]) {
    const api = fakeBrowser();
    api.state.sessionRules.set(1, { id: 1 });
    await apply(api, enabled);
    assert.equal(api.state.sessionRules.size, 0, "enabled=" + enabled);
  }
});
