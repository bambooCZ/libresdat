"use strict";
/*
 * LibreSDAT – User-Agent pro SDAT.
 *
 * SDAT pustí k podepisování jen Chrome a Edge a rozhoduje podle User-Agentu.
 * Na doménách SDAT se proto Firefox představí jako Chrome na Windows: background
 * přepisuje hlavičku User-Agent, content script vlastnosti navigator.*. Jinde se
 * nic nemění. Verze Chromu se odvozuje z data (vychází každé 4 týdny), aby UA
 * nezastaral.
 */
const SDAT_HOSTS = ["sdat.cnb.cz", "sdatt.cnb.cz"];

function sdatChromeMajor(now = Date.now()) {
  const CHROME_138 = Date.UTC(2025, 5, 24); // vydání Chrome 138
  const FOUR_WEEKS = 28 * 24 * 3600 * 1000;
  return 138 + Math.max(0, Math.floor((now - CHROME_138) / FOUR_WEEKS));
}

function sdatUserAgent() {
  return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
    + sdatChromeMajor() + ".0.0.0 Safari/537.36";
}

function isSdatHost(hostname) {
  return SDAT_HOSTS.some((h) => hostname === h || hostname.endsWith("." + h));
}
