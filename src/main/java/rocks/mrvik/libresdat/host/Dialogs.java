package rocks.mrvik.libresdat.host;

import org.eclipse.swt.SWT;
import org.eclipse.swt.SWTError;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.FileDialog;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.MessageBox;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Locale;
import java.util.List;
import java.util.function.Function;

/**
 * Dialogy pro heslo, PIN a výběr zdroje certifikátů. Používají SWT, tedy nativní widgety GTK,
 * které na Waylandu běží přímo (bez XWaylandu).
 *
 * <p>Host volá dialogy jen z vlákna, které obsluhuje protokol, a tak na něm žije i {@link Display}
 * SWT. Mezi dialogy není otevřené žádné okno a smyčka událostí neběží; každý dialog si ji
 * točí sám, dokud není zavřený.
 */
final class Dialogs {

    private static final String TITLE = "LibreSDAT";
    private static final int MARGIN = 14;

    private static Display display;

    private Dialogs() {
    }

    /** Vrátí zadané heslo (PIN), nebo null, když uživatel dialog zrušil. */
    static char[] password(String prompt) {
        char[][] typed = {null};
        Outcome outcome = password(prompt, false, null, false, pw -> {
            typed[0] = pw.clone();
            return null;
        });
        return outcome == null ? null : typed[0];
    }

    /** Ověření hesla přímo v dialogu. */
    interface Check {
        /**
         * Vrátí null, když heslo sedí (dialog se zavře), jinak text chyby, který dialog ukáže
         * a nechá zadat heslo znovu. Pole s heslem se po návratu přepíše nulami: kdo heslo
         * potřebuje dál, musí si ho zkopírovat. {@link Stop} dialog zavře bez dalších pokusů.
         */
        String test(char[] password);
    }

    /** Chyba nesouvisí s heslem (soubor, knihovna…): dialog zavřít a dál nezkoušet. */
    static final class Stop extends RuntimeException {
        Stop() {
            super(null, null, false, false);
        }
    }

    /** Heslo sedí (accepted), nebo ověření skončilo {@link Stop}; save = zaškrtnuté „Uložit do klíčenky“. */
    record Outcome(boolean accepted, boolean save) {
    }

    /**
     * Dialog pro heslo, který si ho sám ověří (check) a zůstane otevřený, dokud heslo nesedí:
     * chyba se ukáže červeně nad polem a okno se o ni zvětší. S offerSave navíc zaškrtávátko
     * „Uložit do klíčenky“ (výchozí stav saveChecked). problem je chyba, která se ukáže hned
     * (např. neplatné heslo z klíčenky), jinak null. Počet pokusů se neomezuje: soubor i úložiště
     * jde zkoušet offline, takže by limit nic nechránil. Vrátí null, když uživatel dialog zrušil.
     */
    static Outcome password(String prompt, boolean offerSave, String problem, boolean saveChecked,
            Check check) {
        return withDisplay(d -> {
            Shell shell = newShell(d);
            shell.setLayout(grid(1));
            Label label = new Label(shell, SWT.WRAP);
            label.setText(prompt);
            Label error = new Label(shell, SWT.WRAP);
            error.setForeground(d.getSystemColor(SWT.COLOR_RED));
            GridData errorData = new GridData(SWT.FILL, SWT.CENTER, true, false);
            error.setLayoutData(errorData);
            java.util.function.Consumer<String> showError = text -> {
                error.setText(text == null ? "" : text);
                errorData.exclude = text == null;
                error.setVisible(text != null);
            };
            showError.accept(problem);
            Text field = new Text(shell, SWT.BORDER | SWT.PASSWORD | SWT.SINGLE);
            GridData fieldData = new GridData(SWT.FILL, SWT.CENTER, true, false);
            fieldData.widthHint = 320;
            field.setLayoutData(fieldData);
            Button save = null;
            if (offerSave) {
                save = new Button(shell, SWT.CHECK);
                save.setText("Uložit do klíčenky (příště se nebude zadávat)");
                save.setSelection(saveChecked);
            }

            Outcome[] result = new Outcome[1];
            Button saveBox = save;
            Composite buttons = buttonRow(shell);
            Button cancel = button(buttons, "Zrušit");
            Button ok = button(buttons, "OK");
            ok.addListener(SWT.Selection, e -> {
                boolean wantSave = saveBox != null && saveBox.getSelection();
                char[] password = field.getTextChars();
                String verdict;
                ok.setEnabled(false);
                shell.setCursor(d.getSystemCursor(SWT.CURSOR_WAIT));
                try {
                    verdict = check.test(password);
                } catch (Stop stop) {
                    result[0] = new Outcome(false, wantSave);
                    shell.close();
                    return;
                } finally {
                    java.util.Arrays.fill(password, '\0');
                    if (!shell.isDisposed()) {
                        shell.setCursor(null);
                        ok.setEnabled(true);
                    }
                }
                if (verdict == null) {
                    result[0] = new Outcome(true, wantSave);
                    shell.close();
                    return;
                }
                showError.accept(verdict);
                field.setText("");
                // Okno se zvětší o řádek s chybou (šířku nezmenšovat).
                int width = shell.getSize().x;
                shell.pack();
                org.eclipse.swt.graphics.Point size = shell.getSize();
                shell.setSize(Math.max(width, size.x), size.y);
                shell.setMinimumSize(shell.getSize());
                field.setFocus();
            });
            cancel.addListener(SWT.Selection, e -> shell.close());
            shell.setDefaultButton(ok);

            runModal(shell, field);
            return result[0];
        });
    }

