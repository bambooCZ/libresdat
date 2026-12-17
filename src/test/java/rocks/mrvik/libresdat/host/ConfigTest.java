package rocks.mrvik.libresdat.host;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Zápis konfigurace (P2-04): souběžné hosty, atomický zápis, oprávnění. */
class ConfigTest {

    @TempDir
    Path dir;

    private Set<String> paths(Config c) {
        return c.pkcs12().stream().map(Config.Source::path).collect(Collectors.toSet());
    }

    @Test
    void concurrentHostsDoNotLoseChanges() {
        Path file = dir.resolve("libresdat").resolve("libresdat.properties");
        // Dva hosty načtou konfiguraci dřív, než kterýkoli z nich něco uloží.
        Config a = Config.at(file);
        Config b = Config.at(file);
        a.addPkcs12(Path.of("/a.p12"));
        b.addPkcs12(Path.of("/b.p12"));
        assertEquals(Set.of("/a.p12", "/b.p12"), paths(Config.at(file)));
        a.removePkcs12("/b.p12");
        assertEquals(Set.of("/a.p12"), paths(Config.at(file)));
    }

    @Test
    void parallelWritesAllSurvive() throws Exception {
        Path file = dir.resolve("libresdat").resolve("libresdat.properties");
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            int id = t;
            Config c = Config.at(file);
            threads.add(Thread.ofPlatform().start(() -> {
                for (int i = 0; i < 10; i++) {
                    c.addPkcs12(Path.of("/t" + id + "-" + i + ".p12"));
                }
            }));
        }
        for (Thread t : threads) {
            t.join();
        }
        assertEquals(40, paths(Config.at(file)).size());
        try (var files = Files.list(file.getParent())) {
            assertEquals(Set.of(".lock", "libresdat.properties"),
                    files.map(p -> p.getFileName().toString()).collect(Collectors.toSet()),
                    "žádné dočasné soubory");
        }
    }

    /** Skutečný případ: několik hostů (procesů) zapisuje současně. */
    @Test
    void parallelProcessesAllSurvive() throws Exception {
        Path file = dir.resolve("libresdat").resolve("libresdat.properties");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        List<Process> processes = new ArrayList<>();
        for (int p = 0; p < 3; p++) {
            processes.add(new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                    ConfigWriterMain.class.getName(), file.toString(), "p" + p, "15")
                    .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start());
        }
        for (Process p : processes) {
            assertEquals(0, p.waitFor(), "proces skončil bez chyby");
        }
        assertEquals(45, paths(Config.at(file)).size());
    }

    /** Stejný soubor jinou cestou (symbolický odkaz, „..“) se nepřidá podruhé. */
    @Test
    void sameFileByAnotherPathIsNotAddedTwice() throws Exception {
        Path file = dir.resolve("libresdat").resolve("libresdat.properties");
        Path p12 = Files.writeString(dir.resolve("cert.p12"), "x");
        Path link = Files.createSymbolicLink(dir.resolve("odkaz.p12"), p12);
        Config c = Config.at(file);
        c.addPkcs12(p12);
        c.addPkcs12(link);
        c.addPkcs12(dir.resolve("podadresar").resolve("..").resolve("cert.p12"));
        assertEquals(Set.of(p12.toString()), paths(Config.at(file)));
    }

    @Test
    void sameFileComparesFilesNotText() throws Exception {
        Path p12 = Files.writeString(dir.resolve("a.p12"), "x");
        Path other = Files.writeString(dir.resolve("b.p12"), "x");
        assertTrue(Config.sameFile(p12, Files.createSymbolicLink(dir.resolve("odkaz"), p12)));
        assertFalse(Config.sameFile(p12, other), "stejný obsah, jiný soubor");
        assertTrue(Config.sameFile(dir.resolve("neni.p12"), dir.resolve("x").resolve("..").resolve("neni.p12")),
                "neexistující: normalizovaná cesta");
    }

    @Test
    void filesArePrivate() throws Exception {
        Path file = dir.resolve("libresdat").resolve("libresdat.properties");
        Config.at(file).addPkcs12(Path.of("/a.p12"));
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
    }

    @Test
    void permissionsFromOlderVersionAreTightened() throws Exception {
        Path file = dir.resolve("libresdat").resolve("libresdat.properties");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "pkcs12.1=/a.p12\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        Files.setPosixFilePermissions(file.getParent(), PosixFilePermissions.fromString("rwxr-xr-x"));
        assertEquals(Set.of("/a.p12"), paths(Config.at(file)));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())));
    }
}
