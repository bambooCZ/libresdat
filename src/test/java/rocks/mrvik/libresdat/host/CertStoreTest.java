package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import eu.europa.esig.dss.token.SignatureTokenConnection;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigInteger;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P1-04: stránka dostane jen certifikát, který vybral uživatel. */
class CertStoreTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    static Path directory;
    private static TestCertificates.Identity first;
    private static TestCertificates.Identity second;
    private static SignatureTokenConnection both;

    private final FakePrompts prompts = new FakePrompts();
    private CertStore store;

    @BeforeAll
    static void createIdentities() throws Exception {
        first = TestCertificates.valid(101);
        second = TestCertificates.valid(102);
        both = TestCertificates.token(List.of(first, second), directory);
    }

    @BeforeEach
    void newStore() {
        store = new CertStore(prompts);
    }

    private List<String> pemsShownToPage() throws Exception {
        JsonNode list = MAPPER.readTree(store.listJson(MAPPER, "{}"));
        return list.path("Certificates").findValuesAsText("X509PEM");
    }

    @Test
    void pageSeesOnlyTheChosenCertificate() throws Exception {
        prompts.identityChoice = 1;
        assertEquals(1, store.selectFrom(both, 0, null));
        assertEquals(1, prompts.identityPrompts.size());
        assertEquals(2, prompts.identityPrompts.get(0).size(), "uživatel vybírá ze dvou");

        String chosen = CertInfo.toPem(second.cert());
        assertEquals(List.of(chosen), pemsShownToPage());
        assertEquals(chosen, store.pemAt(0));
        assertThrows(HostException.class, () -> store.pemAt(1));
        assertThrows(HostException.class, () -> store.selectSigner(CertInfo.toPem(first.cert())),
                "nevybraný certifikát nejde nastavit ani podle PEM");
        assertEquals(second.cert(), store.signer().cert());
    }

    @Test
    void cancelledChoiceLeavesNothing() throws Exception {
        prompts.identityChoice = 1;
        store.selectFrom(both, 0, null);
        prompts.identityChoice = -1;
        store.close();
        HostException e = assertThrows(HostException.class, () -> store.selectFrom(both, 0, null));
        assertEquals(HostException.CANCELLED, e.code());
        assertTrue(pemsShownToPage().isEmpty());
        assertThrows(HostException.class, () -> store.signer());
    }

    @Test
    void sameFilterKeepsTheChoiceWithoutAsking() throws Exception {
        prompts.identityChoice = 1;
        store.selectFrom(both, 0, null);
        store.selectFrom(both, 0, null);
        assertEquals(1, prompts.identityPrompts.size());
        assertEquals(second.cert(), store.signer().cert());
    }

    @Test
    void filterExcludingTheChoiceDropsIt() throws Exception {
        prompts.identityChoice = 1;
        store.selectFrom(both, 0, null);
        Set<BigInteger> onlyFirst = Set.of(first.cert().getSerialNumber());
        assertEquals(1, store.selectFrom(both, 0, onlyFirst));
        assertEquals(first.cert(), store.signer().cert(), "starý výběr neprošel filtrem, nepokračuje se s ním");
        assertEquals(List.of(CertInfo.toPem(first.cert())), pemsShownToPage());
    }

    @Test
    void nothingMatchingLeavesNothing() throws Exception {
        prompts.identityChoice = 1;
        store.selectFrom(both, 0, null);
        assertEquals(0, store.selectFrom(both, 0, Set.of(BigInteger.valueOf(999))));
        assertTrue(pemsShownToPage().isEmpty());
        assertThrows(HostException.class, () -> store.signer());
    }

    @Test
    void singleCertificateNeedsNoChoice() throws Exception {
        SignatureTokenConnection one = TestCertificates.token(List.of(first), directory);
        assertEquals(1, store.selectFrom(one, 0, null));
        assertTrue(prompts.identityPrompts.isEmpty());
        assertEquals(first.cert(), store.signer().cert());
    }

    @Test
    void closeForgetsEverything() throws Exception {
        prompts.identityChoice = 0;
        store.selectFrom(both, 0, null);
        store.close();
        assertTrue(pemsShownToPage().isEmpty());
        assertThrows(HostException.class, () -> store.signer());
    }
}
