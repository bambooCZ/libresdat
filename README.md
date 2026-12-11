# LibreSDAT

Podepisování vstupních zpráv **SDAT ČNB** ve **Firefoxu na Linuxu**, bez komponent I.CA
a bez Windows.

SDAT podepisuje v prohlížeči přes knihovnu `ICAPKIService.js`, která mluví s rozšířením
a nativní aplikací I.CA (jen Windows/macOS). LibreSDAT nahrazuje obě části vlastní
implementací stejného protokolu:

- **`extension/`** – rozšíření pro Firefox: vloží do stránek `*.cnb.cz` rozhraní, které
  knihovna ve Firefoxu očekává, a předává zprávy nativnímu hostu,
- **`src/`** – nativní host v Javě: protokol, certifikáty z PKCS#12 souborů a karet
  (PKCS#11) a podpis **XAdES Baseline-B, detached, SHA-256** přes knihovnu
  [EU DSS](https://github.com/esig/dss).

Jediná běhová závislost je **Java 17+**.

## Sestavení a instalace

```sh
mvn -q package
./install.sh
```

Pak ve Firefoxu: `about:debugging` → *Tento Firefox* → *Načíst dočasný doplněk* →
`extension/manifest.json`.

## Certifikáty

Při načítání certifikátů se LibreSDAT zeptá, odkud je vzít:

- **soubor `.p12`/`.pfx`**: po prvním úspěšném otevření si cestu zapamatuje,
- **čipová karta**: moduly PKCS#11 registrované v p11-kit se najdou samy,
- **certifikáty Firefoxu a Thunderbirdu**: identity importované do profilu
  (*Nastavení → Certifikáty → Osobní*). Databáze profilu se čte jen pro čtení, takže prohlížeč
  může běžet. Je-li nastavené primární heslo, LibreSDAT se na ně zeptá.

- **TPM** v počítači přes [tpm2-pkcs11](https://github.com/tpm2-software/tpm2-pkcs11):
  klíč se do TPM jednou naimportuje a pak ho nejde vyexportovat. Import ze souboru `.p12`:

  ```sh
  packaging/libresdat-tpm-import cnb.p12
  ```

  Potřebuje `tpm2-pkcs11`, `tpm2-pkcs11-tools` (jen pro import) a členství ve skupině `tss`.
  Zálohu `.p12` uschovejte mimo počítač: výměnu základní desky ani reset TPM klíč nepřežije.

Neregistrované knihovny karet a soubory lze dopsat ručně do
`~/.config/libresdat/libresdat.properties`:

```properties
pkcs12.1=/home/uzivatel/certifikaty/cnb.p12
pkcs11.1=/opt/vyrobce/lib/libkarta.so
```

## Ladění

Host zapisuje každé volání do `~/.local/state/libresdat/host.log` (bez hesel a bez
obsahu dat). Funkce, které ještě neumí, tam najdete jako
`LibreSDAT zatím neumí funkci …`.

## Stav

Experimentální. Implementované funkce pokrývají inicializaci, výběr certifikátu,
nahrání obsahu a XAdES detached podpis. CAdES, PAdES, šifrování a časová razítka zatím ne.
Nemělo by se instalovat současně s rozšířením I.CA pro Firefox (obě vkládají stejné rozhraní).

## Test bez SDAT

Ke zkoušce není potřeba rozpracovaný výkaz:

```sh
test/serve.sh          # http://127.0.0.1:8765/
```

Stránka načte originální knihovnu I.CA (`ICAPKIService.js`, `ICAClientSign.js`) z webu
I.CA a projde stejnou sekvenci jako SDAT: připojení, inicializaci, výběr certifikátu
a `IcsxXadesSignDetached`. Výsledná data a podpis jde stáhnout a ověřit. Nic se
neodesílá. Rozšíření kvůli tomu běží i na `localhost`/`127.0.0.1` (před vydáním zvážit).

## Licence

LibreSDAT je šířen pod licencí [GNU LGPL 2.1](LICENSE). Výsledný JAR obsahuje knihovny
třetích stran: [EU DSS](https://github.com/esig/dss) (LGPL 2.1), Jackson a Apache Commons
(Apache 2.0) a SLF4J (MIT). Zdrojové kódy všech jsou veřejně dostupné a každou z nich lze
nahradit vlastní verzí úpravou `pom.xml` a novým sestavením.
