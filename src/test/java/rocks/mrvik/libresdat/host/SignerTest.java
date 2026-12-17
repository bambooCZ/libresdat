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

    /** Jméno dokumentu se znaky, které se v URI zapisují zvlášť (P2-02). */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {
            "vykaz+1.xml", "výkaz 2026.xml", "a%b.xml", "x&y.xml", "dotaz?.xml", "a#b.xml"})
    void unusualDocumentNamesVerify(String name) throws Exception {
        byte[] sig = Signer.xadesDetached(signer, DATA, name);
        assertDoesNotThrow(() -> Signer.verifyDetached(DATA, sig), name);
    }

    /** Dva podpisy v jednom dokumentu se odmítnou, i když každý sám o sobě sedí. */
    @Test
    void twoSignaturesAreRejected() {
        String one = new String(signature, StandardCharsets.UTF_8).replaceFirst("^<\\?xml[^>]*\\?>", "");
        byte[] two = ("<obal>" + one + one + "</obal>").getBytes(StandardCharsets.UTF_8);
        HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, two));
        assertTrue(e.getMessage().contains("právě jeden podpis"), e.getMessage());
    }

    /** Druhá reference na data: podpis by pokrýval i něco jiného než dodaná data. */
    @Test
    void secondDataReferenceIsRejected() {
        String xml = new String(signature, StandardCharsets.UTF_8);
        int start = xml.indexOf("<ds:Reference");
        int end = xml.indexOf("</ds:Reference>", start) + "</ds:Reference>".length();
        String ref = xml.substring(start, end);
        byte[] changed = xml.replace(ref, ref + ref.replace("vstupni-zprava.xml", "jina-data.xml"))
                .getBytes(StandardCharsets.UTF_8);
        HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, changed));
        assertTrue(e.getMessage().contains("právě jednu referenci"), e.getMessage());
    }

    /** Reference na obsah uvnitř dokumentu místo na oddělená data. */
    @Test
    void referenceInsideDocumentIsRejected() {
        byte[] changed = new String(signature, StandardCharsets.UTF_8)
                .replace("URI=\"vstupni-zprava.xml\"", "URI=\"#vnitrni\"").getBytes(StandardCharsets.UTF_8);
        HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, changed));
        assertTrue(e.getMessage().contains("uvnitř dokumentu"), e.getMessage());
    }

    /** DOCTYPE s vnější entitou se odmítne a nic se nestahuje. */
    @Test
    void doctypeIsRejectedWithoutFetching() throws Exception {
        try (Server server = new Server()) {
            String xml = new String(signature, StandardCharsets.UTF_8).replaceFirst("^<\\?xml[^>]*\\?>", "");
            byte[] evil = ("<!DOCTYPE ds:Signature [<!ENTITY e SYSTEM \"" + server.url("entita") + "\">]>" + xml)
                    .getBytes(StandardCharsets.UTF_8);
            HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, evil));
            assertEquals(HostException.VERIFY_FAILED, e.code());
            assertEquals(0, server.requests(), "host nesmí nic stahovat");
        }
    }

    /** Reference s adresou HTTP: ověří se proti dodaným datům, nic se nestahuje. */
    @Test
    void httpReferenceIsNotFetched() throws Exception {
        try (Server server = new Server()) {
            byte[] sig = Signer.xadesDetached(signer, DATA, server.url("data.xml"));
            assertDoesNotThrow(() -> Signer.verifyDetached(DATA, sig));
            byte[] changed = DATA.clone();
            changed[changed.length - 3] ^= 1;
            assertThrows(HostException.class, () -> Signer.verifyDetached(changed, sig));
            assertEquals(0, server.requests(), "host nesmí nic stahovat");
        }
    }

    /** Místní HTTP server, který počítá požadavky. */
    private static final class Server implements AutoCloseable {
        private final com.sun.net.httpserver.HttpServer http;
        private final java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();

        Server() throws java.io.IOException {
            http = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            http.createContext("/", exchange -> {
                count.incrementAndGet();
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            });
            http.start();
        }

        String url(String path) {
            return "http://127.0.0.1:" + http.getAddress().getPort() + "/" + path;
        }

        int requests() {
            return count.get();
        }

        @Override
        public void close() {
            http.stop(0);
        }
    }

    /** Druhé SignedInfo v podpisu (P2-15). */
    @Test
    void secondSignedInfoIsRejected() {
        String xml = new String(signature, StandardCharsets.UTF_8);
        int start = xml.indexOf("<ds:SignedInfo");
        int end = xml.indexOf("</ds:SignedInfo>", start) + "</ds:SignedInfo>".length();
        byte[] changed = (xml.substring(0, end) + xml.substring(start, end) + xml.substring(end))
                .getBytes(StandardCharsets.UTF_8);
        HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, changed));
        assertTrue(e.getMessage().contains("právě jedno SignedInfo"), e.getMessage());
    }

    /** Reference na SignedProperties musí mířit na SignedProperties tohoto podpisu (P2-15). */
    @Test
    void signedPropertiesReferenceMustHitSignedProperties() {
        String xml = new String(signature, StandardCharsets.UTF_8);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("Type=\"http://uri.etsi.org/01903#SignedProperties\" URI=\"#([^\"]+)\"").matcher(xml);
        if (!m.find()) {
            m = java.util.regex.Pattern.compile("URI=\"#([^\"]+)\"[^>]*Type=\"http://uri.etsi.org/01903#SignedProperties\"")
                    .matcher(xml);
            assertTrue(m.find(), "podpis má referenci na SignedProperties");
        }
        String id = m.group(1);
        byte[] wrongTarget = xml.replace("URI=\"#" + id + "\"", "URI=\"#jine-id\"").getBytes(StandardCharsets.UTF_8);
        HostException e = assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, wrongTarget));
        assertTrue(e.getMessage().contains("SignedProperties"), e.getMessage());
        // Reference bez typu SignedProperties na vnitřní obsah se odmítne jinde (uvnitř dokumentu).
        byte[] noProperties = xml.replace("Type=\"http://uri.etsi.org/01903#SignedProperties\"", "")
                .getBytes(StandardCharsets.UTF_8);
        assertThrows(HostException.class, () -> Signer.verifyDetached(DATA, noProperties));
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
