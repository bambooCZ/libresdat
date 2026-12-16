package rocks.mrvik.libresdat.host;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignerTest {

    private static final byte[] DATA = "<?xml version=\"1.0\"?><zprava>zkušební data</zprava>"
            .getBytes(StandardCharsets.UTF_8);

    @TempDir
    static Path directory;

    private static CertStore.Entry signer;
    private static byte[] signature;

    @BeforeAll
    static void sign() throws Exception {
        signer = TestCertificates.signer(TestCertificates.valid(1), directory);
        signature = Signer.xadesDetached(signer, DATA, "vstupni-zprava.xml");
    }

    @Test
    void signatureVerifiesAgainstSignedData() {
        assertDoesNotThrow(() -> Signer.verifyDetached(DATA, signature));
    }

    @Test
    void changedDataIsRejected() {
        byte[] changed = DATA.clone();
        changed[changed.length - 3] ^= 1;
        HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(changed, signature));
        assertEquals(HostException.VERIFY_FAILED, e.code());
    }

    @Test
    void changedSignatureIsRejected() {
        String xml = new String(signature, StandardCharsets.UTF_8);
        int at = xml.indexOf("<ds:SignatureValue");
        int value = xml.indexOf('>', at) + 1;
        char c = xml.charAt(value);
        byte[] changed = (xml.substring(0, value) + (c == 'A' ? 'B' : 'A') + xml.substring(value + 1))
                .getBytes(StandardCharsets.UTF_8);
        HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, changed));
        assertEquals(HostException.VERIFY_FAILED, e.code());
    }

    @Test
    void notASignatureIsRejected() {
        byte[] xml = "<zprava/>".getBytes(StandardCharsets.UTF_8);
        HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, xml));
        assertEquals(HostException.VERIFY_FAILED, e.code());
    }

    /** Parametry, které ČNB požaduje: XAdES Baseline-B, detached, SHA-256. */
    @Test
    void signatureHasParametersRequiredBySdat() {
        String xml = new String(signature, StandardCharsets.UTF_8);
        assertTrue(xml.contains("URI=\"vstupni-zprava.xml\""), "reference na oddělená data podle názvu");
        assertTrue(xml.contains("http://www.w3.org/2001/04/xmlenc#sha256"), "digest SHA-256");
        assertTrue(xml.contains("SignedProperties"), "XAdES SignedProperties");
        assertTrue(xml.contains("SigningCertificate"), "XAdES SigningCertificate");
        assertTrue(!xml.contains("zkušební data"), "data nejsou v podpisu (detached)");
    }
}
