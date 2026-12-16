# LibreSDAT

Podepisování vstupních zpráv (výkazů) pro **SDAT ČNB** ve **Firefoxu na Linuxu**, bez
komponent I.CA a bez Windows.

*English: signs reports for SDAT, the Czech National Bank's reporting portal, in Firefox on
Linux. It replaces the Windows/macOS-only I.CA browser components with an open
implementation of the same protocol.*

![Výběr certifikátu: soubor .p12, čipová karta a certifikáty Firefoxu](docs/screenshots/vyber-certifikatu.png)
![Dialog s heslem: chybné heslo a zaškrtávátko Uložit do klíčenky](docs/screenshots/heslo.png)

> **Upozornění.** LibreSDAT je nezávislý open-source projekt. Není spojený s ČNB ani
> s První certifikační autoritou, a.s. (I.CA) a nemají ho schválený ani podporovaný.
> Neobsahuje jejich kód, jen implementuje protokol jejich veřejně dostupných skriptů,
> aby s nimi spolupracoval. Na stránkách SDAT se Firefox hlásí jako Chrome, protože SDAT
> jiné prohlížeče odmítá. ČNB sama připouští, že podpis lze vytvořit libovolným programem
> ([Vytváření podpisů pro SDAT](https://www.cnb.cz/cs/statistika/sdat/sdat-podpis/),
> kapitola *O programu*).
>
> Software je **experimentální** a poskytuje se bez jakékoli záruky. Na testovacím SDAT
> prošel celý postup až po zpracování zprávy, v produkčním SDAT zatím vyzkoušený není:
> nechte si proto záložní cestu k odevzdání. Za výkazy odpovídáte vy. S problémy
> se neobracejte na ČNB ani I.CA, ale [založte issue](https://github.com/bambooCZ/libresdat/issues).

## Instalace

Potřebujete **Javu 21** nebo novější, **Firefox 140** nebo novější a `unzip`.
Pro ukládání hesel do klíčenky ještě `secret-tool`:

- Arch: `sudo pacman -S jre-openjdk unzip libsecret`
- Debian 13, Ubuntu 22.04 a novější: `sudo apt install openjdk-21-jre unzip libsecret-tools`

Pak:

1. Stáhněte **[libresdat.zip](https://github.com/bambooCZ/libresdat/releases/latest/download/libresdat.zip)**.
2. Rozbalte ho a spusťte instalaci:

   ```sh
   unzip libresdat.zip
   cd libresdat
   ./install.sh
   ```

3. Ve Firefoxu otevřete `about:addons` → ⚙ → *Instalovat doplněk ze souboru…*
   a vyberte `libresdat.xpi` z rozbaleného adresáře.

V Ubuntu se Firefox při prvním otevření SDAT zeptá *Allow Firefox to start WebExtension
backend?*. Potvrďte *Allow*.

Rozšíření I.CA pro Firefox, pokud ho máte, odinstalujte. Novou verzi LibreSDAT
nainstalujete stejným postupem, vždy obě části (`install.sh` i `libresdat.xpi`) z jednoho
zipu. LibreSDAT 0.1.8 a starší v `about:addons` odinstalujte, nové vydání ho nenahradí.

## Certifikáty

Při podpisu se LibreSDAT zeptá, který certifikát použít. Sám najde:

- **čipové karty a tokeny** (ProID, OpenSC…),
- **certifikáty importované ve Firefoxu nebo Thunderbirdu**,
- **soubory `.p12` / `.pfx`**: přidáte je tlačítkem *Přidat soubor…* a LibreSDAT si je
  zapamatuje. Tlačítko *Odebrat soubor* je ze seznamu zase odebere, soubor na disku zůstane.

Heslo k souboru nebo k certifikátům Firefoxu jde uložit do klíčenky zaškrtnutím
*Uložit do klíčenky*. PIN ke kartě se neukládá nikdy.

Další zdroje (TPM, sdílené úložiště NSS, ruční nastavení) popisují
[technické podrobnosti](https://github.com/bambooCZ/libresdat/blob/main/docs/podrobnosti.md#certifikáty).

## Bezpečnost

- Podepisovat jde jen na stránkách SDAT. Jiné weby se k vašemu certifikátu nedostanou.
- Heslo nebo PIN zadáváte vždy v okně LibreSDAT, nikdy přímo na webové stránce.
- LibreSDAT podepíše výkaz na vašem počítači. Odesíláte ho přímo v SDAT.
- **Před virem nebo jiným škodlivým programem ve vašem počítači vás LibreSDAT neochrání.**
  Takový program může ukrást váš certifikát i heslo. Totéž platí i pro oficiální
  software I.CA.
- Nejbezpečnější je certifikát na **čipové kartě**: z karty ho nikdo zkopírovat nemůže.
  Ještě lepší je čtečka s vlastní klávesnicí na PIN, protože PIN pak počítačem vůbec
  neprochází.
- Volba **Uložit do klíčenky** je pohodlná, ale méně bezpečná: škodlivý program si pak
  heslo vezme sám a nemusí čekat, až ho napíšete. Pokud si nejste jistí, nezaškrtávejte ji.

Podrobný rozbor je v [technických podrobnostech](docs/podrobnosti.md#nakládání-s-daty).

## Když něco nefunguje

Při [hlášení běžné chyby](https://github.com/bambooCZ/libresdat/issues) uveďte verzi
Firefoxu a distribuce. LibreSDAT vytváří diagnostický soubor automaticky při spuštění.
Přiložte relevantní řádky ze souboru `~/.local/state/libresdat/diagnostics.log`, tj. řádek se
spuštěním LibreSDAT a řádky okolo chyby. Zranitelnosti hlaste [soukromě](SECURITY.md).

Zatím neumí podpisy CAdES a PAdES, šifrování, časová razítka a jiné prohlížeče než Firefox.

## Odinstalace

```sh
rm -r ~/.local/share/libresdat
rm -f ~/.mozilla/native-messaging-hosts/rocks.mrvik.libresdat*.json ~/.mozilla/native-messaging-hosts/libresdat.json
rm -r ~/.config/libresdat ~/.local/state/libresdat          # nastavení a log
secret-tool clear application libresdat                       # hesla v klíčence
```

V `about:addons` pak odeberte rozšíření LibreSDAT.
