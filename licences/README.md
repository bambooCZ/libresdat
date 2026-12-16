# licences/

Licenční texty, upozornění a zdrojové kódy knihoven, které LibreSDAT šíří.

Licence knihoven vyžadují šířit s každou knihovnou její licenci, copyright a NOTICE,
u některých i zdrojový kód nebo výrazné upozornění. Knihovny tyto soubory ve svých JARech
neobsahují vždy: artefakty EU DSS licenci nepřibalují vůbec, SWT odkazuje na web
a metadata v POMech odkazují na webové stránky, ne na texty licencí. Proto je tu
ke každé závislosti připravujeme ručně a jejich úplnost kontroluje CI.

## Pravidlo

Ke **každé** závislosti z celého stromu Mavenu (kromě scope `test`) musí existovat

    licences/<groupId>:<artifactId>/<version>.tar.gz

Jinak `mvn package` spadne a vypíše všechny chybějící tary najednou. Prázdný tar projde
jen u knihovny, jejíž řádek v `pozadavky.tsv` žádný soubor nevyžaduje.
Obsah taru se rozbalí do JARu jako `META-INF/third-party/<groupId>:<artifactId>/<version>/`.
Hlídá to [`collect.sh`](collect.sh), které spouští Maven ve fázi
`prepare-package`.

Kde licence vyžaduje zdrojový kód, je vedle ještě

    licences/<groupId>:<artifactId>/source/<version>.tar.gz

Ten do JARu **nejde**. Šíří se v archivu zdrojových kódů revize LibreSDAT, ze které se
sestavuje (GitHub ho vydá pro každý commit). Do JARu se místo něj k licenci zapíše
`SOURCE` s odkazem na archiv přesně té revize (`GITHUB_SHA` v CI, jinak `git rev-parse
HEAD`; bez gitu větev `main` s poznámkou, že se může lišit) a s cestou k taru.

U knihovny s classifierem je místo `<groupId>:<artifactId>` id
`<groupId>:<artifactId>:<classifier>`.

A co musí být přímo v distribuci, je v

    licences/<groupId>:<artifactId>/package/<version>.tar.gz

Ten se rozbalí do **kořene distribučního ZIPu** (`collect.sh` do `target/package/`,
release.yml odtud do ZIPu). Typicky výrazné upozornění podle LGPL 2.1 §6, které musí
být „prominent", ne schované v JARu. Dva package tary nesmějí přinést stejně pojmenovaný
soubor s jiným obsahem, jinak `collect.sh` skončí chybou.

## Co do taru patří

Jen to, co jsme povinni distribuovat, bez `META-INF/`. Tar musí povinnosti licence splnit
sám o sobě, spolu se svým `source/` tarem. Nespoléhá na to, že něco obsahuje LibreSDAT,
jiný tar nebo upstream web. Strukturu adresářů z JARu zachovejte tam, kde na ni soubory
odkazují. Třeba `about.html` u SWT odkazuje relativně do `about_files/`, a bez toho adresáře
by odkazy nefungovaly.

- Apache 2.0: `LICENSE` a `NOTICE` (pokud ho knihovna má).
- MIT, BSD, EDL: `LICENSE` s copyrightem dané knihovny, ne šablona.
- LGPL, EPL a další bez přibaleného textu: `LICENSE` z repozitáře knihovny, ze stejného
  tagu nebo commitu, jako je verze v buildu.
- Cizí kód a data uvnitř JARu: přesunuté balíčky (`…/shaded/…`), zkopírovaný kód,
  schémata XSD/DTD od W3C a ETSI, `about.html` a `about_files/` u SWT a podobně. Patří
  sem jejich licence a povinná upozornění, i když je knihovna sama nepřibalí. Proto
  projděte i obsah JARu, nejen jeho `META-INF/`.

## Co patří do `source/` taru

Jen u licencí, které při šíření binárky vyžadují zdrojový kód: LGPL (§4: zdrojový kód ze
stejného místa jako binárka), EPL a MPL. Kompletní zdrojový kód je to, z čeho upstream
binárku skutečně sestavuje, ne `-sources.jar` z Maven Central. Ten bývá neúplný: chybí
v něm skripty pro sestavení, u multi-release JARů má jen jednu variantu třídy (DSS
`src/main/java9`) a místo XSD obsahuje vygenerovanou Javu.

