"use strict";
// Verze protokolu mezi rozšířením a hostem (extension/policy.js, Version.java).
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const root = path.join(__dirname, "..", "..");
const context = vm.createContext({});
vm.runInContext(fs.readFileSync(path.join(root, "extension/policy.js"), "utf8"), context);
const p = vm.runInContext("({ LIBRESDAT_PROTOCOL, nativeHelloAccepted })", context);

test("rozšíření a host mají stejnou verzi protokolu", () => {
  const java = fs.readFileSync(path.join(root, "src/main/java/rocks/mrvik/libresdat/host/Version.java"), "utf8");
  const m = java.match(/static final int PROTOCOL = (\d+);/);
  assert.ok(m, "Version.PROTOCOL v hostu");
  assert.equal(p.LIBRESDAT_PROTOCOL, Number(m[1]));
});

test("odpověď hostu: jen stejná verze protokolu a ok", () => {
  const ok = { type: "libresdat-hello", ok: true, hostVersion: "9.9.9", protocol: p.LIBRESDAT_PROTOCOL };
  assert.equal(p.nativeHelloAccepted(ok), true, "jiné vydání se stejným protokolem");
  assert.equal(p.nativeHelloAccepted({ ...ok, ok: false }), false, "host odmítl");
  assert.equal(p.nativeHelloAccepted({ ...ok, protocol: p.LIBRESDAT_PROTOCOL + 1 }), false, "jiný protokol");
  assert.equal(p.nativeHelloAccepted({ ...ok, protocol: String(p.LIBRESDAT_PROTOCOL) }), false, "text místo čísla");
  const old = { type: "libresdat-hello", ok: true, hostVersion: "0.1.11" };
  assert.equal(p.nativeHelloAccepted(old), false, "host 0.1.11 bez verze protokolu (P1-11)");
  assert.equal(p.nativeHelloAccepted(null), false);
  assert.equal(p.nativeHelloAccepted({ ...ok, type: "jiny" }), false);
});
