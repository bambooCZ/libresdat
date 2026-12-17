package rocks.mrvik.libresdat.host;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Klíčenka s náhradním secret-tool (P2-04): časový limit a ověřené mazání. */
class KeyringTest {

    @TempDir
    Path dir;

    private String savedTool;
    private long savedTimeout;

    @BeforeEach
    void save() {
        savedTool = Keyring.tool;
        savedTimeout = Keyring.timeoutSeconds;
    }

    @AfterEach
    void restore() {
        Keyring.tool = savedTool;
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
    }

    @Test
    void storeLookupClear() throws Exception {
        fakeTool(true);
        assertTrue(Keyring.store("/a.p12", "test", "heslo".toCharArray()));
        assertArrayEquals("heslo".toCharArray(), Keyring.lookup("/a.p12"));
        assertTrue(Keyring.clear("/a.p12"));
        assertNull(Keyring.lookup("/a.p12"));
    }

    @Test
    void failedClearIsReported() throws Exception {
        fakeTool(false);
        Keyring.store("/a.p12", "test", "heslo".toCharArray());
        assertFalse(Keyring.clear("/a.p12"), "heslo v klíčence zůstalo");
    }

    @Test
    void clearWithNothingStoredSucceeds() throws Exception {
        fakeTool(false);
        assertTrue(Keyring.clear("/a.p12"));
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
