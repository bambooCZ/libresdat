# LibreSDAT: technické podrobnosti

Pro správce a vývojáře. Instalace a běžné použití jsou v [README](../README.md).

## Jak to funguje

SDAT podepisuje v prohlížeči přes knihovnu I.CA `ICAPKIService.js`. Ta mluví s rozšířením
prohlížeče a to s nativní aplikací I.CA, která existuje jen pro Windows a macOS.
LibreSDAT nahrazuje rozšíření i nativní aplikaci vlastní implementací stejného protokolu:

```
stránka SDAT ──▶ rozšíření LibreSDAT ──▶ nativní host LibreSDAT (Java) ──▶ certifikát
 (knihovna I.CA)     (Firefox)              podpis přes EU DSS              (soubor, karta…)
```

- **`extension/`**: rozšíření pro Firefox. Na `sdat.cnb.cz` a `sdatt.cnb.cz` poskytne rozhraní,
  které knihovna I.CA očekává (ve variantě pro Firefox i pro Chrome), a předává zprávy
  nativnímu hostu. SDAT pouští k podpisu jen Chrome a Edge, proto se rozšíření na
  `sdat.cnb.cz` a `sdatt.cnb.cz` hlásí jako Chrome na Windows (hlavička `User-Agent`
  i `navigator.*`). Obojí jen po výslovném zapnutí na stránce rozšíření, viz
  [Nakládání s daty](#nakládání-s-daty). Jinde se Firefox chová beze změny.
- **`src/`**: nativní host v Javě. Obsluhuje protokol, vybírá certifikát a podepisuje
  ve formátu **XAdES Baseline-B, detached, SHA-256**, který SDAT vyžaduje. Používá
  knihovnu [EU DSS](https://github.com/esig/dss). Dialogy jsou nativní okna GTK 3 přes
  [SWT](https://eclipse.dev/eclipse/swt/), na Waylandu běží přímo, bez XWaylandu. Výběr
  souboru jde přes xdg-desktop-portal, takže na KDE se otevře dialog KDE.

Dialogy jsou vyzkoušené v GNOME a KDE Plasma (Wayland), v Cinnamonu a XFCE (X11),
s Firefoxem ze snapu v Ubuntu a na aarch64 (Raspberry Pi 4).

**Oprávnění rozšíření:**

| Oprávnění | Proč |
|---|---|
| `nativeMessaging` | spojení s nativním hostem LibreSDAT |
| `declarativeNetRequest` | hlavička `User-Agent` Chromu na `sdat.cnb.cz` a `sdatt.cnb.cz` (jen po zapnutí) |
| `scripting` | po zapnutí zaregistrovat rozhraní pro knihovnu I.CA na stránkách SDAT, po vypnutí ho odebrat |
| `storage` | zapamatovat si, zda je podpora SDAT zapnutá |
| `notifications` | upozornit při otevření SDAT, že je podpora vypnutá |
| přístup k `sdat.cnb.cz`, `sdatt.cnb.cz` | rozhraní pro knihovnu I.CA na stránkách SDAT (ostatní weby ČNB ho nedostanou) |

Přístup k `localhost` má jen [vývojové sestavení](#vyzkoušení-bez-sdat), vydání ne.

Oprávnění `cookies` rozšíření nemá. Oficiální rozšíření ČNB umí na žádost stránky předat
nativní aplikaci cookies přihlášení; SDAT to při podpisu nepoužívá a LibreSDAT to záměrně
nedělá.

Rozšíření je jen pro Firefox. V Chrome a Edge knihovna I.CA hledá rozšíření podle
pevného ID od I.CA, takže by naše rozšíření nenašla.

## Instalace

`install.sh` zkopíruje host do `~/.local/share/libresdat/` a zaregistruje ho ve Firefoxu
(`~/.mozilla/native-messaging-hosts/rocks.mrvik.libresdat.json`). Root ani internet nepotřebuje.
Manifest verze 0.1.8 a starších (`libresdat.json`) smaže, takže staré rozšíření se
k novému hostu nepřipojí. Rozšíření a host si v úvodní zprávě sdělí **verzi protokolu**
(`LIBRESDAT_PROTOCOL` v `extension/policy.js`, `Version.PROTOCOL` v hostu) a spolupracují,
jen když je stejná, i když jsou z různých vydání. Jinak rozšíření podpis odmítne a požádá
o novou instalaci obou částí. Verze protokolu se zvyšuje při každé změně zpráv mezi
rozšířením a hostem a také při bezpečnostní opravě, která se má vynutit i druhé straně
(starší rozšíření nebo host pak spolupráci odmítne); vydání 0.1.11 a starší verzi protokolu nemají, takže s novějšími
nespolupracují. Doporučený postup zůstává instalovat obě části z jednoho zipu.
Knihovna SWT je v zipu ve skrytém adresáři `.swt/` pro x86_64 a aarch64 (arm64);
`install.sh` nainstaluje tu, která odpovídá architektuře Javy. Nativní knihovny SWT si host
rozbalí sám při prvním dialogu do `~/.local/share/libresdat/swt-lib/`. Rozbalený adresář jde
po instalaci smazat.

`install.sh` potřebuje jen POSIX `sh`, coreutils, `sed` a Javu 21 nebo novější (starší Javu
odmítne se srozumitelnou hláškou). Instaluje nejdřív do dočasného adresáře vedle cílového
a stávající instalaci nahradí až po úspěchu; když selže nebo se přeruší, stávající instalace
zůstane. Adresář instalace je přístupný jen vlastníkovi (0700). Respektuje `XDG_DATA_HOME`. Verze je v souboru `VERSION`, starší verze jsou
v [seznamu release](https://github.com/bambooCZ/libresdat/releases).

Firefox ze snapu (Ubuntu) spouští host přes xdg-desktop-portal, odtud dotaz *Allow*.
Host pak běží mimo sandbox snapu a najde i profil `~/snap/firefox/common/.mozilla/firefox`.
Povolení jde později změnit v nastavení soukromí.

Rozšíření I.CA pro Firefox nesmí být nainstalované současně s LibreSDAT, protože obě
poskytují stránce stejné rozhraní.

## Sestavení ze zdrojů

Potřebujete **JDK 21** a **Maven 3** (Arch: `pacman -S jdk-openjdk maven`, Debian
a Ubuntu: `apt install openjdk-21-jdk maven`).

```sh
git clone https://github.com/bambooCZ/libresdat.git
cd libresdat
mvn package        # vytvoří target/libresdat-host.jar, SWT zkopíruje do target/swt/
./install.sh
```

Rozšíření ze zdrojů se načítá jako dočasný doplněk ve vývojové variantě:

```sh
tools/dev-extension.sh    # target/extension-dev/: ID libresdat-dev@mrvik.rocks, host rocks.mrvik.libresdat.dev
./install.sh --dev        # navíc manifest hostu pro vývojové rozšíření
```

`about:debugging` → *Tento Firefox* → *Načíst dočasný doplněk…* →
`target/extension-dev/manifest.json`. Firefox ho po restartu odebere. Vývojová varianta
navíc přijímá testovací stránku na `localhost:8765`. Distribuční XPI ji neobsahuje, což
kontroluje CI (`tools/check-xpi.sh`).

### Testy a kontroly

```sh
mvn verify         # testy hostu a sestavení
npm ci --ignore-scripts && npm run lint    # kontrola rozšíření (web-ext, Node 26)

# install.sh v čistých kontejnerech (Docker), jen s Javou 21 JRE
tools/package.sh 0.0.0 - target/dist
tools/install-test-docker.sh archlinux:base
tools/install-test-docker.sh debian:stable-slim
```

Testy si zkušební klíče a certifikáty vytvářejí samy. Běží s domovem a adresáři XDG
v `target/test-home`, takže nečtou skutečnou konfiguraci, certifikáty ani profily
Firefoxu a nepíšou do skutečného logu. Totéž spouští CI (`.github/workflows/ci.yml`)
u každého pull requestu do `main`.

### Release

Release se spouští ručně (*Actions → Release → Run workflow*, jen z `main`, jen
maintainer nebo admin), `.github/workflows/release.yml`. Má oddělené kroky s nejmenšími
oprávněními:

1. **Sestavení** (bez tajemství, jen čtení repozitáře): host s testy, nepodepsané XPI,
   kontrola XPI a licencí. `npm ci` z `package-lock.json`, pluginy Mavenu s pevnými
   verzemi (hlídá `maven-enforcer-plugin`).
2. **Podpis** (environment `amo` se schválením, jediný krok s tajemstvími AMO): podepíše
   na AMO přesně prověřené nepodepsané XPI.
3. **Vydání** (bez tajemství AMO): `tools/compare-xpi.sh` ověří, že se podepsané XPI od
   prověřeného liší jen podpisem Mozilly; pak ZIP, kontrola licencí, SBOM, `SHA256SUMS`,
   atestace původu a GitHub Release. Ve výchozím stavu (volba *draft*) jako neveřejný
   koncept, který se po kontrole zveřejní na GitHubu (*Publish release*).

Verze SWT je jen v `pom.xml` (`swt.version`); release přibalí SWT z `target/swt/` jako
`.swt/`.

**SBOM.** Ke každému vydání je přiložený `libresdat-sbom.json` (CycloneDX): seznam všech
knihoven, které vydání šíří, včetně těch uvnitř `libresdat-host.jar` a SWT, s verzemi,
otisky a licencemi. Vzniká při sestavení (`cyclonedx-maven-plugin`, `target/libresdat-sbom.json`);
podle něj se dá zjistit, zda se vydání týká chyba v některé knihovně. Knihovny, které autor
jiné knihovny zabalil přímo do jejího JARu (Woodstox: MSV, ISO RELAX, RELAX NG Datatype;
Jackson: FastDoubleParser), Maven nevidí; doplní je `tools/sbom-nested.sh` jako komponenty
vnořené pod daný JAR, podle `META-INF/maven/…/pom.properties` a podle `maven-shade-plugin`
v `pom.xml`, který autor do JARu přibalil. CI i release ověří (`--check`), že v SBOM jsou
všechny takto nalezené. Knihovnu zabalenou úplně beze stopy tímto najít nejde.

**Ověření staženého ZIPu:**

```sh
sha256sum -c SHA256SUMS                                   # otisk z vydání
gh attestation verify libresdat.zip --repo bambooCZ/libresdat   # ZIP vznikl v tomto repozitáři
```

## Certifikáty

| Zdroj | Poznámka |
|---|---|
| **Soubor `.p12` / `.pfx`** | Přidává se tlačítkem *Přidat soubor…*, pamatuje se po prvním úspěšném otevření. |
| **Čipová karta nebo token** | Všechny moduly PKCS#11 registrované v p11-kit (ProID, OpenSC/PIV, …). |
| **Certifikáty Firefoxu a Thunderbirdu** | Identity z *Nastavení → Certifikáty → Osobní*. Databáze profilu se čte jen pro čtení, prohlížeč může běžet. |
| **Sdílené úložiště NSS** (`~/.pki/nssdb`) | Úložiště, které používají Chrome, Chromium a nástroje NSS. |
| **TPM** | Přes [tpm2-pkcs11](https://github.com/tpm2-software/tpm2-pkcs11), viz níže. |

Profily a úložiště bez platné identity se v nabídce nezobrazují.

**Podporované klíče a certifikáty.** Klíče RSA a EC (ECDSA), podpis SHA-256 ve formátu
XAdES-BES s odděleným podpisem, jak ho SDAT žádá. Jiné typy klíčů host nenabídne.
Certifikát musí být v okamžiku podpisu časově platný a jeho použití klíče musí dovolovat
podpis (`digitalSignature` nebo `nonRepudiation`), jinak host podpis odmítne. Co host
o certifikátu dál ověřuje a co ne, popisuje oddíl [Bezpečnost](#bezpečnost).

**Podporované prostředí.** Linux na x86_64 nebo aarch64, Firefox 140 nebo novější, Java 21
nebo novější, GTK 3 (dialogy hostu), p11-kit pro karty a tokeny a volitelně `secret-tool`
pro klíčenku. Vyzkoušeno na Arch Linuxu ve Firefoxu 152, 162 a 140 ESR. Windows ani macOS
podporované nejsou, tam je k dispozici řešení I.CA.

**Pravidla výkazu jsou věcí vykazující osoby.** Zda konkrétní výkaz vyžaduje kvalifikovaný
podpis, elektronickou pečeť nebo certifikát registrovaný v SDAT, určuje metodika výkazu
a nastavení účtu v SDAT. LibreSDAT tato pravidla nezná a neověřuje: podepíše certifikátem,
který vyberete. Ověřit, že vybraný certifikát pravidlům odpovídá, musí vykazující osoba;
podpis po odeslání ověřuje SDAT.

**Hesla v klíčence.** Ukládají se přes `secret-tool` z libsecret (GNOME Keyring, KWallet,
KeePassXC), jen pro `.p12` a NSS, a jen heslo, které zdroj skutečně otevřelo. Když heslo
v klíčence přestane sedět, dialog to řekne a nové heslo staré nahradí. Bez `secret-tool`
se zaškrtávátko nezobrazí. Každé volání `secret-tool` má limit 30 s, zaseknutá klíčenka
host nezablokuje; smazání i jeho ověření mají jeden společný limit. *Odebrat soubor* heslo
z klíčenky smaže a ověří přímo u služby Secret Service (`gdbus` z GLib), že tam už není.
Když heslo zůstalo, nebo když to ověřit nejde, dialog to řekne i s příkazem pro ruční smazání.
Bez `secret-tool` se nemaže, ale ověří se i tak: heslo uložené dřív se ohlásí. Stejně
postupuje `install.sh --uninstall`.

**Heslo k úložišti NSS** (certifikáty Firefoxu, Thunderbirdu, `~/.pki/nssdb`) je hlavní
heslo celého úložiště; u profilu prohlížeče chrání i uložená hesla webů. Kdo ho uloží
do klíčenky, zpřístupní ho každému programu, který klíčenku odemkne. Dialog na to upozorní.

**Konfigurace** (`~/.config/libresdat/`) je čitelná jen pro vlastníka (0600 v adresáři
0700). Zapisuje se pod zámkem a atomicky, takže dva současně běžící hosty (dvě karty SDAT)
si změny nepřepíšou.

**Sdílené úložiště NSS:**

```sh
certutil -W -d sql:$HOME/.pki/nssdb                 # nastavit heslo úložiště
pk12util -i cnb.p12 -d sql:$HOME/.pki/nssdb         # importovat identitu
```

**TPM.** Token [tpm2-pkcs11](https://github.com/tpm2-software/tpm2-pkcs11) registrovaný
v p11-kit použije LibreSDAT jako kteroukoli kartu. Klíč do něj importujte nástroji
tpm2-pkcs11 (`tpm2_ptool`, balíček `tpm2-pkcs11-tools`, členství ve skupině `tss`);
pomocný skript pro import LibreSDAT nedodává. Klíč je pak vázaný na konkrétní počítač:
výměnu základní desky ani reset TPM nepřežije. Zálohu `.p12` proto uschovejte jinde.

**Ruční nastavení** v `~/.config/libresdat/libresdat.properties`:

```properties
pkcs12.1=/home/uzivatel/certifikaty/cnb.p12
pkcs11.1=/opt/vyrobce/lib/libkarta.so
```

## Vyzkoušení bez SDAT

```sh
test/serve.sh          # spustí http://127.0.0.1:8765/ (jwebserver z JDK)
```

Stránka projde stejnou cestou jako SDAT: připojení rozšíření, inicializaci, výběr
certifikátu, podpis `IcsxXadesSignDetached` a jeho ověření. Zprávy protokolu posílá
vlastní malý klient v `test/index.html`, ne knihovna I.CA, a z internetu nic nenačítá
(hlídá to i Content-Security-Policy stránky). Data jdou jen do místního hostu; podpis
a data pak jde stáhnout. Rozhraní k podepisování zpřístupní jen
[vývojové rozšíření](#sestavení-ze-zdrojů), a to jen na portu 8765. Používejte umělá
data a zkušební certifikát.

Před zveřejněním vydání se celý průchod se skutečnými zdroji certifikátů projde ručně podle
[regresního testu](regrese.md).

## Bezpečnost

**Proti čemu LibreSDAT chrání:**

- Rozhraní k podepisování dostane jen hlavní rámec SDAT na HTTPS (`https://sdat.cnb.cz`,
  `https://sdatt.cnb.cz`), ne ostatní weby ČNB ani jiné weby. Původ stránky určuje
  rozšíření z údajů Firefoxu o odesílateli, ne stránka, a host ho kontroluje znovu.
  Hostu jdou jen operace, které obsluhuje.
- Rozšíření nemá oprávnění ke cookies a nic neodesílá mimo počítač. Data jdou jen
  do lokálního hostu, zprávu do SDAT odesílá stránka.
- Certifikát se vybírá a heslo nebo PIN zadává v dialogu hostu, ne na stránce. Stránka
  dostane jen certifikát, který uživatel vybral. Bez dotazu jen tehdy, když má zdroj jedinou
  identitu; zúží-li výběr na jeden certifikát filtr stránky, host se zeptá. Po neúspěšném
  nastavení podepisujícího certifikátu se nepodepisuje ani dříve nastaveným.
- Každý podpis potvrzuje uživatel v dialogu hostu: původ stránky, prostředí (TEST nebo
  PRODUKCE), subjekt, vydavatel a otisk certifikátu, název dokumentu ze stránky, velikost
  a SHA-256 dat. *Uložit přesná data…* uloží přesně bajty, které se podepíší. Výchozí volba
  je Zrušit, souhlas platí pro jeden podpis a nepamatuje se. Host neověřuje, co data
  znamenají; to může jen uživatel porovnáním s podklady.
- `IcsxFinalizeLibrary`, konec spojení a 10 minut nečinnosti zavřou karty a soubory
  a zapomenou výběr a data stránky.
- Hesla a podepisovaná data se nezapisují do logu.
- Rozšíření z release je podepsané Mozillou a Firefox jeho podpis ověřuje.

**Co stránka od LibreSDAT dostane:** certifikát, který uživatel vybral (PEM), a údaje
z něj, na které se zeptá (jméno, DN subjektu a vydavatele, sériové číslo, platnost,
otisk SHA-1, příznaky kvalifikace podle QCStatements); hotový podpis (XAdES v base64)
a výsledek jeho ověření; verzi rozšíření a hostu, „Linux“ jako operační systém a u chyb
číselný kód s pevným textem. Nic dalšího z počítače: žádné cesty, jména souborů, texty
výjimek, jiné certifikáty ani hesla.

**Co host o certifikátu ověřuje a co ne:**

- Při každém podpisu ověří časovou platnost certifikátu a to, že použití klíče dovoluje
  podpis, bez ohledu na to, co stránka žádá. Jinak podpis odmítne (kód 9010).
- Údaje `QUALIFIED` a `QUALIFIED_ON_QSCD` i příznaky stránky „jen kvalifikované“
  vyhodnocuje **jen podle rozšíření QCStatements v certifikátu** (ETSI EN 319 412-5):
  kvalifikovaný = QcCompliance, v kvalifikovaném zařízení = QcCompliance a QcSSCD.
  Poškozené nebo jiné QCStatements znamenají „ne“.
- `CHECK_SHA256_SUPPORT` je 1 pro klíče RSA a EC, se kterými host podpis SHA-256 umí.
- Požadavek stránky, který host neumí splnit (dvojice certifikátů I.CA, neznámý příznak),
  odmítne (kód 9002), místo aby ho ignoroval.
- **Neověřuje** důvěryhodnost vydavatele, odvolání certifikátu (CRL, OCSP), aktuální
  kvalifikovaný status podle důvěryhodného seznamu EU ani registraci certifikátu v SDAT.
  To ověřuje SDAT a za pravidla konkrétního výkazu odpovídá vykazující osoba.

**Ověření podpisu** (`IcsxXadesVerifyHashDetached`, SDAT ho volá hned po podpisu) je kontrola
integrity, ne důvěry: podpis musí matematicky sedět a pokrývat právě dodaná data. V dokumentu
musí být právě jeden podpis s právě jedním `SignedInfo`, právě jednou referencí na oddělená
data a právě jednou referencí na `SignedProperties` tohoto podpisu; XML se čte bez DOCTYPE
a nic se při tom nestahuje. Profil podpisu se nevyžaduje.

Stránka dostává ke kódům chyb jen pevné texty (`IcsxGetErrorMessage`), žádné texty výjimek
ani cesty; podrobnosti jsou jen v místním logu. `GetOsVersion` vrací jen „Linux“.

**Proti čemu nechrání: škodlivý program spuštěný pod vaším účtem.** Takový program
může všechno, co můžete vy:

- přepsat host v `~/.local/share/libresdat` nebo podstrčit vlastní manifest
  do `~/.mozilla/native-messaging-hosts`, a pak odchytit heslo, PIN nebo data k podpisu.
  Firefox nemá způsob, jak spuštění změněného hostu odmítnout;
- přečíst soubor `.p12` nebo úložiště NSS a heslo z klíčenky. Klíčenka je po přihlášení
  odemčená pro všechny programy pod vaším účtem;
- zachytit stisky kláves v dialozích hostu. V X11 to umí kterýkoli program, na Waylandu
  program ve skupině `input` (čte klávesnici přímo z `/dev/input`);
- spustit host přímo, bez prohlížeče, a vydávat se za rozšíření. Původ stránky host
  kontroluje jen proti tomu, co mu rozšíření sdělí. Potvrzení podpisu v dialogu hostu se
  ukáže i tehdy.

U klíče v souboru (`.p12`, NSS) tak kompromitace účtu znamená kompromitaci klíče.
Klíč na čipové kartě nikdo nevytáhne, útočník by mohl nanejvýš podepisovat, dokud je
karta ve čtečce a zná PIN. Čtečka s PIN padem zabrání i krádeži PINu. Klíč v TPM
(tpm2-pkcs11) z počítače také odnést nejde, ale s odchyceným PINem jím útočník podepíše
kdykoli, dokud má přístup k počítači; karta aspoň musí být ve čtečce. Původní `.p12`,
ze kterého se klíč do TPM importoval, je pořád soubor a patří mimo počítač.

**Tato rizika nejsou specifická pro LibreSDAT.** Oficiální komponenty I.CA mají stejnou
stavbu: rozšíření prohlížeče a nativní aplikaci spuštěnou pod vaším účtem. Stránka SDAT
navíc nemá jak ověřit, která implementace rozhraní I.CA jí odpovídá, a právě díky tomu
může LibreSDAT vůbec fungovat. SDAT kontroluje až hotový podpis a registrovaný
certifikát, ne program, který podpis vytvořil.

Jedno riziko přidává LibreSDAT sám: **uložení hesla do klíčenky**. Je volitelné, ve
výchozím stavu vypnuté, a týká se jen `.p12` a NSS. S uloženým heslem si škodlivý program
vezme klíč hned, bez něj musí počkat, až heslo zadáte do dialogu.

Pro srovnání: **úložiště certifikátů ve Windows** se ve výchozím stavu chová stejně jako
zaškrtnuté *Uložit do klíčenky*. Soukromý klíč chrání DPAPI klíčem odvozeným
z přihlášení, takže každý program pod vaším účtem jím podepisuje bez dotazu. Příznak
„klíč nelze exportovat“ hlídá jen exportní funkce Windows; soubor s klíčem si program
pod vaším účtem rozšifruje přes DPAPI sám, bez práv správce. Dotaz při každém použití
přidá jen volba *Silná ochrana soukromého klíče* při importu, která je ve výchozím
stavu vypnutá.

Máte-li v počítači TPM, je lepší než ukládat heslo **přesunout do TPM samotný klíč**
(viz [TPM](#certifikáty)). Klíč pak z počítače nejde zkopírovat, škodlivý program by
s ním mohl nanejvýš podepisovat přímo na tomto počítači.

## Nakládání s daty

**Zapnutí podpory SDAT.** Po instalaci je rozšíření nečinné: nemění hlavičky ani
`navigator.*` a stránky nedostanou podpisové rozhraní. Při instalaci se otevře stránka
`welcome.html`, která vysvětlí změnu identifikace prohlížeče a nabídne *Zapnout*. Teprve
pak rozšíření zaregistruje content script pro SDAT a pravidlo pro hlavičku `User-Agent`.
Pravidlo je trvalé (dynamické pravidlo `declarativeNetRequest`), takže platí hned od startu
prohlížeče, i pro obnovenou kartu SDAT. Verzi Chromu v identifikaci odvozuje rozšíření
z data (Chrome vychází každé 2 týdny), záměrně asi o 2 verze pozadu, bez síťového dotazu; při každém startu ji obnoví.
*Vypnout* obojí odebere a ukončí otevřená spojení se stránkami. Zapnutí či vypnutí během
přihlášení v SDAT mění identifikaci prohlížeče uprostřed relace a SDAT pak první načtení
odmítne chybou 403 a relaci zruší. Okénko u tlačítka proto po přepnutí kartu SDAT
obnoví dvakrát; uživatel se pak přihlásí znovu. Tlačítko LibreSDAT v liště
otevře okénko se zapnutím a vypnutím. Na kartách SDAT při vypnuté podpoře ukazuje odznak
„!“ a jednou za spuštění prohlížeče okénko otevře samo; kde to Firefox nedovolí
(okno bez fokusu), místo něj systémové oznámení. Toto zapnutí je oddělené
od souhlasu s daty (Firefox ho vyžaduje při instalaci) i od potvrzení každého podpisu
(dialog hostu).

**Deklarace dat pro Firefox** (`data_collection_permissions`, povinné, Firefox je ukáže
při instalaci):

| Kategorie | Proč |
|---|---|
| `websiteContent` | vstupní zpráva a název dokumentu ze stránky SDAT jdou do místního hostu |
| `personallyIdentifyingInfo` | host vrací stránce certifikát se jménem (často i e-mailem) podepisujícího |
| `financialAndPaymentInfo` | vstupní zpráva obsahuje data výkazu, ne jen otisky |

Nic z toho nejde mimo počítač jinak než přes stránku SDAT, kterou uživatel sám používá.
Rozšíření ani host nic neposílají správci projektu.

Verze 0.1.8 a starší deklarovaly `none` a podporu SDAT měly zapnutou hned. Nové vydání
je jiný doplněk (jiné ID), takže je nenahradí: 0.1.8 zůstane, dokud ji uživatel
v `about:addons` neodebere, a s novým hostem se nespojí.

Rozšíření předává mezi stránkou a nativním hostem na stejném počítači požadavky
knihovny I.CA. Zahrnují obsah zprávy k podpisu, údaje jako název dokumentu a veřejné
certifikáty, které mohou obsahovat jméno a další identifikační údaje. Host zpracovává
výkaz a podpis v paměti. Veřejný certifikát a hotový podpis vrací volající stránce,
která odpovídá za odeslání do SDAT. Rozšíření ani host neposílají telemetrii
a LibreSDAT nepředává data správci projektu.

Heslo či PIN se zadává v místním dialogu, mimo prohlížeč. V nastavení LibreSDAT
se uchovávají cesty k přidaným souborům s certifikáty. Na výslovnou volbu uživatele
se heslo k souboru nebo NSS uloží do systémové klíčenky. PIN se do klíčenky neukládá.
Místní testovací stránka nic nenačítá z internetu; pro testování používejte umělá data
a zkušební certifikát.

## Ladění

Host zapisuje stručnou diagnostiku do `~/.local/state/libresdat/diagnostics.log`
(případně pod `$XDG_STATE_HOME/libresdat/`) a stejné řádky i na stderr, takže je vidí
i konzole prohlížeče (`Ctrl+Shift+J`). Zapisuje názvy funkcí a direktiv,
návratové kódy, kategorie chyb a velikosti dat. U chyb navíc místo v kódu, kde vznikla
(třídy výjimek a zásobník volání, bez jejich zpráv). Názvy ze stránky se zapisují
jen ze slovníku funkcí, které host zná, jinak jen délka názvu. Nepoužívají se hodnoty parametrů ani
texty výjimek. Log je čitelný jen pro vlastníka (soubor 0600 v adresáři 0700); nad 1 MB
se přesune na `diagnostics.log.1`, takže zabírá nejvýš asi 2 MB. Návratový kód `9002` označuje dosud nepodporovanou funkci.
K hlášení přiložte řádek se spuštěním LibreSDAT a řádky okolo chyby. Hlášení zranitelností patří do
[soukromého formuláře](../SECURITY.md).

## Licence

LibreSDAT je šířen pod licencí [0BSD](../LICENSE). Licence, copyrighty a NOTICE všech
knihoven jsou v `libresdat-host.jar` v adresáři `META-INF/third-party/<groupId>:<artifactId>/<verze>/`.
Berou se z [`licences/`](../licences) v repozitáři: ke každé závislosti musí existovat
`licences/<groupId>:<artifactId>/<verze>.tar.gz` (smí být prázdný), jinak build skončí chybou.

Kompletní zdrojové kódy knihoven, u kterých to licence vyžaduje (DSS, SWT), jsou
v `licences/<groupId>:<artifactId>/source/<verze>.tar.gz`, tedy v archivu zdrojových kódů
každé revize LibreSDAT. Soubor `SOURCE` vedle jejich licence v JARu odkazuje na archiv
přesně té revize (commitu), ze které se sestavovalo, a na cestu k taru. Výrazná
upozornění, která LGPL 2.1 vyžaduje u každé kopie (DSS a části SWT), jsou v kořeni instalačního
ZIPu jako `VYRAZNE_UPOZORNENI_*.html`, spolu s přehledem `LICENCE.md`. `install.sh` je
zkopíruje do `~/.local/share/libresdat/licence/`.

Že se obsah tarů dostal do výsledného JARu a ZIPu beze změny, hlídá v CI
`tools/licence-check.sh`; `tools/licence-check-test.sh` ověřuje, že kontrola chyby opravdu
odhalí. Podrobnosti jsou v [licences/README.md](../licences/README.md).
