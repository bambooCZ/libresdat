"use strict";
/*
 * LibreSDAT – User-Agent pro SDAT.
 *
 * SDAT pustí k podepisování jen Chrome a Edge a rozhoduje podle User-Agentu.
 * Na doménách SDAT (a jen tam běží i podpisové rozhraní) se proto Firefox představí jako Chrome na Windows: background
 * přepisuje hlavičku User-Agent, content script vlastnosti navigator.*. Jinde se
 * nic nemění. Verze Chromu se odvozuje z data, aby UA nezastaral; síťový dotaz
 * se nedělá.
 */
const SDAT_HOSTS = ["sdat.cnb.cz", "sdatt.cnb.cz"];

/*
 * Chrome vychází od verze 153 (8. 9. 2026) zhruba každé 2 týdny. Odhad je záměrně
 * asi o 2 verze pozadu: to je u uživatelů běžné, verze napřed by byla podezřelá.
 * Přestávky přes svátky ho posouvají dopředu asi o verzi a půl za rok, proto jednou
 * za rok při vydání LibreSDAT výchozí bod posunout.
 */
function sdatChromeMajor(now = Date.now()) {
  const START = Date.UTC(2026, 8, 8);
  const TWO_WEEKS = 14 * 24 * 3600 * 1000;
  return 150 + Math.max(0, Math.floor((now - START) / TWO_WEEKS));
}

function sdatUserAgent() {
  return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
    + sdatChromeMajor() + ".0.0.0 Safari/537.36";
}

function isSdatHost(hostname) {
  return SDAT_HOSTS.includes(hostname);
}
