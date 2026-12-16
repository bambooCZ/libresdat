"use strict";
/*
 * LibreSDAT – nastavení VÝVOJOVÉHO sestavení (tools/dev-extension.sh ho dá místo
 * extension/config.js). Jiné jméno hostu než vydání a navíc testovací stránka
 * z test/serve.sh. Do distribučního XPI se nedostane.
 */

const LIBRESDAT_HOST = "rocks.mrvik.libresdat.dev";

const SIGNING_ORIGINS = [
  "https://sdat.cnb.cz", "https://sdatt.cnb.cz",
  "http://localhost:8765", "http://127.0.0.1:8765",
];
