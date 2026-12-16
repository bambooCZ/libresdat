# Posouzení komponent třetích stran

Záznam k P1-12 plánu nápravy po auditu 16. 12. 2026: u knihoven, jejichž NOTICE uvádí
obsah třetích stran („Third-party Content“), jsme ověřili, zda se kód těchto komponent
v knihovně opravdu šíří a zda z toho plyne další povinnost.

Postup: seznam tříd a ostatních souborů v původním JARu (`unzip -Z1`), srovnání balíčků se
seznamem komponent v NOTICE a kontrola hlaviček souborů, které nejsou třídami projektu.

## Eclipse Implementation of JAXB 3.0.2 (`jaxb-runtime`, `jaxb-core`, `txw2`), istack-commons 4.0.1

NOTICE (shodný pro `jaxb-runtime`, `jaxb-core`, `txw2`; obdobný u `istack-commons-runtime`)
uvádí Apache Ant, Apache Felix, args4j, dom4j, file-management, JUnit, maven-* (compat,
core, plugin-annotations, plugin-api, resolver-*, settings), OSGi Core Companion Code,
plexus-archiver, plexus-io, plexus-utils, relaxng-datatype, SAX, TestNG,
wagon-http-lightweight a xz for java.

- JARy obsahují jen balíčky projektu: `org.glassfish.jaxb.runtime`, `org.glassfish.jaxb.core`,
  `com.sun.xml.txw2`, `com.sun.istack`. Žádná z uvedených komponent v nich není; jde o
  nástroje pro sestavení a testy celého projektu.
- `jaxb-runtime` obsahuje schéma `xmlschema-for-jaxb.rng` (RELAX NG schéma pro XML Schema,
  podle souboru původně od Jeni Tennison). Hlavička uvádí copyright Oracle a licenci
  EDL 1.0 (BSD-3-Clause), stejnou jako celá knihovna. Soubor se šíří beze změny i s hlavičkou.
- **Výsledek:** další povinnost nevzniká. Šíří se `LICENSE` (EDL 1.0) a `NOTICE.md` beze změny.

## Jakarta XML Binding API 3.0.1 (`jakarta.xml.bind-api`)

NOTICE uvádí Apache River, ASM 7, JTHarness, normalize.css a SigTest.

- JAR obsahuje jen balíček `jakarta.xml.bind` (třídy, hlášky, schémata
  `bindingschema_*.xsd` projektu). Uvedené komponenty v něm nejsou; jde o nástroje pro testy
  kompatibility a dokumentaci.
- **Výsledek:** další povinnost nevzniká. Šíří se `LICENSE` (EDL 1.0) a `NOTICE.md` beze změny.

## Jakarta Activation 2.0.1 (`jakarta.activation`)

NOTICE žádný obsah třetích stran neuvádí. JAR obsahuje `jakarta.activation`,
`com.sun.activation.registries` a soubory `mailcap.default`, `mimetypes.default` projektu.

- **Výsledek:** další povinnost nevzniká. Šíří se `LICENSE` (EDL 1.0) a `NOTICE.md` beze změny.

## Odchylka: Woodstox 6.5.1 (`woodstox-core`)

Upstream `META-INF/LICENSE` obsahuje jen odkaz na Apache License 2.0, ne její text. Tar
obsahuje místo něj plné znění Apache License 2.0 jako `LICENSE` a licence přibalených
komponent (`bundled/`). Odchylka je zapsaná v [`vyjimky.tsv`](vyjimky.tsv).
