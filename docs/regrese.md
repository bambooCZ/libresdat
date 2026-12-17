# Regresní test vydání

Ruční průchod Firefox → rozšíření → host před zveřejněním vydání (P2-01 plánu nápravy).
Automatické testy (`mvn verify`, `npm test`, testy instalace v CI) pokrývají host,
rozšíření a `install.sh` zvlášť. Tento postup ověří celek se skutečnými zdroji
certifikátů, které v CI spustit nejde (karta, profil Firefoxu, klíčenka).

Akceptační test v SDAT TEST (odeslání vstupní zprávy a stav jejího zpracování) je
samostatný krok; jeho protokol obsahuje údaje o vykazující osobě, a proto se ukládá
mimo tento repozitář.

## Protokol

Zkopírujte tabulky níže, vyplňte sloupec *Výsledek* (OK / CHYBA / nezkoušeno + poznámka)
a protokol uložte k vydání. **Nevkládejte** čísla vstupních zpráv, údaje z certifikátů,
cesty s osobními údaji ani hesla.

| Údaj | Hodnota |
|---|---|
| Vydání (tag, otisk `libresdat.zip` z `SHA256SUMS`) | |
| Datum | |
| Distribuce, architektura | |
| Firefox (verze, odkud: balíček, snap, flatpak, archiv) | |
| Java (`java -version`) | |
| Kdo testoval | |

## Příprava

- Zkušební soubor `.p12` s umělým certifikátem (třeba `openssl req -x509 …` a
  `openssl pkcs12 -export …`) a známým heslem.
- Karta nebo token s certifikátem (PKCS#11), pokud je k dispozici.
- Certifikát importovaný ve Firefoxu (*Nastavení → Certifikáty → Osobní*), pokud je
  k dispozici; profil s hlavním heslem i bez něj.
- Testovací stránka: vývojové rozšíření a `install.sh --dev` podle
  [podrobností](podrobnosti.md#vyzkoušení-bez-sdat), nebo rovnou SDAT TEST.

## Kroky

| # | Krok | Očekávaný výsledek | Výsledek |
|---|---|---|---|
| 1 | Ověřit stažený ZIP: `sha256sum -c SHA256SUMS`, `gh attestation verify libresdat.zip --repo bambooCZ/libresdat` | otisk sedí, atestace platná | |
| 2 | `./install.sh` z rozbaleného ZIPu | „Host nainstalován“, manifest v `~/.mozilla/native-messaging-hosts/` | |
| 3 | Nainstalovat `libresdat.xpi` v `about:addons` | Firefox vypíše deklarovaná data (obsah stránky, osobní a finanční údaje); otevře se úvodní stránka se stavem „vypnutá“ | |
| 4 | Otevřít SDAT (bez přihlášení), podpora vypnutá | okénko u tlačítka LibreSDAT nebo oznámení, odznak „!“; SDAT hlásí nepřipravené prostředí | |
| 5 | V okénku *Zapnout a obnovit stránku* | stránka se obnoví, odznak zmizí, *Test prostředí pro podepisování* ukazuje OK | |
| 6 | Restartovat Firefox s otevřenou kartou SDAT | po startu bez odhlášení, *Test prostředí* dál OK | |
| 7 | *Načíst* → zdroj **soubor `.p12`** (*Přidat soubor…*), heslo bez uložení | výběr certifikátu, stránka dostane jen vybraný | |
| 8 | *Podepsat* | potvrzovací okno s názvem dokumentu, velikostí, SHA-256 a certifikátem; po *Podepsat* podpis vznikne a SDAT ho ověří | |
| 9 | *Uložit data…* v potvrzovacím okně a porovnat SHA-256 | uložený soubor má SHA-256 z okna | |
| 10 | Podepsat znovu, v potvrzení *Zrušit* (nebo Esc) | podpis nevznikne, stránka dostane chybu | |
| 11 | Zdroj `.p12` s **uložením hesla do klíčenky**, obnovit stránku a podepsat znovu | podruhé se heslo nezadává, potvrzovací okno ano | |
| 12 | *Odebrat soubor* u `.p12` | soubor zmizí ze seznamu; `secret-tool lookup application libresdat source <cesta>` nic nevrátí | |
| 13 | Zdroj **karta (PKCS#11)**, podpis | dotaz na PIN, podpis vznikne | |
| 14 | Zdroj **certifikáty Firefoxu (NSS)**, podpis | u profilu s hlavním heslem dotaz s upozorněním, že jde o hlavní heslo; podpis vznikne | |
| 15 | Host z jiného vydání se stejnou verzí protokolu (je-li k dispozici) | spojení funguje | |
| 16 | Host 0.1.11 (nebo starší) s novým rozšířením | stránka dostane chybu „rozšíření a nativní aplikace spolu nespolupracují…“ | |
| 17 | V okénku *Vypnout a obnovit stránku* | SDAT znovu hlásí nepřipravené prostředí, Firefox se hlásí sám za sebe | |
| 18 | Log `~/.local/state/libresdat/diagnostics.log` | oprávnění `-rw-------`, bez obsahu dat, bez údajů z certifikátu | |
| 19 | Odinstalace podle README | `~/.local/share/libresdat`, manifesty, nastavení, log i hesla v klíčence pryč | |

Kroky, které nejde provést (třeba bez karty), označte *nezkoušeno* s důvodem. Vydání se
doporučí k používání, jen když žádný krok neskončil *CHYBA*, nebo je chyba vysvětlená
a přijatá.
