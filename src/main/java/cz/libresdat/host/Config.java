package cz.libresdat.host;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Konfigurace ~/.config/libresdat/libresdat.properties:
 * <pre>
 * pkcs12.1=/home/uzivatel/certifikaty/cnb.p12
 * pkcs11.1=/opt/vyrobce/lib/libkarta.so
 * </pre>
 * Soubory PKCS#12 se ukládají samy po prvním úspěšném otevření. Karty se hledají i mezi
 * moduly registrovanými v p11-kit, takže pkcs11.N je potřeba jen pro neregistrované knihovny.
 */
final class Config {

    enum Type { PKCS12, PKCS11, NSS }

    record Source(Type type, String path, String name) {
        String label() {
            return switch (type) {
                case PKCS12 -> "Soubor " + Path.of(path).getFileName() + "  (" + displayPath(path) + ")";
                case PKCS11 -> "Čipová karta – " + name + "  (" + Path.of(path).getFileName() + ")";
                case NSS -> (name.startsWith("sdílené") ? "Certifikáty – " : "Certifikáty ") + name
                        + "  (" + displayPath(path) + ")";
            };
        }

        String shortLabel() {
            return type == Type.PKCS12 ? Path.of(path).getFileName().toString() : name;
        }
    }

    /** Cesta pro zobrazení: domovský adresář jako „~“ (kratší a čitelnější v seznamu). */
    static String displayPath(String path) {
        String home = System.getProperty("user.home");
        if (home != null && !home.isEmpty() && (path.equals(home) || path.startsWith(home + "/"))) {
            return "~" + path.substring(home.length());
        }
        return path;
    }

    /** Moduly p11-kit, které nejsou karty. */
    private static final Set<String> NOT_CARDS = Set.of("p11-kit-trust", "gnome-keyring", "p11-kit-client", "p11-kit-proxy");

    private static final List<Path> MODULE_DIRS = List.of(
            Path.of("/usr/share/p11-kit/modules"),
            Path.of("/etc/pkcs11/modules"),
            Path.of(System.getProperty("user.home"), ".config", "pkcs11", "modules"));

    private static final List<Path> LIBRARY_DIRS = List.of(
            Path.of("/usr/lib/pkcs11"),
            Path.of("/usr/lib64/pkcs11"),
            Path.of("/usr/lib/x86_64-linux-gnu/pkcs11"),
            Path.of("/usr/lib/aarch64-linux-gnu/pkcs11"));

    /** Adresáře s profiles.ini: [aplikace, cesta relativně k domovu]. */
    private static final String[][] MOZILLA_APPS = {
            {"Firefox", ".mozilla/firefox"},
            {"Firefox", ".config/mozilla/firefox"},
            {"Firefox", "snap/firefox/common/.mozilla/firefox"},
            {"Firefox", ".var/app/org.mozilla.firefox/.mozilla/firefox"},
            {"Thunderbird", ".thunderbird"},
            {"Thunderbird", "snap/thunderbird/common/.thunderbird"},
            {"Thunderbird", ".var/app/org.mozilla.Thunderbird/.thunderbird"},
    };

    private final Path file;
    private final Properties props = new Properties();

    private Config(Path file) {
        this.file = file;
    }

    static Config load() {
        String xdg = System.getenv("XDG_CONFIG_HOME");
        Path base = (xdg != null && !xdg.isEmpty())
                ? Path.of(xdg)
                : Path.of(System.getProperty("user.home"), ".config");
        Config c = new Config(base.resolve("libresdat").resolve("libresdat.properties"));
        if (Files.isRegularFile(c.file)) {
            try (Reader r = Files.newBufferedReader(c.file, StandardCharsets.UTF_8)) {
                c.props.load(r);
            } catch (IOException e) {
                Log.error("Nelze načíst konfiguraci " + c.file, e);
            }
        }
        return c;
    }

    List<Source> pkcs12() {
        List<Source> list = new ArrayList<>();
        for (String key : new TreeSet<>(props.stringPropertyNames())) {
            String value = props.getProperty(key).trim();
            if (key.startsWith("pkcs12.") && !value.isEmpty()) {
                list.add(new Source(Type.PKCS12, value, null));
            }
        }
        return list;
    }

