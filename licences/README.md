# licences/

Tenhle adresář je sbírka špatných nápadů autorů licencí a diletantů, kteří nedokážou
přibalit vlastní licenci do vlastní distribuce.

Licence po nás chtějí, abychom s každou knihovnou šířili její licenci, copyright a
NOTICE. Knihovny je ale samy spolehlivě nepřibalují. Celé DSS od EU (17 artefaktů)
nemá v JARech nic. SWT u EPL jen odkazuje na web. Metadata v POMech obsahují náhodné
URL webových stránek. Licenční pluginy pro Maven z nich stahují HTML s menu, výzvami
k darům a lištou cookies. V roce 2026 tohle pořád nikdo neumí vyřešit, a tak to
řešíme ručně, závislost po závislosti.

## Pravidlo

Ke **každé** závislosti z celého stromu Mavenu (kromě scope `test`) musí existovat

    licences/<groupId>:<artifactId>/<version>.tar.gz

Jinak `mvn package` spadne a vypíše všechny chybějící tary najednou. Tar smí být prázdný.
Obsah taru se rozbalí do JARu jako `META-INF/third-party/<groupId>:<artifactId>/<version>/`.
Hlídá to [`collect.sh`](collect.sh), které spouští Maven ve fázi
`prepare-package`.

Kde licence vyžaduje zdrojový kód, je vedle ještě

    licences/<groupId>:<artifactId>/source/<version>.tar.gz

Ten do JARu **nejde**. Šíří se v archivu „Source code" každého vydání (GitHub ho k release
přidává sám z tagu `v<verze>`), tedy ze stejného místa jako binárky. Do JARu se místo něj
k licenci zapíše `SOURCE` s odkazem na ten archiv a cestou k taru.

A co musí být přímo v distribuci, je v

    licences/<groupId>:<artifactId>/package/<version>.tar.gz

Ten se rozbalí do **kořene distribučního ZIPu** (`collect.sh` do `target/package/`,
release.yml odtud do ZIPu). Typicky výrazné upozornění podle LGPL 2.1 §6, které musí
být „prominent", ne schované v JARu.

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

## Nová závislost nebo verze

1. Ke každé položce, kterou build ohlásí jako chybějící, připravte soubory podle
   předchozích oddílů a zabalte je reprodukovatelně (stejně i `source/<version>.tar.gz`):

       tar --format=ustar --mtime=@0 --owner=0 --group=0 --numeric-owner -cf - LICENSE NOTICE \
           | gzip -n -9 > licences/<groupId>:<artifactId>/<version>.tar.gz

2. Pokud je obsah stejný jako u jiného taru (např. licence artefaktů DSS), udělejte
   místo kopie relativní symlink: `ln -s ../<jiný-id>/<verze>.tar.gz <verze>.tar.gz`.
3. Tary starých verzí build ohlásí jako nepoužité. Smažte je.
