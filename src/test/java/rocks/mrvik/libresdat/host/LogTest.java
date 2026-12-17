package rocks.mrvik.libresdat.host;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Log (P2-04): oprávnění, rotace, názvy ze stránky jen ze slovníku. */
class LogTest {

    private final Path file = Log.stateDir().resolve(Log.FILE_NAME);

    @Test
    void logIsPrivate() throws Exception {
        Log.info("test oprávnění");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.getParent())));
    }

    @Test
    void bigLogIsRotated() throws Exception {
        Log.info("před rotací");
        Files.write(file, new byte[1024 * 1024 + 1], java.nio.file.StandardOpenOption.APPEND);
        Log.info("po rotaci");
        Path old = file.resolveSibling(Log.FILE_NAME + ".1");
        assertTrue(Files.size(old) > 1024 * 1024, "starý log přesunutý na .1");
        assertTrue(Files.size(file) < 1024, "nový log začíná znovu");
        assertTrue(Files.readString(file).contains("po rotaci"));
    }

    @Test
    void namesFromPageOnlyFromVocabulary() {
        Set<String> vocabulary = Set.of("IcsxGetAbout");
        assertEquals("IcsxGetAbout", Log.known("IcsxGetAbout", vocabulary));
        assertEquals("(neznámý název, 14 znaků)", Log.known("IcsxNovaFunkce", vocabulary), "ani tvar jména funkce I.CA");
        String hidden = Log.known("Jan Novák, rodné číslo", vocabulary);
        assertFalse(hidden.contains("Novák"), hidden);
        assertEquals("(neznámý název, 22 znaků)", hidden);
        assertFalse(Log.known("Icsx<script>", vocabulary).contains("Icsx"), "jen ze slovníku");
    }
}
