package cz.libresdat.host;

import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import java.awt.BorderLayout;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

/** Dialogy pro heslo, PIN a výběr souboru. Používají jen Swing, který je součástí JDK. */
final class Dialogs {

    private static final String TITLE = "LibreSDAT";

    static {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {
            // Výchozí vzhled Swingu stačí.
        }
    }

    private Dialogs() {
    }

    /** Vrátí zadané heslo, nebo null, když uživatel dialog zrušil. */
    static char[] password(String prompt) {
        return onEdt(() -> {
            JPasswordField field = new JPasswordField(24);
            JPanel panel = new JPanel(new BorderLayout(0, 8));
            panel.add(new JLabel(prompt), BorderLayout.NORTH);
            panel.add(field, BorderLayout.CENTER);
            JOptionPane pane = new JOptionPane(panel, JOptionPane.QUESTION_MESSAGE, JOptionPane.OK_CANCEL_OPTION);
            javax.swing.JDialog dialog = pane.createDialog(null, TITLE);
            present(dialog);
            dialog.addWindowFocusListener(new java.awt.event.WindowAdapter() {
                @Override
                public void windowGainedFocus(java.awt.event.WindowEvent e) {
                    field.requestFocusInWindow();
                }
            });
            dialog.setVisible(true);
            dialog.dispose();
            Object value = pane.getValue();
            return Integer.valueOf(JOptionPane.OK_OPTION).equals(value) ? field.getPassword() : null;
        });
    }

    /** Výsledek výběru zdroje: index položky ze seznamu, nebo nově přidaný soubor. */
    record Choice(int index, Path file) {
    }

    /**
     * Okno s výběrem zdroje certifikátů. Tlačítko „Přidat soubor…“ otevře nativní dialog GTK
     * (java.awt.FileDialog) jako modální okno nad tímto oknem; vybraný soubor se přidá do seznamu.
     * Vrací null při zrušení.
     */
    static Choice chooseSource(String prompt, java.util.List<String> labels, boolean allowFiles) {
        return onEdt(() -> {
            javax.swing.JDialog dialog = new javax.swing.JDialog((java.awt.Frame) null, TITLE, true);
            present(dialog);
            javax.swing.DefaultListModel<String> model = new javax.swing.DefaultListModel<>();
            labels.forEach(model::addElement);
            java.util.List<Path> added = new java.util.ArrayList<>();
            javax.swing.JList<String> list = new javax.swing.JList<>(model);
            list.setSelectionMode(javax.swing.ListSelectionModel.SINGLE_SELECTION);
            list.setVisibleRowCount(Math.max(4, Math.min(labels.size() + 1, 10)));
            if (!model.isEmpty()) {
                list.setSelectedIndex(0);
            }
            AtomicReference<Choice> result = new AtomicReference<>();

            javax.swing.JButton ok = new javax.swing.JButton("Použít");
            javax.swing.JButton cancel = new javax.swing.JButton("Zrušit");
            javax.swing.JButton addFile = new javax.swing.JButton("Přidat soubor…");
            Runnable accept = () -> {
                int i = list.getSelectedIndex();
                if (i < 0) {
                    return;
                }
                result.set(i < labels.size() ? new Choice(i, null) : new Choice(-1, added.get(i - labels.size())));
                dialog.setVisible(false);
            };
            ok.addActionListener(e -> accept.run());
            cancel.addActionListener(e -> dialog.setVisible(false));
            ok.setEnabled(!model.isEmpty());
            list.addListSelectionListener(e -> ok.setEnabled(list.getSelectedIndex() >= 0));
            list.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    if (e.getClickCount() == 2) {
                        accept.run();
                    }
                }
            });
            // Nativní dialog GTK se k oknu Javy neumí připojit jako modální (pod XWaylandem
            // nedostane nadřazené okno), proto okno výběru na tu dobu skryjeme.
            java.util.concurrent.atomic.AtomicBoolean wantFile = new java.util.concurrent.atomic.AtomicBoolean();
            AtomicReference<java.awt.Rectangle> anchor = new AtomicReference<>();
            addFile.addActionListener(e -> {
                anchor.set(dialog.getBounds());
                wantFile.set(true);
                dialog.setVisible(false);
            });

