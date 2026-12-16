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

test("verze je asi o 2 pozadu za stabilním Chromem, ne napřed", () => {
  assert.equal(major("2026-12-16T12:00:00Z"), 157, "den auditu: stabilní 159");
  assert.equal(major("2027-01-19T12:00:00Z"), 159, "po Vánocích: stabilní 161");
  assert.equal(major("2026-01-01T00:00:00Z"), 150, "nikdy pod 150");
});

test("User-Agent Chromu na Windows s odhadnutou verzí", () => {
  const ua = vm.runInContext("sdatUserAgent()", context);
  assert.match(ua, /^Mozilla\/5\.0 \(Windows NT 10\.0; Win64; x64\) .* Chrome\/\d+\.0\.0\.0 Safari\/537\.36$/);
});