    /** Knihovny karet: z konfigurace a z modulů registrovaných v p11-kit. */
    List<Source> pkcs11() {
        Map<String, Source> byPath = new LinkedHashMap<>();
        for (String key : new TreeSet<>(props.stringPropertyNames())) {
            String value = props.getProperty(key).trim();
            if (key.startsWith("pkcs11.") && !value.isEmpty()) {
                String name = Path.of(value).getFileName().toString().replaceFirst("\\.so.*$", "");
                byPath.putIfAbsent(value, new Source(Type.PKCS11, value, name));
            }
        }
        for (Path dir : MODULE_DIRS) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(f -> f.getFileName().toString().endsWith(".module")).sorted().forEach(f -> {
                    String name = f.getFileName().toString().replaceFirst("\\.module$", "");
                    if (NOT_CARDS.contains(name)) {
                        return;
                    }
                    String library = moduleLibrary(f);
                    if (library != null) {
                        byPath.putIfAbsent(library, new Source(Type.PKCS11, library, name));
                    }
                });
            } catch (IOException e) {
                Log.warn("Nelze číst " + dir + ": " + e.getMessage());
            }
        }
        return new ArrayList<>(byPath.values());
    }

    /** Profily Firefoxu a Thunderbirdu, které mají databázi klíčů (key4.db). */
    List<Source> nss() {
        Map<String, Source> byPath = new LinkedHashMap<>();
        Path home = Path.of(System.getProperty("user.home"));
        for (String[] app : MOZILLA_APPS) {
            Path base = home.resolve(app[1]);
            Path ini = base.resolve("profiles.ini");
            if (!Files.isRegularFile(ini)) {
                continue;
            }
            try {
                String name = null;
                String path = null;
                boolean relative = true;
                List<String> lines = new ArrayList<>(Files.readAllLines(ini, StandardCharsets.UTF_8));
                lines.add("[");
                for (String line : lines) {
                    line = line.strip();
                    if (line.startsWith("[")) {
                        if (path != null) {
                            Path dir = relative ? base.resolve(path) : Path.of(path);
                            if (Files.isRegularFile(dir.resolve("key4.db")) && Files.isRegularFile(dir.resolve("cert9.db"))) {
                                String label = app[0] + " – " + (name != null ? name : dir.getFileName());
                                byPath.putIfAbsent(dir.toRealPath().toString(), new Source(Type.NSS, dir.toRealPath().toString(), label));
                            }
                        }
                        name = null;
                        path = null;
                        relative = true;
                    } else if (line.startsWith("Name=")) {
                        name = line.substring(5);
                    } else if (line.startsWith("Path=")) {
                        path = line.substring(5);
                    } else if (line.startsWith("IsRelative=")) {
                        relative = !line.substring(11).equals("0");
                    }
                }
            } catch (IOException e) {
                Log.warn("Nelze číst " + ini + ": " + e.getMessage());
            }
        }
        // Sdílená uživatelská databáze NSS (Chrome/Chromium, nástroje NSS).
        Path shared = home.resolve(".pki").resolve("nssdb");
        if (Files.isRegularFile(shared.resolve("key4.db")) && Files.isRegularFile(shared.resolve("cert9.db"))) {
            try {
                String real = shared.toRealPath().toString();
                byPath.putIfAbsent(real, new Source(Type.NSS, real, "sdílené úložiště NSS"));
            } catch (IOException e) {
                Log.warn("Nelze číst " + shared + ": " + e.getMessage());
            }
        }
        return new ArrayList<>(byPath.values());
    }

    private static String moduleLibrary(Path moduleFile) {
        try {
            for (String line : Files.readAllLines(moduleFile, StandardCharsets.UTF_8)) {
                line = line.strip();
                if (!line.startsWith("module:")) {
                    continue;
                }
                String value = line.substring("module:".length()).strip();
                Path p = Path.of(value);
                if (p.isAbsolute()) {
                    return Files.isReadable(p) ? p.toString() : null;
                }
                for (Path dir : LIBRARY_DIRS) {
                    Path candidate = dir.resolve(value);
                    if (Files.isReadable(candidate)) {
                        return candidate.toString();
                    }
                }
                return null;
            }
        } catch (IOException e) {
            Log.warn("Nelze číst " + moduleFile + ": " + e.getMessage());
        }
        return null;
    }

    void addPkcs12(Path p12) {
        String path = p12.toAbsolutePath().toString();
        if (props.containsValue(path)) {
            return;
        }
        int n = 1;
        while (props.containsKey("pkcs12." + n)) {
            n++;
        }
        props.setProperty("pkcs12." + n, path);
        save();
    }

    void removePkcs12(String path) {
        props.stringPropertyNames().stream()
                .filter(k -> k.startsWith("pkcs12.") && props.getProperty(k).trim().equals(path))
                .forEach(props::remove);
        save();
    }

    private void save() {
        try {
            Files.createDirectories(file.getParent());
            try (Writer w = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                props.store(w, "LibreSDAT");
            }
        } catch (IOException e) {
            Log.error("Nelze uložit konfiguraci " + file, e);
        }
    }
}
