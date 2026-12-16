"use strict";
// Testy extension/sdat_ua.js (P2-10): verze Chromu podle plánu vydání, bez síťového dotazu.
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const context = vm.createContext({});
const file = path.join(__dirname, "..", "..", "extension", "sdat_ua.js");
vm.runInContext(fs.readFileSync(file, "utf8"), context, { filename: file });
const major = (iso) => vm.runInContext(`sdatChromeMajor(Date.parse("${iso}"))`, context);

test("verze odpovídá stabilnímu Chromu k danému dni", () => {
  assert.equal(major("2026-12-16T12:00:00Z"), 159, "den auditu");
  assert.equal(major("2026-12-08T00:00:00Z"), 159, "den vydání 159");
  assert.equal(major("2026-12-07T23:59:59Z"), 158);
  assert.equal(major("2027-01-04T12:00:00Z"), 159, "přes Vánoce nová verze nevyšla");
  assert.equal(major("2027-01-05T12:00:00Z"), 160);
  assert.equal(major("2026-09-08T12:00:00Z"), 153);
});

test("před začátkem tabulky a za jejím koncem", () => {
  assert.equal(major("2026-01-01T00:00:00Z"), 152);
  assert.equal(major("2027-06-22T12:00:00Z"), 172);
  assert.equal(major("2027-07-06T12:00:00Z"), 173, "po 2 týdnech za koncem tabulky");
});

test("User-Agent Chromu na Windows s odhadnutou verzí", () => {
  const ua = vm.runInContext("sdatUserAgent()", context);
  assert.match(ua, /^Mozilla\/5\.0 \(Windows NT 10\.0; Win64; x64\) .* Chrome\/\d+\.0\.0\.0 Safari\/537\.36$/);
});
