package rocks.mrvik.libresdat.host;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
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

    /**
     * Stejný soubor, i když se cesty liší zápisem (symbolický odkaz, „..“). Když jeden
     * neexistuje, porovná normalizované absolutní cesty.
     */
    static boolean sameFile(Path a, Path b) {
        if (a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize())) {
            return true;
        }
        try {
            return Files.exists(a) && Files.exists(b) && Files.isSameFile(a, b);
        } catch (IOException | SecurityException e) {
            return false;
        }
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
        return at(base.resolve("libresdat").resolve("libresdat.properties"));
    }

    /** Konfigurace z daného souboru (testy). */
    static Config at(Path file) {
        Config c = new Config(file);
        if (Files.isRegularFile(c.file)) {
            try {
                // Soubor a adresář z dřívější verze mohly vzniknout čitelné pro ostatní.
                Files.setPosixFilePermissions(c.file, Log.PRIVATE_FILE);
                Files.setPosixFilePermissions(c.file.getParent(), Log.PRIVATE_DIR);
            } catch (IOException | UnsupportedOperationException e) {
                Log.warn("Oprávnění konfigurace nejde utáhnout");
            }
            try (Reader r = Files.newBufferedReader(c.file, StandardCharsets.UTF_8)) {
                c.props.load(r);
            } catch (IOException e) {
                Log.error("Nelze načíst konfiguraci", e);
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
                Log.error("Nelze načíst složku modulů PKCS#11", e);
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
                Log.error("Nelze načíst seznam profilů NSS", e);
            }
        }
        // Sdílená uživatelská databáze NSS (Chrome/Chromium, nástroje NSS).
        Path shared = home.resolve(".pki").resolve("nssdb");
        if (Files.isRegularFile(shared.resolve("key4.db")) && Files.isRegularFile(shared.resolve("cert9.db"))) {
            try {
                String real = shared.toRealPath().toString();
                byPath.putIfAbsent(real, new Source(Type.NSS, real, "sdílené úložiště NSS"));
            } catch (IOException e) {
                Log.error("Nelze načíst sdílené úložiště NSS", e);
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
            Log.error("Nelze načíst konfiguraci modulu PKCS#11", e);
        }
        return null;
    }

    void addPkcs12(Path p12) {
        String path = p12.toAbsolutePath().toString();
        update(p -> {
            for (String key : p.stringPropertyNames()) {
                if (key.startsWith("pkcs12.") && sameFile(Path.of(p.getProperty(key).trim()), p12)) {
                    return;
                }
            }
            int n = 1;
            while (p.containsKey("pkcs12." + n)) {
                n++;
            }
            p.setProperty("pkcs12." + n, path);
        });
    }

    void removePkcs12(String path) {
        update(p -> p.stringPropertyNames().stream()
                .filter(k -> k.startsWith("pkcs12.") && p.getProperty(k).trim().equals(path))
                .forEach(p::remove));
    }

    /**
     * Změna konfigurace bez ztráty souběžné změny z jiného hostu (dvě karty SDAT): pod
     * zámkem souboru .lock se konfigurace znovu načte, změní a zapíše do dočasného souboru,
     * který atomicky nahradí původní. Adresář 0700, soubory 0600.
     */
    private void update(Consumer<Properties> change) {
        synchronized (WRITE_LOCK) {
            updateLocked(change);
        }
    }

    /** Zámek souboru vylučuje jiné procesy, ne vlákna téže JVM; ta vylučuje WRITE_LOCK. */
    private static final Object WRITE_LOCK = new Object();

    private void updateLocked(Consumer<Properties> change) {
        Path dir = file.getParent();
        try {
            Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(Log.PRIVATE_DIR));
            try (FileChannel lockFile = FileChannel.open(dir.resolve(".lock"),
                    Set.of(StandardOpenOption.CREATE, StandardOpenOption.WRITE),
                    PosixFilePermissions.asFileAttribute(Log.PRIVATE_FILE));
                    FileLock lock = lockFile.lock()) {
                Properties current = new Properties();
                if (Files.isRegularFile(file)) {
                    try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                        current.load(r);
                    }
                }
                change.accept(current);
                Path tmp = Files.createTempFile(dir, file.getFileName().toString(), ".tmp",
                        PosixFilePermissions.asFileAttribute(Log.PRIVATE_FILE));
                try {
                    try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                        current.store(w, "LibreSDAT");
                    }
                    Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } finally {
                    Files.deleteIfExists(tmp);
                }
                props.clear();
                props.putAll(current);
            }
        } catch (IOException | RuntimeException e) {
            Log.error("Nelze uložit konfiguraci", e);
        }
    }
}
