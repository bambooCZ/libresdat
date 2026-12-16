# <img src="extension/icons/libresdat.svg" width="40" alt=""> LibreSDAT

Podepisování vstupních zpráv (výkazů) pro **SDAT ČNB** ve **Firefoxu na Linuxu**, bez
instalace nativní aplikace a rozšíření I.CA a bez Windows.

*English: signs reports for SDAT, the Czech National Bank's reporting portal, in Firefox on
Linux. It replaces the I.CA browser extension and native application (Windows and macOS
only) with an open implementation of the same protocol.*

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

## Data a soukromí

- **Ve vašem počítači zůstává:** certifikáty a klíče, hesla a PINy (zadávají se do okna
  LibreSDAT, ne do stránky), seznam přidaných souborů `.p12` a diagnostický log
  (jen provozní údaje, žádné výkazy ani hesla).
- **Stránka SDAT (a tím ČNB) dostane:** certifikát, který vyberete, a údaje z něj (jméno,
  sériové číslo, platnost…), hotový podpis, verzi LibreSDAT a údaj „Linux“. Data výkazu
  má stránka SDAT sama; LibreSDAT je jen podepíše ve vašem počítači.
- **Firefox při instalaci ukáže**, jaká data doplněk zpracovává: obsah stránky SDAT
  (vstupní zprávu k podpisu), osobní údaje z certifikátu a finanční údaje (data výkazu).
  Doplněk je předává jen místní aplikaci LibreSDAT a zpět stránce SDAT, nikam jinam.
- **Správce projektu žádná data nedostává.** LibreSDAT neposílá telemetrii ani hlášení
  chyb. Dostane jen to, co mu sami pošlete.

**Když nám něco pošlete** (issue, hlášení zranitelnosti, e-mail): údaje z hlášení
zpracovává autor projektu (viz `LICENSE`) jen kvůli vyřešení nahlášeného problému, na
základě oprávněného zájmu na údržbě projektu (čl. 6 odst. 1 písm. f GDPR). Issues
a jejich komentáře jsou **veřejné** a ukládá je GitHub, dokud je někdo nesmaže;
neveřejná hlášení uchováváme po dobu řešení a rok poté. Přístup k údajům, opravu nebo
výmaz si můžete vyžádat na lib&#114;&#101;&#115;&#100;a&#116;&#64;&#109;rv&#105;k&#46;r&#111;&#99;&#107;&#115;. **Do hlášení nevkládejte** skutečné výkazy ani
vstupní zprávy, klíče, soubory `.p12`, hesla, PINy ani nezkontrolované výpisy.

## Instalace

Potřebujete **Javu 21** nebo novější, **Firefox 140** nebo novější a `unzip` (k rozbalení zipu).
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
   a vyberte `libresdat.xpi` z rozbaleného adresáře. Firefox při instalaci vypíše, jaká
   data doplněk zpracovává (obsah stránky SDAT, údaje z certifikátu a data výkazu);
   nikam mimo váš počítač a SDAT je neposílá.
4. Otevře se stránka LibreSDAT. Přečtěte si, co se změní, a klikněte na **Zapnout**.
   Do té doby se Firefox na SDAT chová jako obvykle a podepisovat nejde. Zapínejte
   (i vypínejte), když nejste v SDAT přihlášení, jinak může dojít k odhlášení. Vypnout (a znovu
   zapnout) to jde kdykoli tlačítkem LibreSDAT v liště. Když je LibreSDAT vypnutý,
   upozorní na to při otevření SDAT okénkem u tlačítka (kde to Firefox
   nedovolí, oznámením) a červeným odznakem „!“.

V Ubuntu se Firefox při prvním otevření SDAT zeptá *Allow Firefox to start WebExtension
backend?*. Potvrďte *Allow*.

Rozšíření I.CA pro Firefox, pokud ho máte, odinstalujte. Novou verzi LibreSDAT
nainstalujete stejným postupem, vždy obě části (`install.sh` i `libresdat.xpi`) z jednoho
zipu. LibreSDAT 0.1.8 a starší v `about:addons` odinstalujte, nové vydání ho nenahradí.

## Certifikáty

Při podpisu se LibreSDAT zeptá, odkud certifikát vzít, a když je jich tam víc, který
z nich. Stránka uvidí jen ten vybraný. Sám najde:

- **čipové karty a tokeny** (ProID, OpenSC…),
- **certifikáty importované ve Firefoxu nebo Thunderbirdu**,
- **soubory `.p12` / `.pfx`**: přidáte je tlačítkem *Přidat soubor…* a LibreSDAT si je
  zapamatuje. Tlačítko *Odebrat soubor* je ze seznamu zase odebere, soubor na disku zůstane.

Podepisovat jde klíči RSA a EC. Jestli výkaz vyžaduje kvalifikovaný podpis, pečeť nebo
certifikát registrovaný v SDAT, si ověřte sami: LibreSDAT tato pravidla nezná a podepíše
certifikátem, který vyberete.

Heslo k souboru nebo k certifikátům Firefoxu jde uložit do klíčenky zaškrtnutím
*Uložit do klíčenky*. PIN ke kartě se neukládá nikdy.

Další zdroje (TPM, sdílené úložiště NSS, ruční nastavení) popisují
[technické podrobnosti](https://github.com/bambooCZ/libresdat/blob/main/docs/podrobnosti.md#certifikáty).

## Bezpečnost

- Podepisovat jde jen na stránkách SDAT. Jiné weby se k vašemu certifikátu nedostanou.
- **Každý podpis potvrzujete v okně LibreSDAT.** Okno ukáže, která stránka o podpis žádá,
  zda jde o testovací, nebo ostré SDAT, kterým certifikátem se podepíše a otisk (SHA-256)
  podepisovaných dat. Tlačítkem *Uložit přesná data…* si data uložíte a můžete je porovnat
  se svými podklady. Bez vašeho potvrzení podpis nevznikne a souhlas platí jen pro jeden podpis.
- Po 10 minutách nečinnosti nebo po zavření stránky LibreSDAT certifikát a data zapomene;
  příště se znovu zeptá na zdroj a heslo nebo PIN.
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
Firefoxu a distribuce. **Issues jsou veřejné:** nevkládejte do nich skutečné výkazy,
klíče, hesla, PINy ani nezkontrolované výpisy. LibreSDAT vytváří diagnostický soubor automaticky při spuštění.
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

## Licence

LibreSDAT je šířen pod licencí [0BSD](LICENSE). Licence a zdrojové kódy použitých knihoven
popisuje [docs/podrobnosti.md](docs/podrobnosti.md#licence). Licence a zdroje knihoven pro
starší verze (0.1.1 až 0.1.7) najdete ve vydání
[0.1.8](https://github.com/bambooCZ/libresdat/releases/tag/v0.1.8).
