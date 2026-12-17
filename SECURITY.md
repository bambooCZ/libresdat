# Bezpečnost

## Podporované verze

Opravy vycházejí jen pro **poslední vydání**, a to jako nové vydání, ne jako záplaty
starších verzí. Rozšíření a host se aktualizují vždy spolu, z jednoho `libresdat.zip`.

## Hlášení zranitelnosti

Zranitelnost nahlaste neveřejně:

- přes [soukromý formulář GitHubu](https://github.com/bambooCZ/libresdat/security/advisories/new),
- nebo e-mailem na lib&#114;&#101;&#115;&#100;a&#116;&#64;&#109;rv&#105;k&#46;r&#111;&#99;&#107;&#115;.

Uveďte verzi LibreSDAT, Firefoxu a distribuce, pozorované chování a postup ověření
s umělými daty. Pokud máte soubor `~/.local/state/libresdat/diagnostics.log`, přiložte
řádek se spuštěním LibreSDAT a řádky okolo chyby (log obsahuje jen provozní údaje, přesto
ho před odesláním projděte).

**Nevkládejte** skutečné výkazy ani vstupní zprávy, soukromé klíče, soubory `.p12`,
hesla ani PINy.

## Co můžete čekat

- Potvrzení přijetí **do 7 dnů**.
- U závažné zranitelnosti opravu, nebo aspoň doporučený postup, **do 30 dnů**.
- S veřejným zveřejněním podrobností prosím počkejte na domluvu; termín zveřejnění
  dohodneme podle toho, kdy bude oprava k dispozici.

## Seznam knihoven

Ke každému vydání je přiložený `libresdat-sbom.json` (SBOM ve formátu CycloneDX): seznam
knihoven, které vydání obsahuje, s verzemi a otisky, včetně knihoven zabalených uvnitř
jiných knihoven, pokud po sobě v JARu nechaly stopu (`pom.properties` nebo `maven-shade-plugin`
v přibaleném `pom.xml`). Podle něj zjistíte, zda se vás týká zranitelnost v některé z nich.

## Stažení vadného vydání

Když se ve vydání najde závažná chyba nebo zranitelnost:

1. Do popisu vadného vydání se nahoru doplní upozornění, že ho nedoporučujeme používat,
   a co dělat (opravná verze, nebo do jejího vydání doporučený postup).
2. U zranitelnosti vznikne GitHub Security Advisory v tomto repozitáři.
3. Opravná verze vyjde jako nové vydání; vadné vydání se nemaže, aby zůstaly dostupné jeho
   zdrojové kódy a licence. Popis vadného vydání pak odkáže na opravnou verzi.
4. Je-li potřeba, verze rozšíření se na addons.mozilla.org zakáže nebo se doplněk stáhne;
   Firefox ji pak zablokuje. Nainstalované kopie mohou zůstat aktivní, proto upozornění
   vyzve k odinstalaci v `about:addons`.

Tak proběhlo stažení verze 0.1.8 v prosinci 2026.

## Oznámení opravy

- nové vydání s popisem opravy,
- u zranitelnosti GitHub Security Advisory v tomto repozitáři,
- upozornění v popisu vydání, kterého se chyba týká, že ho nedoporučujeme používat.

LibreSDAT se sám neaktualizuje: sledujte [vydání](https://github.com/bambooCZ/libresdat/releases)
(na GitHubu *Watch → Custom → Releases*).

Běžné chyby a problémy s instalací patří do [issues](https://github.com/bambooCZ/libresdat/issues),
ty jsou ale **veřejné**.
