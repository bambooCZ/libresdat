package rocks.mrvik.libresdat.host;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientTest {

    private static final String MANIFESTS = "/home/u/.mozilla/native-messaging-hosts/";

    @Test
    void releasePair() {
        assertEquals(Client.RELEASE, Client.fromArguments(new String[] {
            MANIFESTS + "rocks.mrvik.libresdat.json", "libresdat@mrvik.rocks"}));
    }

    @Test
    void developmentPair() {
        assertEquals(Client.DEVELOPMENT, Client.fromArguments(new String[] {
            MANIFESTS + "rocks.mrvik.libresdat.dev.json", "libresdat-dev@mrvik.rocks"}));
    }

    @Test
    void mismatchedOrUnknownPairIsRejected() {
        // Vývojové rozšíření přes manifest vydání a naopak.
        assertNull(Client.fromArguments(new String[] {MANIFESTS + "rocks.mrvik.libresdat.json", "libresdat-dev@mrvik.rocks"}));
        assertNull(Client.fromArguments(new String[] {MANIFESTS + "rocks.mrvik.libresdat.dev.json", "libresdat@mrvik.rocks"}));
        // Manifest a ID vydání 0.1.8.
        assertNull(Client.fromArguments(new String[] {MANIFESTS + "libresdat.json", "libresdat@libresdat.extension"}));
        assertNull(Client.fromArguments(new String[] {MANIFESTS + "libresdat.json", "libresdat@mrvik.rocks"}));
        assertNull(Client.fromArguments(new String[] {}));
        assertNull(Client.fromArguments(new String[] {MANIFESTS + "rocks.mrvik.libresdat.json"}));
    }

    @Test
    void releaseAcceptsOnlySdat() {
        assertTrue(Client.RELEASE.allows("https://sdat.cnb.cz"));
        assertTrue(Client.RELEASE.allows("https://sdatt.cnb.cz"));
        assertFalse(Client.RELEASE.allows("http://localhost:8765"));
        assertFalse(Client.RELEASE.allows("http://127.0.0.1:8765"));
    }

    @Test
    void environmentByOrigin() {
        assertEquals("PRODUKCE", Client.environment("https://sdat.cnb.cz"));
        assertEquals("TEST", Client.environment("https://sdatt.cnb.cz"));
        assertEquals("TEST", Client.environment("http://localhost:8765"));
    }
}
