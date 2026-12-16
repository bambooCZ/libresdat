"use strict";
// P1-07: rozšíření posílá stránce u chyb jen pevné texty, nic od Firefoxu ani od hostu.
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const source = fs.readFileSync(path.join(__dirname, "..", "..", "extension", "background.js"), "utf8");

/** Text argumentu od pozice start až po odpovídající závorku (řetězce v uvozovkách přeskočí). */
function argumentAt(start) {
  let depth = 1;
  for (let i = start; i < source.length; i++) {
    const c = source[i];
    if (c === '"') {
      i = source.indexOf('"', i + 1);
    } else if (c === "(") {
      depth++;
    } else if (c === ")" && --depth === 0) {
      return source.slice(start, i).trim();
    }
  }
  throw new Error("neuzavřená závorka");
}

test("errorMessage a fail dostávají jen řetězcové literály", () => {
  const texts = [];
  for (const m of source.matchAll(/\berrorMessage\(\s*ERR_\w+\s*,|\bfail\(/g)) {
    if (/function\s+$/.test(source.slice(Math.max(0, m.index - 9), m.index))) continue;
    texts.push(argumentAt(m.index + m[0].length));
  }
  assert.ok(texts.length >= 5, "volání se našla: " + texts.length);
  for (const text of texts) {
    if (text === "text") continue; // fail() předává svůj parametr do errorMessage
    assert.match(text, /^"[^"]*"(\s*\+\s*"[^"]*")*$/, "proměnný text pro stránku: " + text);
  }
});
