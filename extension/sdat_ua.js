"use strict";
/*
 * LibreSDAT – User-Agent pro SDAT.
 *
 * SDAT pustí k podepisování jen Chrome a Edge a rozhoduje podle User-Agentu.
 * Na doménách SDAT (a jen tam běží i podpisové rozhraní) se proto Firefox představí jako Chrome na Windows: background
 * přepisuje hlavičku User-Agent, content script vlastnosti navigator.*. Jinde se
 * nic nemění. Verze Chromu se odvozuje z data podle tabulky vydání, aby UA
 * nezastaral; síťový dotaz se nedělá.
 */
const SDAT_HOSTS = ["sdat.cnb.cz", "sdatt.cnb.cz"];

/*
 * Data vydání stabilního Chromu od verze 153 (od ní vychází každé 2 týdny, s přestávkou
 * přes Vánoce). Zdroj: plán vydání na chromiumdash.appspot.com, stav k 17. 12. 2026.
 * Při novém vydání LibreSDAT tabulku prodloužit. Za jejím koncem se počítá po 2 týdnech.
 */
const CHROME_STABLE_FROM = 153;
const CHROME_STABLE_DATES = [
  "2026-09-08", "2026-09-22", "2026-10-06", "2026-10-20", "2026-11-03", "2026-11-17",
  "2026-12-08", "2027-01-05", "2027-01-19", "2027-02-02", "2027-02-16", "2027-03-02",
  "2027-03-16", "2027-03-30", "2027-04-13", "2027-04-27", "2027-05-11", "2027-05-25",
  "2027-06-08", "2027-06-22",
];

function sdatChromeMajor(now = Date.now()) {
  const TWO_WEEKS = 14 * 24 * 3600 * 1000;
  let major = CHROME_STABLE_FROM - 1;
  CHROME_STABLE_DATES.forEach((date, i) => {
    if (now >= Date.parse(date + "T00:00:00Z")) major = CHROME_STABLE_FROM + i;
  });
  const lastIndex = CHROME_STABLE_DATES.length - 1;
  const last = Date.parse(CHROME_STABLE_DATES[lastIndex] + "T00:00:00Z");
  if (now > last) major = CHROME_STABLE_FROM + lastIndex + Math.floor((now - last) / TWO_WEEKS);
  return major;
}

function sdatUserAgent() {
  return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/"
    + sdatChromeMajor() + ".0.0.0 Safari/537.36";
}

function isSdatHost(hostname) {
  return SDAT_HOSTS.includes(hostname);
}
