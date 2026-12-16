"use strict";
// Testy extension/policy.js mimo prohlížeč: node --test test/extension/
// Soubory rozšíření nejsou moduly, proto se načtou do vlastního kontextu jako v prohlížeči.
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const root = path.join(__dirname, "..", "..");
function load(configFile = "extension/config.js") {
  const context = vm.createContext({ URL, TextEncoder, TextDecoder, atob, btoa });
  for (const file of [configFile, "extension/policy.js"]) {
    vm.runInContext(fs.readFileSync(path.join(root, file), "utf8"), context, { filename: file });
  }
  return vm.runInContext(
    "({ verifiedOrigin, classifyPageMessage, encodeB64, decodeB64, SIGNING_ORIGINS, LIBRESDAT_HOST, PAGE_PORT_NAME })",
    context);
}
const p = load();
const EXT = "libresdat@mrvik.rocks";

function port(overrides = {}, senderOverrides = {}) {
  return {
    name: p.PAGE_PORT_NAME,
    sender: { id: EXT, tab: { id: 1 }, frameId: 0, url: "https://sdatt.cnb.cz/sdat/podani", ...senderOverrides },
    ...overrides,
  };
}

function call(name, extra = {}) {
  const content = p.encodeB64(JSON.stringify({ library: "x", function: { name, inParamsVal: ["ž"] } }));
  return { type: "call", id: 5, content, ...extra };
}

test("distribuční config: jen SDAT na HTTPS a jméno hostu vydání", () => {
  assert.deepEqual([...p.SIGNING_ORIGINS], ["https://sdat.cnb.cz", "https://sdatt.cnb.cz"]);
  assert.equal(p.LIBRESDAT_HOST, "rocks.mrvik.libresdat");
});

test("povolený odesílatel: původ SDAT z údajů Firefoxu", () => {
  assert.equal(p.verifiedOrigin(port(), EXT, p.SIGNING_ORIGINS), "https://sdatt.cnb.cz");
  assert.equal(p.verifiedOrigin(port({}, { url: "https://sdat.cnb.cz/" }), EXT, p.SIGNING_ORIGINS),
    "https://sdat.cnb.cz");
});

test("nepovolený původ, schéma a port", () => {
  for (const url of [
    "https://example.com/", "http://sdat.cnb.cz/", "https://sdat.cnb.cz:8443/", "https://sdat.cnb.cz.example.com/",
    "http://localhost:8765/", "http://127.0.0.1:8765/", "about:blank", "data:text/html,x", "nesmysl",
  ]) {
    assert.equal(p.verifiedOrigin(port({}, { url }), EXT, p.SIGNING_ORIGINS), null, url);
  }
});

test("nepovolený rámec, odesílatel a jméno portu", () => {
  assert.equal(p.verifiedOrigin(port({}, { frameId: 3 }), EXT, p.SIGNING_ORIGINS), null, "vnořený rámec");
  assert.equal(p.verifiedOrigin(port({}, { frameId: undefined }), EXT, p.SIGNING_ORIGINS), null, "bez rámce");
  assert.equal(p.verifiedOrigin(port({}, { id: "jine@rozsireni" }), EXT, p.SIGNING_ORIGINS), null, "jiné rozšíření");
  assert.equal(p.verifiedOrigin(port({}, { tab: undefined }), EXT, p.SIGNING_ORIGINS), null, "bez karty");
  assert.equal(p.verifiedOrigin(port({ sender: undefined }), EXT, p.SIGNING_ORIGINS), null, "bez odesílatele");
  assert.equal(p.verifiedOrigin(port({ name: "jiny-port" }), EXT, p.SIGNING_ORIGINS), null, "jiné jméno portu");
  assert.equal(p.verifiedOrigin(null, EXT, p.SIGNING_ORIGINS), null);
});

test("vývojový config přidá jen testovací stránku na portu 8765", () => {
  const dev = load("tools/dev-config.js");
  assert.equal(dev.LIBRESDAT_HOST, "rocks.mrvik.libresdat.dev");
  const origins = [...dev.SIGNING_ORIGINS];
  assert.equal(dev.verifiedOrigin(port({}, { url: "http://localhost:8765/" }), EXT, origins), "http://localhost:8765");
  assert.equal(dev.verifiedOrigin(port({}, { url: "http://localhost:8080/" }), EXT, origins), null);
});

test("povolené volání jde hostu jen s položkami type, id, content", () => {
  const d = p.classifyPageMessage(call("IcsxXadesSignDetached", { navic: "x" }));
  assert.equal(d.action, "forward");
  assert.deepEqual(Object.keys(d.message).sort(), ["content", "id", "type"]);
});

test("nepodporovaná operace: odpověď s chybou 9002 bez hostu", () => {
  const d = p.classifyPageMessage(call("IcsxCertificateImport"));
  assert.equal(d.action, "reply");
  assert.equal(d.response.type, "response");
  assert.equal(d.response.id, 5);
  const fn = JSON.parse(p.decodeB64(d.response.content)).function;
  assert.equal(fn.name, "IcsxCertificateImport");
  assert.equal(fn.returnVal, 9002);
  assert.deepEqual([...fn.outParamsVal], []);
});

test("neplatné struktury se zahodí", () => {
  const bad = [
    null, "text", [], 42,
    { type: "call", id: 1 },
    { type: "call", id: {}, content: call("InitHost").content },
    { type: "call", id: 1, content: "není base64!" },
    { type: "call", id: 1, content: p.encodeB64("není JSON") },
    { type: "call", id: 1, content: p.encodeB64(JSON.stringify({ function: "InitHost" })) },
    { type: "call", id: 1, content: p.encodeB64(JSON.stringify({ function: { name: 7 } })) },
    { type: "call", id: 1, content: p.encodeB64(JSON.stringify({ function: { name: "InitHost", inParamsVal: "x" } })) },
    { type: "libresdat-hello", origin: "https://sdat.cnb.cz", extensionVersion: "0.1.0" },
    { type: "response" },
    { type: "directive", content: "close" },
    { type: "directive", content: "neco" },
    { type: "confirm", id: 1 },
  ];
  for (const m of bad) assert.equal(p.classifyPageMessage(m).action, "drop", JSON.stringify(m));
});

test("úvodní zprávu stránka podvrhnout nemůže", () => {
  const d = p.classifyPageMessage({ type: "libresdat-hello", origin: "https://sdat.cnb.cz", extensionVersion: "0" });
  assert.equal(d.action, "drop");
});

test("direktivy, které vyřídí background", () => {
  assert.equal(p.classifyPageMessage({ type: "directive", content: "connectExtension" }).action, "connect");
  assert.equal(p.classifyPageMessage({ type: "directive", content: "extensionVersion" }).action, "version");
  assert.equal(p.classifyPageMessage({ type: "directive", purpose: "cookie" }).action, "cookie");
});

test("base64 s UTF-8 tam i zpět", () => {
  assert.equal(p.decodeB64(p.encodeB64("žluťoučký kůň")), "žluťoučký kůň");
});