- Výřez upstream repozitáře z tagu nebo commitu, ze kterého binárka vznikla (u SWT podle
  `scm` v jeho POMu), v rozložení repozitáře: zdrojové adresáře, které build modulu
  používá, a všechno, na co jeho build odkazuje. To jsou `pom.xml` modulu a všech rodičů
  (i z jiných repozitářů), `.mvn/`, `build.properties`, cílová platforma, skripty jako
  `build-scripts/` a nativní kód s makefiles. Projděte odkazy v POMech (`relativePath`,
  `../`, `${project.basedir}` a podobně), ať nic nechybí.
- Předkompilované binárky (`*.so`) ne.
- Soubor `REVISIONS` s URL repozitářů a commity, odkud výřez pochází.
- Ověření: rozbalit, sestavit modul (`mvn -f <modul>/pom.xml package`) a porovnat
  seznam tříd s publikovaným JARem. Pokud to nejde (SWT: Tycho a nativní build), aspoň
  ověřit, že výřez obsahuje každý soubor z `-sources.jar` se stejným obsahem.
- Čas souborů v taru nastavte na datum upstream commitu, ne na 0. Některé pluginy
  (jaxb) čas 0 považují za chybu.

## Co patří do `package/` taru

Jen to, co licence vyžaduje mít výrazně u každé kopie distribuce. U LGPL 2.1 (§6)
upozornění, že LibreSDAT knihovnu používá a že knihovna i její použití podléhají LGPL 2.1,
plus odkaz na text licence. Soubor pojmenujte tak, aby se nedal přehlédnout
(`VYRAZNE_UPOZORNENI_<knihovna>.html`). Stejné soubory různých artefaktů se v ZIPu
přepíšou, takže tar mohou sdílet symlinkem (všech 17 artefaktů DSS).

## Kontrola v CI

[`tools/licence-check.sh`](../tools/licence-check.sh) po `mvn package` kontroluje obě
části řetězce a ZIP z [`tools/package.sh`](../tools/package.sh):

1. **Původní JAR → tar:** každý licenční soubor z JARu knihovny (`LICENSE`, `NOTICE`,
   `COPYING`, `COPYRIGHT` v kořeni nebo v `META-INF`, `about.html`, `about_files/`) je
   v taru se stejným obsahem. Odchylka musí být vysvětlená v [`vyjimky.tsv`](vyjimky.tsv).
2. **Tar → JAR a ZIP:** obsah taru je beze změny v `META-INF/third-party/` výsledného JARu,
   `SOURCE` odkazuje na zdrojový tar, který je v gitu, a soubory z package tarů jsou
   beze změny v kořeni ZIPu spolu s `LICENSE` a `LICENCE.md`.
3. **Požadavky:** každá závislost má řádek v [`pozadavky.tsv`](pozadavky.tsv) s licencí
   a povinnými položkami (soubory v taru, `source`, `package`); nic z toho nesmí chybět
   ani být prázdné.
4. **Bezpečné tary:** jen soubory a adresáře, žádné symlinky, absolutní cesty ani `..`;
   symlinky mezi tary jen v rámci `licences/`.

[`tools/licence-check-test.sh`](../tools/licence-check-test.sh) na kopii dat postupně
rozbije jednotlivé věci a ověří, že je kontrola odhalí. Posouzení komponent třetích stran
uvedených v NOTICE knihoven je v [`POSOUZENI.md`](POSOUZENI.md).

## Nová závislost nebo verze

1. Ke každé položce, kterou build ohlásí jako chybějící, připravte soubory podle
   předchozích oddílů a zabalte je reprodukovatelně (stejně i `source/<version>.tar.gz`):

       tar --format=ustar --mtime=@0 --owner=0 --group=0 --numeric-owner --sort=name -cf - LICENSE NOTICE \
           | gzip -n -9 > licences/<groupId>:<artifactId>/<version>.tar.gz

2. Pokud je obsah stejný jako u jiného taru (např. licence artefaktů DSS), udělejte
   místo kopie relativní symlink: `ln -s ../<jiný-id>/<verze>.tar.gz <verze>.tar.gz`.
3. Doplňte řádek do `pozadavky.tsv`. Pokud se licenční soubor v JARu knihovny liší od
   taru oprávněně, zapište důvod do `vyjimky.tsv`.
4. Projděte „Third-party Content“ v NOTICE knihovny a výsledek zapište do `POSOUZENI.md`.
5. Tary starých verzí build ohlásí jako nepoužité. Smažte je.