            JPanel buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 6, 0));
            if (allowFiles) {
                JPanel left = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 0, 0));
                left.add(addFile);
                JPanel row = new JPanel(new BorderLayout());
                row.add(left, BorderLayout.WEST);
                row.add(buttons, BorderLayout.EAST);
                buttons.add(cancel);
                buttons.add(ok);
                buttons = row;
            } else {
                buttons.add(cancel);
                buttons.add(ok);
            }
            JPanel content = new JPanel(new BorderLayout(0, 10));
            content.setBorder(javax.swing.BorderFactory.createEmptyBorder(14, 14, 14, 14));
            content.add(new JLabel(prompt), BorderLayout.NORTH);
            content.add(new javax.swing.JScrollPane(list), BorderLayout.CENTER);
            content.add(buttons, BorderLayout.SOUTH);
            dialog.setContentPane(content);
            dialog.getRootPane().setDefaultButton(ok);
            dialog.getRootPane().registerKeyboardAction(e -> dialog.setVisible(false),
                    javax.swing.KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE, 0),
                    javax.swing.JComponent.WHEN_IN_FOCUSED_WINDOW);
            dialog.pack();
            dialog.setMinimumSize(new java.awt.Dimension(560, dialog.getHeight()));
            dialog.setLocationRelativeTo(null);
            // Nic k výběru: rovnou nabídnout soubor.
            boolean fileFirst = model.isEmpty() && allowFiles;
            while (true) {
                if (fileFirst) {
                    wantFile.set(true);
                    fileFirst = false;
                } else {
                    wantFile.set(false);
                    dialog.setVisible(true); // čeká na Použít / Zrušit / Přidat soubor
                }
                if (!wantFile.get()) {
                    break;
                }
                Path file = pickFile(anchor.get());
                if (file != null) {
                    added.add(file);
                    model.addElement("Soubor " + file.getFileName() + "  (" + file + ")");
                    list.setSelectedIndex(model.size() - 1);
                    list.ensureIndexIsVisible(model.size() - 1);
                    ok.setEnabled(true);
                } else if (model.isEmpty()) {
                    break; // zrušeno a není z čeho vybírat
                }
            }
            dialog.dispose();
            return result.get();
        });
    }

    /** Nativní (GTK) výběr souboru .p12/.pfx, null při zrušení. */
    private static Path pickFile(java.awt.Rectangle anchor) {
        java.awt.FileDialog fd = new java.awt.FileDialog((java.awt.Frame) null,
                "Vyberte soubor s certifikátem a klíčem (.p12, .pfx)", java.awt.FileDialog.LOAD);
        // Bez nadřazeného okna by ho správce oken umístil kamkoli; vycentrujeme ho na okno výběru.
        // GTK počítá v logických pixelech (Gdk/WindowScalingFactor), AWT v pixelech X serveru.
        int scale = gtkScale();
        java.awt.Rectangle around = anchor != null ? anchor
                : java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        java.awt.Rectangle monitor = monitorAt(new java.awt.Point((int) around.getCenterX(), (int) around.getCenterY()));
        java.awt.Dimension size = gtkFileChooserSize(); // logické pixely GTK
        int w = Math.min(size.width * scale, monitor.width);
        int h = Math.min(size.height * scale, monitor.height);
        int x = clamp((int) around.getCenterX() - w / 2, monitor.x, monitor.x + monitor.width - w);
        int y = clamp((int) around.getCenterY() - h / 2, monitor.y, monitor.y + monitor.height - h);
        fd.setLocation(x / scale, y / scale);
        fd.setDirectory(System.getProperty("user.home"));
        fd.setFilenameFilter((dir, name) -> {
            String n = name.toLowerCase(java.util.Locale.ROOT);
            return n.endsWith(".p12") || n.endsWith(".pfx");
        });
        fd.setVisible(true);
        String file = fd.getFile();
        String dir = fd.getDirectory();
        fd.dispose();
        return file == null ? null : Path.of(dir == null ? "" : dir, file).toAbsolutePath();
    }

    static boolean confirm(String message) {
        Boolean yes = onEdt(() -> {
            JOptionPane pane = new JOptionPane(message, JOptionPane.QUESTION_MESSAGE, JOptionPane.YES_NO_OPTION);
            javax.swing.JDialog dialog = pane.createDialog(null, TITLE);
            present(dialog);
            dialog.setVisible(true);
            dialog.dispose();
            return Integer.valueOf(JOptionPane.YES_OPTION).equals(pane.getValue());
        });
        return Boolean.TRUE.equals(yes);
    }

    static void error(String message) {
        onEdt(() -> {
            JOptionPane pane = new JOptionPane(message, JOptionPane.ERROR_MESSAGE);
            javax.swing.JDialog dialog = pane.createDialog(null, TITLE);
            present(dialog);
            dialog.setVisible(true);
            dialog.dispose();
            return null;
        });
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(v, max));
    }

    /** Obdélník monitoru, na kterém leží bod (v pixelech X serveru). */
    private static java.awt.Rectangle monitorAt(java.awt.Point p) {
        java.awt.GraphicsEnvironment ge = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment();
        for (java.awt.GraphicsDevice d : ge.getScreenDevices()) {
            java.awt.Rectangle r = d.getDefaultConfiguration().getBounds();
            if (r.contains(p)) {
                return r;
            }
        }
        return ge.getDefaultScreenDevice().getDefaultConfiguration().getBounds();
    }

    /** Škálování oken GTK (XSETTINGS Gdk/WindowScalingFactor, případně GDK_SCALE). */
    private static int gtkScale() {
        try {
            String env = System.getenv("GDK_SCALE");
            if (env != null && !env.isBlank()) {
                return Math.max(1, Integer.parseInt(env.strip()));
            }
            Object v = java.awt.Toolkit.getDefaultToolkit().getDesktopProperty("gnome.Gdk/WindowScalingFactor");
            if (v instanceof Integer i && i > 0) {
                return i;
            }
        } catch (Exception ignored) {
            // výchozí 1
        }
        return 1;
    }

    /** Uložená velikost souborového dialogu GTK (gsettings), jinak odhad. */
    private static java.awt.Dimension gtkFileChooserSize() {
        try {
            Process p = new ProcessBuilder("gsettings", "get", "org.gtk.Settings.FileChooser", "window-size")
                    .redirectErrorStream(true).start();
            if (p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                String out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\((\\d+),\\s*(\\d+)\\)").matcher(out);
                if (m.find() && Integer.parseInt(m.group(1)) > 0 && Integer.parseInt(m.group(2)) > 0) {
                    return new java.awt.Dimension(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
                }
            } else {
                p.destroyForcibly();
            }
        } catch (Exception ignored) {
            // gsettings není k dispozici
        }
        return new java.awt.Dimension(900, 620);
    }

    /**
     * Okno se po otevření samo vyžádá popředí a fokus (bez „vždy navrchu“). Prohlížeč, který
     * podpis spustil, ztratí fokus, takže to správce oken obvykle povolí.
     */
    private static void present(java.awt.Window window) {
        window.setAutoRequestFocus(true);
        window.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowOpened(java.awt.event.WindowEvent e) {
                window.toFront();
                window.requestFocus();
            }
        });
        // I při opakovaném zobrazení (návrat z výběru souboru).
        window.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentShown(java.awt.event.ComponentEvent e) {
                SwingUtilities.invokeLater(() -> {
                    window.toFront();
                    window.requestFocus();
                });
            }
        });
    }

    private static <T> T onEdt(java.util.function.Supplier<T> body) {
        AtomicReference<T> result = new AtomicReference<>();
        Runnable task = () -> result.set(body.get());
        try {
            if (SwingUtilities.isEventDispatchThread()) {
                task.run();
            } else {
                SwingUtilities.invokeAndWait(task);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException e) {
            Log.error("Chyba dialogu", e.getCause());
        }
        return result.get();
    }
}
