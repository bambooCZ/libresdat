# Licence LibreSDAT

*English: LibreSDAT's own code is under 0BSD (LICENSE). Third-party libraries are under
their own licences; see below for where to find them.*

- **Vlastní kód LibreSDAT** je pod licencí 0BSD, viz soubor `LICENSE`.
- **Knihovny třetích stran** jsou pod svými licencemi. Jejich licence, NOTICE
  a další povinné texty jsou v `libresdat-host.jar` v adresáři
  `META-INF/third-party/<knihovna>/<verze>/`. Výpis:

      unzip -l libresdat-host.jar 'META-INF/third-party/*'

- **Zdrojový kód** knihoven, jejichž licence ho vyžaduje (EU DSS pod LGPL 2.1, SWT pod
  EPL 2.0), je v archivu zdrojových kódů té revize LibreSDAT, ze které je tento balíček
  sestavený. Adresu archivu a cestu k taru uvádí soubor `SOURCE` u každé takové knihovny.
- **SWT** (dialogy) je v `.swt/*.jar`; jeho licence a upozornění jsou v souborech
  `about.html` a `about_files/` uvnitř JARu.
- **Výrazná upozornění** (`VYRAZNE_UPOZORNENI_*.html`) jsou v tomto adresáři.

`install.sh` tento přehled, `LICENSE` a výrazná upozornění zkopíruje do
`~/.local/share/libresdat/licence/`, takže zůstanou dostupné i po smazání rozbaleného
adresáře.
