# LibreSDAT

Podepisování vstupních zpráv **SDAT ČNB** ve **Firefoxu na Linuxu**, bez komponent I.CA
a bez Windows.

*English: signs reports for SDAT, the Czech National Bank's reporting portal, in Firefox on
Linux. It replaces the Windows/macOS-only I.CA browser components with an open
implementation of the same protocol.*

> **Stav: experimentální.** Podpis funguje s originální knihovnou I.CA na testovací stránce
> (viz [Vyzkoušení bez SDAT](#vyzkoušení-bez-sdat)) a výstup prochází validací EU DSS.
> **Se skutečným SDAT zatím vyzkoušený není.**

## Jak to funguje

SDAT podepisuje v prohlížeči přes knihovnu I.CA `ICAPKIService.js`. Ta mluví s rozšířením
prohlížeče a to s nativní aplikací I.CA, která existuje jen pro Windows a macOS.
LibreSDAT nahrazuje rozšíření i nativní aplikaci vlastní implementací stejného protokolu:

```
stránka SDAT ──▶ rozšíření LibreSDAT ──▶ nativní host LibreSDAT (Java) ──▶ certifikát
 (knihovna I.CA)     (Firefox)              podpis přes EU DSS              (soubor, karta…)
```

- **`extension/`**: rozšíření pro Firefox. Na stránkách `*.cnb.cz` poskytne rozhraní,
  které knihovna I.CA ve Firefoxu očekává, a předává zprávy nativnímu hostu.
- **`src/`**: nativní host v Javě. Obsluhuje protokol, vybírá certifikát a podepisuje
  ve formátu **XAdES Baseline-B, detached, SHA-256**, který SDAT vyžaduje. Používá
  knihovnu [EU DSS](https://github.com/esig/dss).

## Požadavky

- **Java 17 nebo novější** (za běhu),
- **Maven 3** (jen pro sestavení),
- **Firefox 128 nebo novější**.

Chrome a Edge podporované nejsou: knihovna I.CA v nich hledá rozšíření podle pevného ID
od I.CA.

Na Arch Linuxu: `pacman -S jdk-openjdk maven`. Na Debianu a Ubuntu:
`apt install openjdk-17-jdk maven`.

## Sestavení a instalace

```sh
git clone https://github.com/bambooCZ/libresdat.git
cd libresdat
mvn package        # vytvoří target/libresdat-host.jar
./install.sh       # nainstaluje host pro aktuálního uživatele
```

`install.sh` zkopíruje host do `~/.local/share/libresdat/` a zaregistruje ho ve Firefoxu
(`~/.mozilla/native-messaging-hosts/libresdat.json`). Root není potřeba.

Rozšíření zatím není podepsané, proto se ve Firefoxu načítá jako dočasný doplněk:
`about:debugging` → *Tento Firefox* → *Načíst dočasný doplněk…* →
`extension/manifest.json`. Dočasný doplněk Firefox po restartu odebere.

Rozšíření I.CA pro Firefox nesmí být nainstalované současně s LibreSDAT, protože obě
poskytují stránce stejné rozhraní.

## Certifikáty

Při načítání certifikátů se LibreSDAT zeptá, odkud je vzít:

| Zdroj | Poznámka |
|---|---|
| **Soubor `.p12` / `.pfx`** | Přidáte tlačítkem *Přidat soubor…*. Po prvním úspěšném otevření si ho LibreSDAT zapamatuje. |
| **Čipová karta nebo token** | Všechny moduly PKCS#11 registrované v p11-kit (ProID, OpenSC/PIV, …) se najdou samy. |
| **Certifikáty Firefoxu a Thunderbirdu** | Identity importované v *Nastavení → Certifikáty → Osobní*. Databáze profilu se čte jen pro čtení, prohlížeč tedy může běžet. |
| **Sdílené úložiště NSS** (`~/.pki/nssdb`) | Úložiště, které používají Chrome, Chromium a nástroje NSS. |
| **TPM** | Přes [tpm2-pkcs11](https://github.com/tpm2-software/tpm2-pkcs11), viz níže. |

Profily a úložiště bez platné identity se v nabídce nezobrazují.

**Hesla v klíčence.** Je-li úložiště NSS chráněné heslem, LibreSDAT po úspěšném zadání
nabídne uložení hesla do klíčenky (GNOME Keyring, KWallet, KeePassXC; přes `secret-tool`
z balíčku libsecret). Klíčenka se odemyká přihlášením, takže se pak při podpisu nic
nezadává.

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

Kvůli téhle stránce rozšíření běží i na `localhost` a `127.0.0.1`.

## Ladění

Host zapisuje každé volání do `~/.local/state/libresdat/host.log`. Hesla, obsah
podepisovaných dat ani hodnoty cookies se tam nezapisují, dlouhé hodnoty se zkracují.
Funkce knihovny I.CA, které LibreSDAT ještě neumí, najdete v logu jako
`LibreSDAT zatím neumí funkci …`. Takový záznam prosím pošlete jako issue.

## Co zatím neumí

- podpisy CAdES a PAdES, šifrování, časová razítka,
- jiné prohlížeče než Firefox,
- podepsané rozšíření (zatím jen dočasný doplněk).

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

LibreSDAT není produktem ČNB ani I.CA a nijak s nimi nesouvisí.