    /** Výsledek výběru zdroje: index položky ze seznamu, nebo nově přidaný soubor. */
    record Choice(int index, Path file) {
    }

    /**
     * Okno s výběrem zdroje certifikátů. Tlačítko „Přidat soubor…“ otevře nativní výběr souboru
     * jako modální okno nad tímto oknem; vybraný soubor se přidá do seznamu.
     * Vrací null při zrušení.
     */
    static Choice chooseSource(String prompt, List<String> labels, boolean allowFiles,
            java.util.function.IntFunction<Path> fileOf,
            java.util.function.IntPredicate removable, java.util.function.IntConsumer remove) {
        return withDisplay(d -> {
            Shell shell = newShell(d);
            shell.setLayout(grid(1));
            new Label(shell, SWT.WRAP).setText(prompt);

            // Položky seznamu: zdroj z labels (index), nebo soubor přidaný v tomto okně (file).
            record Item(int index, Path file) {
            }
            List<Item> items = new ArrayList<>();
            org.eclipse.swt.widgets.List list =
                    new org.eclipse.swt.widgets.List(shell, SWT.BORDER | SWT.SINGLE | SWT.V_SCROLL);
            for (int i = 0; i < labels.size(); i++) {
                items.add(new Item(i, null));
                list.add(labels.get(i));
            }
            GridData listData = new GridData(SWT.FILL, SWT.FILL, true, true);
            // Podle nejdelší položky, aby se cesty neořezávaly (560–900 px).
            listData.widthHint = Math.max(560, Math.min(list.computeSize(SWT.DEFAULT, SWT.DEFAULT).x + 8, 900));
            listData.heightHint = list.getItemHeight() * Math.max(4, Math.min(labels.size() + 1, 10));
            list.setLayoutData(listData);
            if (!labels.isEmpty()) {
                list.select(0);
            }

            Choice[] result = new Choice[1];

            Composite row = new Composite(shell, SWT.NONE);
            row.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
            GridLayout rowLayout = new GridLayout(2, false);
            rowLayout.marginWidth = 0;
            rowLayout.marginHeight = 0;
            row.setLayout(rowLayout);
            Composite fileButtons = new Composite(row, SWT.NONE);
            fileButtons.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false));
            GridLayout fileLayout = new GridLayout(2, false);
            fileLayout.marginWidth = 0;
            fileLayout.marginHeight = 0;
            fileButtons.setLayout(fileLayout);
            Button addFile = null;
            Button removeFile = null;
            if (allowFiles) {
                addFile = new Button(fileButtons, SWT.PUSH);
                addFile.setText("Přidat soubor…");
                removeFile = new Button(fileButtons, SWT.PUSH);
                removeFile.setText("Odebrat soubor");
            }
            Composite buttons = new Composite(row, SWT.NONE);
            buttons.setLayoutData(new GridData(SWT.END, SWT.CENTER, true, false));
            GridLayout buttonsLayout = new GridLayout(2, true);
            buttonsLayout.marginWidth = 0;
            buttonsLayout.marginHeight = 0;
            buttons.setLayout(buttonsLayout);
            Button cancel = button(buttons, "Zrušit");
            Button ok = button(buttons, "Vybrat");

            Button removeButton = removeFile;
            Runnable updateButtons = () -> {
                int i = list.getSelectionIndex();
                ok.setEnabled(i >= 0);
                if (removeButton != null) {
                    removeButton.setEnabled(i >= 0
                            && (items.get(i).file() != null || removable.test(items.get(i).index())));
                }
            };
            updateButtons.run();

            Runnable accept = () -> {
                int i = list.getSelectionIndex();
                if (i < 0) {
                    return;
                }
                Item item = items.get(i);
                result[0] = item.file() == null ? new Choice(item.index(), null) : new Choice(-1, item.file());
                shell.close();
            };
            ok.addListener(SWT.Selection, e -> accept.run());
            cancel.addListener(SWT.Selection, e -> shell.close());
            list.addListener(SWT.Selection, e -> updateButtons.run());
            list.addListener(SWT.DefaultSelection, e -> accept.run()); // dvojklik nebo Enter
            if (addFile != null) {
                addFile.addListener(SWT.Selection, e -> {
                    Path file = pickFile(shell);
                    if (file == null) {
                        return;
                    }
                    // Soubor, který už v seznamu je (uložený i přidaný v tomto okně), se jen vybere.
                    for (int k = 0; k < items.size(); k++) {
                        Item it = items.get(k);
                        Path other = it.file() != null ? it.file() : fileOf.apply(it.index());
                        if (other != null && Config.sameFile(other, file)) {
                            list.select(k);
                            list.showSelection();
                            updateButtons.run();
                            return;
                        }
                    }
                    items.add(new Item(-1, file));
                    list.add("Soubor " + file.getFileName() + "  (" + Config.displayPath(file.toString()) + ")");
                    list.select(list.getItemCount() - 1);
                    list.showSelection();
                    updateButtons.run();
                });
                // Odebere jen ze seznamu LibreSDAT; soubor na disku zůstane.
                removeButton.addListener(SWT.Selection, e -> {
                    int i = list.getSelectionIndex();
                    if (i < 0) {
                        return;
                    }
                    Item item = items.remove(i);
                    if (item.file() == null) {
                        remove.accept(item.index());
                    }
                    list.remove(i);
                    if (list.getItemCount() > 0) {
                        list.select(Math.min(i, list.getItemCount() - 1));
                    }
                    updateButtons.run();
                    list.setFocus();
                });
            }
            shell.setDefaultButton(ok);

            // Prázdný seznam: výběr souboru neotvírat sám (uživatel by neměl kontext),
            // jen na „Přidat soubor…“ dát fokus.
            runModal(shell, labels.isEmpty() && addFile != null ? addFile : list);
            return result[0];
        });
    }

    /**
     * Výběr jednoho certifikátu z úložiště, které jich má víc. Stránka pak dostane jen ten
     * vybraný. Vrací index, nebo -1 při zrušení.
     */
    static int chooseIdentity(List<X509Certificate> certificates) {
        List<String> labels = new ArrayList<>();
        for (X509Certificate c : certificates) {
            labels.add(CertInfo.valueByName(c, "CN")
                    + "  —  vydal " + CertInfo.commonName(c.getIssuerX500Principal().getName())
                    + "  —  platný do " + CertInfo.valueByName(c, "NOTAFTER").substring(0, 10)
                    + "  —  sériové číslo " + CertInfo.valueByName(c, "SN_HEX"));
        }
        Choice choice = chooseSource("V úložišti je víc certifikátů. Kterým chcete podepisovat?\n"
                + "Stránka uvidí jen ten vybraný.", labels, false, i -> null, i -> false, i -> { });
        return choice == null ? -1 : choice.index();
    }

    /**
     * Potvrzení jednoho podpisu. Ukáže, kdo žádá (původ a prostředí), čím se podepíše
     * (subjekt, vydavatel, otisk certifikátu) a co (název ze stránky, velikost, SHA-256 dat).
     * „Uložit přesná data…“ uloží přesně ty bajty, které se podepíší, do souboru zvoleného
     * uživatelem; existující soubor přepíše jen po potvrzení. Výchozí volba (Enter, Esc,
     * zavření okna) je Zrušit. Vrací true jen po stisku „Podepsat“.
     */
    static boolean confirmSignature(SigningRequest request) {
        return withDisplay(d -> {
            Shell shell = newShell(d);
            shell.setLayout(grid(2));
            boolean production = "PRODUKCE".equals(request.environment());

            wide(shell, "Stránka žádá o elektronický podpis. Podepište jen data, která jste sami připravili.");
            X509Certificate cert = request.cert();
            row(shell, "Stránka:", request.origin());
            Label env = row(shell, "Prostředí:", production ? "PRODUKCE (ostré podání)" : "TEST");
            if (production) {
                env.setForeground(d.getSystemColor(SWT.COLOR_RED));
            }
            row(shell, "Podepisující:", CertInfo.valueByName(cert, "CN"));
            row(shell, "Certifikát:", CertInfo.readableName(cert.getSubjectX500Principal()));
            row(shell, "Vydavatel:", CertInfo.readableName(cert.getIssuerX500Principal()));
            copyable(shell, "Otisk certifikátu\n(SHA-256):", twoLines(request.certSha256()));
            row(shell, "Dokument:", request.displayName().isEmpty() ? "(bez názvu)" : request.displayName());
            wide(shell, "Název dodala stránka, LibreSDAT ho neověřuje. Obsah ověříte jen tak, že data"
                    + " uložíte a porovnáte se svými podklady.");
            row(shell, "Velikost:", String.format(Locale.ROOT, "%,d B", request.data().length).replace(',', ' '));
            copyable(shell, "SHA-256 dat:", twoLines(request.dataSha256()));

            boolean[] confirmed = {false};
            Composite row = new Composite(shell, SWT.NONE);
            row.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1));
            GridLayout rowLayout = new GridLayout(2, false);
            rowLayout.marginWidth = 0;
            rowLayout.marginHeight = 0;
            row.setLayout(rowLayout);
            Button save = new Button(row, SWT.PUSH);
            save.setText("Uložit přesná data…");
            save.setLayoutData(new GridData(SWT.BEGINNING, SWT.CENTER, false, false));
            Composite buttons = new Composite(row, SWT.NONE);
            buttons.setLayoutData(new GridData(SWT.END, SWT.CENTER, true, false));
            GridLayout buttonsLayout = new GridLayout(2, true);
            buttonsLayout.marginWidth = 0;
            buttonsLayout.marginHeight = 0;
            buttons.setLayout(buttonsLayout);
            Button cancel = button(buttons, "Zrušit");
            Button sign = button(buttons, "Podepsat");

            save.addListener(SWT.Selection, e -> saveData(shell, request));
            cancel.addListener(SWT.Selection, e -> shell.close());
            sign.addListener(SWT.Selection, e -> {
                confirmed[0] = true;
                shell.close();
            });
            shell.setDefaultButton(cancel);
            runModal(shell, cancel);
            return confirmed[0];
        });
    }

    /** Uloží přesná data k podpisu do souboru, který vybere uživatel. */
    private static void saveData(Shell parent, SigningRequest request) {
        FileDialog fd = new FileDialog(parent, SWT.SAVE);
        fd.setText("Uložit data k podpisu");
        fd.setFilterPath(System.getProperty("user.home"));
        fd.setFileName(request.suggestedFileName());
        fd.setOverwrite(true); // existující soubor jen po potvrzení
        String file = fd.open();
        if (file == null) {
            return;
        }
        try {
            Files.write(Path.of(file), request.data());
            Log.info("Data k podpisu uložena do souboru (" + request.data().length + " B)");
            messageBox(parent.getDisplay(), SWT.ICON_INFORMATION | SWT.OK,
                    "Data uložena (" + request.data().length + " B).\nSHA-256: " + request.dataSha256());
        } catch (java.io.IOException | RuntimeException e) {
            Log.error("Data k podpisu nejde uložit", e);
            messageBox(parent.getDisplay(), SWT.ICON_ERROR | SWT.OK, "Data se nepodařilo uložit.");
        }
    }

    /** Text přes oba sloupce mřížky. */
    private static void wide(Shell shell, String text) {
        Label label = new Label(shell, SWT.WRAP);
        label.setText(text);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false, 2, 1);
        data.widthHint = 620;
        label.setLayoutData(data);
    }

    private static Label row(Shell shell, String key, String value) {
        Label k = new Label(shell, SWT.NONE);
        k.setText(key);
        k.setLayoutData(new GridData(SWT.BEGINNING, SWT.BEGINNING, false, false));
        Label v = new Label(shell, SWT.WRAP);
        v.setText(value.replace("&", "&&")); // & by SWT bralo jako mnemotechnickou zkratku
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.widthHint = 480;
        v.setLayoutData(data);
        return v;
    }

    /** Hodnota, kterou jde označit a zkopírovat (otisky), písmem s pevnou šířkou. */
    private static void copyable(Shell shell, String key, String value) {
        Label k = new Label(shell, SWT.WRAP);
        k.setText(key);
        k.setLayoutData(new GridData(SWT.BEGINNING, SWT.BEGINNING, false, false));
        Text v = new Text(shell, SWT.READ_ONLY | SWT.MULTI);
        v.setText(value);
        org.eclipse.swt.graphics.FontData base = shell.getDisplay().getSystemFont().getFontData()[0];
        org.eclipse.swt.graphics.Font mono = new org.eclipse.swt.graphics.Font(shell.getDisplay(),
                "Monospace", base.getHeight(), SWT.NORMAL);
        v.setFont(mono);
        v.addListener(SWT.Dispose, e -> mono.dispose());
        v.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
    }

    /** 32 bajtů otisku (95 znaků „AB CD …“) na dva řádky po 16 bajtech. */
    private static String twoLines(String hex) {
        return hex.substring(0, 47) + "\n" + hex.substring(48);
    }

    /** Nativní výběr souboru .p12/.pfx, null při zrušení. */
    private static Path pickFile(Shell parent) {
        FileDialog fd = new FileDialog(parent, SWT.OPEN);
        fd.setText("Vyberte soubor s certifikátem a klíčem (.p12, .pfx)");
        fd.setFilterPath(System.getProperty("user.home"));
        fd.setFilterExtensions(new String[] {"*.p12;*.pfx;*.P12;*.PFX", "*"});
        fd.setFilterNames(new String[] {"Certifikát s klíčem (*.p12, *.pfx)", "Všechny soubory"});
        String file = fd.open();
        return file == null ? null : Path.of(file).toAbsolutePath();
    }

    static void error(String message) {
        withDisplay(d -> messageBox(d, SWT.ICON_ERROR | SWT.OK, message));
    }

    /** Nativní zpráva GTK. Potřebuje nadřazené okno, tak dostane neviditelné. */
    private static int messageBox(Display d, int style, String message) {
        Shell owner = new Shell(d);
        try {
            MessageBox box = new MessageBox(owner, style | SWT.APPLICATION_MODAL);
            box.setText(TITLE);
            box.setMessage(message);
            return box.open();
        } finally {
            owner.dispose();
        }
    }

    private static Shell newShell(Display d) {
        Shell shell = new Shell(d, SWT.DIALOG_TRIM | SWT.APPLICATION_MODAL);
        shell.setText(TITLE);
        return shell;
    }

    private static GridLayout grid(int columns) {
        GridLayout layout = new GridLayout(columns, false);
        layout.marginWidth = MARGIN;
        layout.marginHeight = MARGIN;
        layout.verticalSpacing = 10;
        return layout;
    }

    /** Řádek tlačítek zarovnaný doprava. */
    private static Composite buttonRow(Shell shell) {
        Composite buttons = new Composite(shell, SWT.NONE);
        buttons.setLayoutData(new GridData(SWT.END, SWT.CENTER, true, false));
        GridLayout layout = new GridLayout(2, true);
        layout.marginWidth = 0;
        layout.marginHeight = 0;
        buttons.setLayout(layout);
        return buttons;
    }

    private static Button button(Composite parent, String text) {
        Button b = new Button(parent, SWT.PUSH);
        b.setText(text);
        GridData data = new GridData(SWT.FILL, SWT.CENTER, true, false);
        data.widthHint = Math.max(90, b.computeSize(SWT.DEFAULT, SWT.DEFAULT).x);
        b.setLayoutData(data);
        return b;
    }

    /** Zobrazí okno uprostřed obrazovky a točí smyčku událostí, dokud se nezavře. */
    private static void runModal(Shell shell, org.eclipse.swt.widgets.Control focus) {
        // Velikost a polohu nastavíme před zobrazením (poloha platí jen v X11; na Waylandu okno
        // umisťuje kompozitor). Na KDE ale GTK při open() velikost zahodí a okno by bylo malé
        // s oříznutým obsahem, a skutečné dekorace okna (KDE je kreslí samo) se navíc znají až
        // po zobrazení. Proto pack() ještě jednou po open().
        shell.pack();
        org.eclipse.swt.graphics.Rectangle area = shell.getDisplay().getPrimaryMonitor().getClientArea();
        org.eclipse.swt.graphics.Point size = shell.getSize();
        shell.setLocation(area.x + (area.width - size.x) / 2, area.y + (area.height - size.y) / 2);
        shell.open();
        shell.pack();
        shell.setMinimumSize(shell.getSize());
        shell.forceActive();
        focus.setFocus();
        Display d = shell.getDisplay();
        // Esc zavře dialog. SWT to samo dělá jen u oken s nadřazeným oknem, a to naše nemají.
        org.eclipse.swt.widgets.Listener escape = e -> {
            if (e.detail == SWT.TRAVERSE_ESCAPE && e.widget instanceof org.eclipse.swt.widgets.Control c
                    && c.getShell() == shell) {
                e.doit = false;
                shell.close();
            }
        };
        d.addFilter(SWT.Traverse, escape);
        try {
            while (!shell.isDisposed()) {
                if (!d.readAndDispatch()) {
                    d.sleep();
                }
            }
        } finally {
            d.removeFilter(SWT.Traverse, escape);
        }
        // Dořešit události po zavření, aby okno opravdu zmizelo dřív, než host pokračuje.
        while (d.readAndDispatch()) {
            // nic
        }
    }

    private static <T> T withDisplay(Function<Display, T> body) {
        try {
            if (display == null || display.isDisposed()) {
                Display.setAppName(TITLE);
                Display.setAppVersion(Version.VERSION);
                display = new Display();
            }
            return body.apply(display);
        } catch (SWTError | LinkageError | RuntimeException e) {
            throw new Unavailable(e);
        }
    }

    /**
     * Dialog nejde zobrazit (SWT nebo GTK nefunguje). Je to Error, ne výjimka: dialogy se volají
     * i z callbacků DSS uvnitř catch (Exception), kde by se chyba ztratila jako „špatné heslo“.
     * Host ho převede na chybu volané funkce.
     */
    static final class Unavailable extends Error {
        Unavailable(Throwable cause) {
            super(message(cause), cause);
        }

        static String message(Throwable cause) {
            return "Dialogy LibreSDAT nejde otevřít (SWT/GTK): " + cause
                    + ". Podrobnosti v " + Log.stateDir().resolve(Log.FILE_NAME);
        }
    }
}
