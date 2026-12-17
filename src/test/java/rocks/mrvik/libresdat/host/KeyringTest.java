package rocks.mrvik.libresdat.host;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Klíčenka s náhradním secret-tool (P2-04): časový limit a ověřené mazání. */
class KeyringTest {

    @TempDir
    Path dir;

    private String savedTool;
    private String savedGdbus;
    private long savedTimeout;

    @BeforeEach
    void save() {
        savedTool = Keyring.tool;
        savedGdbus = Keyring.gdbus;
        savedTimeout = Keyring.timeoutSeconds;
    }

    @AfterEach
    void restore() {
        Keyring.tool = savedTool;
        Keyring.gdbus = savedGdbus;
        Keyring.timeoutSeconds = savedTimeout;
    }

    /** Náhradní secret-tool: heslo v souboru store, clear ho smaže, jen když může. */
    private void fakeTool(boolean clearWorks) throws Exception {
        Path store = dir.resolve("store");
        Path tool = dir.resolve("secret-tool");
        Files.writeString(tool, "#!/bin/sh\n"
                + "case $1 in\n"
                + "  store) cat > '" + store + "' ;;\n"
                + "  lookup) [ -s '" + store + "' ] && cat '" + store + "' ;;\n"
                + "  clear) " + (clearWorks ? "rm -f '" + store + "'" : "true") + " ;;\n"
                + "esac\n");
        Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwx------"));
        Keyring.tool = tool.toString();
        fakeGdbus("[ -s '" + store + "' ] && echo \"([objectpath '/org/freedesktop/secrets/collection/login/1'], @ao [])\""
                + " || echo '(@ao [], @ao [])'");
    }

    /** Náhradní gdbus (SearchItems) s daným tělem skriptu. */
    private void fakeGdbus(String body) throws Exception {
        Path gdbus = dir.resolve("gdbus");
        Files.writeString(gdbus, "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(gdbus, PosixFilePermissions.fromString("rwx------"));
        Keyring.gdbus = gdbus.toString();
    }

    @Test
    void storeLookupClear() throws Exception {
        fakeTool(true);
        assertTrue(Keyring.store("/a.p12", "test", "heslo".toCharArray()));
        assertArrayEquals("heslo".toCharArray(), Keyring.lookup("/a.p12"));
        assertEquals(Keyring.Presence.ABSENT, Keyring.clear("/a.p12"));
        assertNull(Keyring.lookup("/a.p12"));
    }

    @Test
    void failedClearIsReported() throws Exception {
        fakeTool(false);
        Keyring.store("/a.p12", "test", "heslo".toCharArray());
        assertEquals(Keyring.Presence.FOUND, Keyring.clear("/a.p12"), "heslo v klíčence zůstalo");
    }

    @Test
    void clearWithNothingStoredSucceeds() throws Exception {
        fakeTool(false);
        assertEquals(Keyring.Presence.ABSENT, Keyring.clear("/a.p12"));
    }

    /** Ověření selže (klíčenka nedostupná): nelze ověřit, ne falešný úspěch (P2-12). */
    @Test
    void unverifiableClearIsReported() throws Exception {
        fakeTool(true);
        Keyring.store("/a.p12", "test", "heslo".toCharArray());
        fakeGdbus("echo 'Error connecting: Could not connect' >&2; exit 1");
        assertEquals(Keyring.Presence.UNKNOWN, Keyring.clear("/a.p12"));
        fakeGdbus("echo 'nečekaný výstup'");
        assertEquals(Keyring.Presence.UNKNOWN, Keyring.clear("/a.p12"));
        Keyring.gdbus = null;
        assertEquals(Keyring.Presence.UNKNOWN, Keyring.clear("/a.p12"), "bez gdbus");
    }

    /** Bez secret-tool se nemaže, ale ověří: nalezené heslo i nemožnost ověření se ohlásí (N5). */
    @Test
    void clearWithoutSecretToolStillVerifies() throws Exception {
        Keyring.tool = null;
        fakeGdbus("echo \"([objectpath '/org/freedesktop/secrets/collection/login/1'], @ao [])\"");
        assertEquals(Keyring.Presence.FOUND, Keyring.clear("/a.p12"), "heslo v klíčence zůstalo");
        fakeGdbus("echo '(@ao [], @ao [])'");
        assertEquals(Keyring.Presence.ABSENT, Keyring.clear("/a.p12"));
        fakeGdbus("exit 1");
        assertEquals(Keyring.Presence.UNKNOWN, Keyring.clear("/a.p12"));
        Keyring.gdbus = null;
        assertEquals(Keyring.Presence.UNKNOWN, Keyring.clear("/a.p12"), "bez secret-tool i gdbus");
    }

    /** Smazání i ověření mají jeden společný limit. */
    @Test
    void clearAndVerifyShareOneTimeout() throws Exception {
        Path tool = dir.resolve("secret-tool");
        Files.writeString(tool, "#!/bin/sh\nexec sleep 60\n");
        Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwx------"));
        Keyring.tool = tool.toString();
        fakeGdbus("exec sleep 60");
        Keyring.timeoutSeconds = 2;
        long start = System.nanoTime();
        assertEquals(Keyring.Presence.UNKNOWN, Keyring.clear("/a.p12"));
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;
        assertTrue(seconds < 4, "smazání i ověření dohromady do limitu, trvalo " + seconds + " s");
    }

    @Test
    void gvariantStringIsQuoted() {
        assertEquals("'/a b/it\\'s\\\\x.p12'", Keyring.gvariantString("/a b/it's\\x.p12"));
    }

    @Test
    void hangingKeyringTimesOut() throws Exception {
        Path tool = dir.resolve("secret-tool");
        Files.writeString(tool, "#!/bin/sh\nexec sleep 60\n");
        Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwx------"));
        Keyring.tool = tool.toString();
        Keyring.timeoutSeconds = 1;
        long start = System.nanoTime();
        assertNull(Keyring.lookup("/a.p12"));
        assertFalse(Keyring.store("/a.p12", "test", "heslo".toCharArray()));
        long seconds = (System.nanoTime() - start) / 1_000_000_000L;
        assertTrue(seconds < 10, "obě volání skončila do limitu, trvala " + seconds + " s");
    }

    @Test
    void manualCommandQuotesPath() {
        assertTrue(Keyring.manualClearCommand("/a b/it's.p12")
                .endsWith("source '/a b/it'\\''s.p12'"));
    }
}
