# LibreSDAT

Podepisování vstupních zpráv **SDAT ČNB** ve **Firefoxu na Linuxu**, bez komponent I.CA
a bez Windows.

*English: signs reports for SDAT, the Czech National Bank's reporting portal, in Firefox on
Linux. It replaces the Windows/macOS-only I.CA browser components with an open
implementation of the same protocol.*

> **Upozornění.** LibreSDAT je nezávislý open-source projekt. Není spojený s Českou národní
> bankou ani s První certifikační autoritou, a.s. (I.CA), nevznikl s jejich spoluprací
> a nemají ho schválený ani podporovaný. Názvy SDAT, ČNB a I.CA jsou v projektu uvedeny
> jen proto, aby bylo jasné, s čím je kompatibilní. LibreSDAT neobsahuje ani nešíří kód
> ČNB ani I.CA; implementuje protokol, který používají jejich veřejně dostupné skripty,
> za účelem interoperability. Na doménách SDAT se rozšíření prohlížeči hlásí jako Chrome
> (viz [Jak to funguje](#jak-to-funguje)), protože SDAT jiné prohlížeče odmítá. Podpis
> má formát, který SDAT vyžaduje (XAdES Baseline-B, detached, SHA-256).
>
> ČNB sama připouští, že podpis lze vytvořit libovolným programem, který dokáže vytvořit
> podpis požadovaných parametrů: viz
> [Vytváření podpisů pro SDAT](https://www.cnb.cz/cs/statistika/sdat/sdat-podpis/),
> kapitola *O programu*.
>
> Software se poskytuje bez jakékoli záruky (viz [Licence](#licence)). Za správné
> a včasné odevzdání výkazů odpovídá vykazující osoba; s problémy LibreSDAT se
> neobracejte na podporu ČNB ani I.CA, ale [založte issue](https://github.com/bambooCZ/libresdat/issues).

## Instalace

Potřebujete **Javu 21 nebo novější**, **Firefox 140 nebo novější** (včetně ESR) a `unzip`;
připojení k internetu instalace nepotřebuje. Pro ukládání hesel do klíčenky se hodí ještě
`secret-tool`:

- Arch: `pacman -S jre-openjdk unzip libsecret`
- Debian 13, Ubuntu 22.04 a novější: `apt install openjdk-21-jre unzip libsecret-tools`
  (Debian 12 Javu 21 nemá)

1. Stáhněte **[libresdat.zip](https://github.com/bambooCZ/libresdat/releases/latest/download/libresdat.zip)**
   (vždy nejnovější verze).
2. Rozbalte a spusťte instalaci:

   ```sh
   unzip libresdat.zip
   cd libresdat
   ./install.sh
   ```

3. Ve Firefoxu přidejte rozšíření: `about:addons` → ⚙ → *Instalovat doplněk ze souboru…*
   → `libresdat/libresdat.xpi` (nebo soubor přetáhněte do okna Firefoxu) a potvrďte.

Firefox z balíčku snap (výchozí v Ubuntu) se při prvním otevření SDAT zeptá *Allow Firefox
to start WebExtension backend?* („LibreSDAT – podepisování vstupních zpráv SDAT ČNB“).
Potvrďte *Allow*; host pak běží mimo sandbox snapu a najde i certifikáty v profilu
`~/snap/firefox/common/.mozilla/firefox`. Povolení jde později změnit v nastavení soukromí.

`install.sh` zkopíruje host do `~/.local/share/libresdat/` a zaregistruje ho ve Firefoxu
(`~/.mozilla/native-messaging-hosts/libresdat.json`). Root není potřeba. Knihovna
[SWT](https://eclipse.dev/eclipse/swt/), na které běží dialogy, je v zipu (skrytý adresář
`.swt/`) pro obě podporované architektury, x86_64 a aarch64 (arm64); `install.sh`
nainstaluje tu, která odpovídá vaší Javě. Po přidání rozšíření můžete rozbalený adresář
smazat. Novou verzi nainstalujete stejně, přepíše tu předchozí.
Číslo verze je v souboru `VERSION` v rozbaleném adresáři; starší verze najdete
v [seznamu release](https://github.com/bambooCZ/libresdat/releases).

Rozšíření I.CA pro Firefox nesmí být nainstalované současně s LibreSDAT, protože obě
poskytují stránce stejné rozhraní.

## Jak to vypadá

Dialogy hostu jsou nativní okna prostředí, ve kterém běžíte (tady Xubuntu s XFCE): výběr
certifikátu a heslo, které se ověří rovnou v dialogu a dá se uložit do klíčenky.

![Výběr certifikátu: soubor .p12, čipová karta a certifikáty Firefoxu](docs/screenshots/vyber-certifikatu.png)
![Dialog s heslem: chybné heslo a zaškrtávátko Uložit do klíčenky](docs/screenshots/heslo.png)

## Stav

**Experimentální.** Na testovacím prostředí SDAT (SDATT) prošel celý postup:
podpis vstupní zprávy ve Firefoxu, odeslání a zpracování ve stavu `DOKONCENO`.
V produkčním SDAT zatím vyzkoušený není. Dokud nebude ověřený delší dobu, nechte si
pro odevzdávání výkazů záložní cestu (utilitu ČNB nebo podporované prostředí).

Dialogy hostu jsou vyzkoušené v GNOME a KDE Plasma (Wayland), v Cinnamonu a XFCE (X11),
s Firefoxem ze snapu v Ubuntu a na aarch64 (Raspberry Pi 4).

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
  i `navigator.*`). Jinde se Firefox chová beze změny a nic se nenastavuje ručně.
- **`src/`**: nativní host v Javě. Obsluhuje protokol, vybírá certifikát a podepisuje
  ve formátu **XAdES Baseline-B, detached, SHA-256**, který SDAT vyžaduje. Používá
  knihovnu [EU DSS](https://github.com/esig/dss). Dialogy (výběr certifikátu, heslo, PIN)
  jsou nativní okna GTK přes [SWT](https://eclipse.dev/eclipse/swt/), na Waylandu běží
  přímo, bez XWaylandu. Výběr souboru jde přes xdg-desktop-portal, takže na KDE se otevře
  dialog KDE.

**Oprávnění rozšíření** a k čemu je potřebuje:

| Oprávnění | Proč |
|---|---|
| `nativeMessaging` | spojení s nativním hostem LibreSDAT |
| `declarativeNetRequest` | hlavička `User-Agent` Chromu na `sdat.cnb.cz` a `sdatt.cnb.cz` |
| přístup k `sdat.cnb.cz`, `sdatt.cnb.cz` | rozhraní pro knihovnu I.CA na stránkách SDAT (ostatní weby ČNB ho nedostanou) |
| přístup k `localhost`, `127.0.0.1` | jen [testovací stránka](#vyzkoušení-bez-sdat) na portu 8765 |

Oprávnění `cookies` rozšíření nemá. Oficiální rozšíření ČNB umí na žádost stránky předat
nativní aplikaci cookies přihlášení; SDAT to při podpisu nepoužívá a LibreSDAT to záměrně
nedělá.

## Požadavky

- **Java 21 nebo novější** (za běhu),
- **GTK 3** (za běhu; je ho potřeba i pro Firefox, takže už v systému je),
- **Maven 3** (jen pro sestavení),
- **Firefox 140 nebo novější** (včetně ESR).

Rozšíření je zatím jen pro Firefox. V Chrome a Edge knihovna I.CA hledá rozšíření podle
pevného ID od I.CA, takže by naše rozšíření nenašla.

Na Arch Linuxu: `pacman -S jdk-openjdk maven`. Na Debianu a Ubuntu:
`apt install openjdk-21-jdk maven`.

## Sestavení ze zdrojů

Release se sestavuje automaticky (`.github/workflows/release.yml`) po každém merge
do `main`, který mění rozšíření nebo host; rozšíření přitom podepíše Mozilla.
Ručně:

```sh
git clone https://github.com/bambooCZ/libresdat.git
cd libresdat
mvn package        # vytvoří target/libresdat-host.jar, SWT zkopíruje do target/swt/
./install.sh
```

Verze SWT je jen v `pom.xml` (`swt.version`). Release přibalí SWT z `target/swt/` do zipu
jako `.swt/`; `install.sh` ho bere odtud, při sestavení ze zdrojů přímo z `target/swt/`.

Kromě Javy je potřeba **Maven 3**. Rozšíření ze zdrojů se načítá jako dočasný doplněk:
`about:debugging` → *Tento Firefox* → *Načíst dočasný doplněk…* →
`extension/manifest.json`. Firefox ho po restartu odebere.

## Certifikáty

Při načítání certifikátů se LibreSDAT zeptá, odkud je vzít:

| Zdroj | Poznámka |
|---|---|
| **Soubor `.p12` / `.pfx`** | Přidáte tlačítkem *Přidat soubor…*. Po prvním úspěšném otevření si ho LibreSDAT zapamatuje; ze seznamu ho odeberete tlačítkem *Odebrat soubor* (soubor na disku zůstane). |
| **Čipová karta nebo token** | Všechny moduly PKCS#11 registrované v p11-kit (ProID, OpenSC/PIV, …) se najdou samy. |
| **Certifikáty Firefoxu a Thunderbirdu** | Identity importované v *Nastavení → Certifikáty → Osobní*. Databáze profilu se čte jen pro čtení, prohlížeč tedy může běžet. |
| **Sdílené úložiště NSS** (`~/.pki/nssdb`) | Úložiště, které používají Chrome, Chromium a nástroje NSS. |
| **TPM** | Přes [tpm2-pkcs11](https://github.com/tpm2-software/tpm2-pkcs11), viz níže. |

Profily a úložiště bez platné identity se v nabídce nezobrazují.

**Hesla v klíčence.** Dialog s heslem k souboru `.p12` nebo k úložišti NSS má zaškrtávátko
*Uložit do klíčenky* (GNOME Keyring, KWallet, KeePassXC; přes `secret-tool` z libsecret).
Uloží se jen heslo, které soubor nebo úložiště skutečně otevřelo. Klíčenka se odemyká
přihlášením, takže se pak při podpisu nic nezadává. Když heslo v klíčence přestane sedět,
dialog to řekne a nové heslo staré nahradí. PIN ke kartě se do klíčenky neukládá: kdokoli
pod vaším účtem by s ním mohl podepisovat bez vás. Bez `secret-tool` se zaškrtávátko
nezobrazí.

Příklad, jak uložit identitu do `~/.pki/nssdb`:

```sh
certutil -W -d sql:$HOME/.pki/nssdb                 # nastavit heslo úložiště
pk12util -i cnb.p12 -d sql:$HOME/.pki/nssdb         # importovat identitu
```

**TPM.** Klíč se do úložiště tpm2-pkcs11 naimportuje jednou a pak ho chrání TPM počítače:

```sh
packaging/libresdat-tpm-import cnb.p12
```

Import potřebuje `tpm2-pkcs11`, `tpm2-pkcs11-tools` a členství ve skupině `tss`. Klíč je
pak vázaný na konkrétní počítač: výměnu základní desky ani reset TPM nepřežije. Zálohu
`.p12` proto uschovejte jinde.

**Ruční nastavení.** Neregistrované knihovny PKCS#11 a soubory lze dopsat do
`~/.config/libresdat/libresdat.properties`:

```properties
pkcs12.1=/home/uzivatel/certifikaty/cnb.p12
pkcs11.1=/opt/vyrobce/lib/libkarta.so
```

## Vyzkoušení bez SDAT

K vyzkoušení není potřeba rozpracovaný výkaz:

```sh
test/serve.sh          # spustí http://127.0.0.1:8765/ (jwebserver z JDK)
```

Stránka načte originální knihovnu I.CA z webu I.CA a projde stejnou cestou jako SDAT:
připojení rozšíření, inicializaci, výběr certifikátu a podpis `IcsxXadesSignDetached`.
Data i podpis pak jde stáhnout a ověřit. Nic se nikam neodesílá.

Kvůli téhle stránce rozšíření běží i na `localhost` a `127.0.0.1`. Rozhraní
k podepisování ale zpřístupní jen na portu 8765; jiné lokální aplikace ho nedostanou.

## Bezpečnost

**Proti čemu LibreSDAT chrání:**

- Rozhraní k podepisování dostane jen SDAT (`sdat.cnb.cz`, `sdatt.cnb.cz`) a testovací
  stránka na `localhost:8765`, ne ostatní weby ČNB, jiné weby ani jiné lokální aplikace.
- Rozšíření nemá oprávnění ke cookies a nic neodesílá mimo počítač. Data jdou jen
  do lokálního hostu, zprávu do SDAT odesílá stránka.
- Certifikát pro podpis vybíráte v dialogu hostu a heslo nebo PIN zadáváte tam, ne na
  stránce (heslo jen tehdy, když ho nemáte uložené v klíčence).
- Hesla a podepisovaná data se nezapisují do logu.
- Rozšíření z [release](https://github.com/bambooCZ/libresdat/releases) je podepsané
  Mozillou a Firefox jeho podpis ověřuje.

**Proti čemu nechrání: škodlivý program spuštěný pod vaším účtem.** Takový program
může všechno, co můžete vy:

- přepsat nainstalovaný host v `~/.local/share/libresdat` nebo podstrčit vlastní manifest
  do `~/.mozilla/native-messaging-hosts`, a pak odchytit heslo, PIN nebo data k podpisu.
  Firefox nemá způsob, jak spuštění změněného hostu odmítnout;
- přečíst soubor `.p12` nebo úložiště NSS a heslo z klíčenky. Klíčenka je po přihlášení
  odemčená pro všechny programy pod vaším účtem, takže klíč ukradne hned, aniž by čekal
  na podpis;
- zachytit stisky kláves v dialozích hostu. V X11 to umí kterýkoli program, na Waylandu
  program ve skupině `input` (čte klávesnici přímo z `/dev/input`).

U klíče v souboru (`.p12`, NSS, TPM přes tpm2-pkcs11 se softwarovým PINem) tak
kompromitace účtu znamená kompromitaci klíče. Nejlepší ochranou je **klíč na čipové
kartě**: z karty ho nikdo nevytáhne a útočník by mohl nanejvýš podepisovat, dokud je
karta ve čtečce a zná PIN. **Čtečka s PIN padem** zabrání i krádeži PINu, protože PIN
pak počítačem vůbec neprochází.

Projekt je experimentální a tato rizika zatím nijak dál neřeší.

## Ladění

Host zapisuje každé volání do `~/.local/state/libresdat/host.log`. Hesla, obsah
podepisovaných dat ani hodnoty cookies se tam nezapisují, dlouhé hodnoty se zkracují.
Funkce knihovny I.CA, které LibreSDAT ještě neumí, najdete v logu jako
`LibreSDAT zatím neumí funkci …`. Takový záznam prosím pošlete jako issue.

## Co zatím neumí

- podpisy CAdES a PAdES, šifrování, časová razítka,
- jiné prohlížeče než Firefox.

## Odinstalace

```sh
rm -r ~/.local/share/libresdat ~/.mozilla/native-messaging-hosts/libresdat.json
rm -r ~/.config/libresdat ~/.local/state/libresdat          # nastavení a log
secret-tool clear application libresdat                       # hesla v klíčence
```

## Licence

LibreSDAT je šířen pod licencí [GNU LGPL 2.1](LICENSE). Výsledný JAR obsahuje knihovny
třetích stran: [EU DSS](https://github.com/esig/dss) (LGPL 2.1), Jackson a Apache Commons
(Apache 2.0) a SLF4J (MIT). Zdrojové kódy všech jsou veřejně dostupné a každou z nich lze
nahradit vlastní verzí úpravou `pom.xml` a novým sestavením.

Dialogy používají [Eclipse SWT](https://eclipse.dev/eclipse/swt/) (EPL 2.0). Release ho
obsahuje beze změny jako samostatné JARy v adresáři `.swt/` (nejsou součástí výsledného JARu,
spouštěč je přidá do classpath zvlášť). Licenční podmínky SWT a jeho součástí jsou v souboru
`about.html` uvnitř každého z nich; zdrojové kódy jsou na
[GitHubu Eclipse](https://github.com/eclipse-platform/eclipse.platform.swt) a SWT jde nahradit
jinou verzí změnou `swt.version` v `pom.xml`.

LibreSDAT není produktem ČNB ani I.CA a nijak s nimi nesouvisí.
