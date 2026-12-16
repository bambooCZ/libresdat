package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static rocks.mrvik.libresdat.host.HostHarness.call;
import static rocks.mrvik.libresdat.host.HostHarness.hello;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P1-01 a P1-04: podpis jen po potvrzení přesných dat, úklid po skončení. */
class HostSigningTest {

    private static final byte[] DATA = "<?xml version=\"1.0\"?><vstupniZprava>hash</vstupniZprava>"
            .getBytes(StandardCharsets.UTF_8);
    private static final String DATA_B64 = Base64.getEncoder().encodeToString(DATA);

    @TempDir
    static Path directory;
    private static TestCertificates.Identity identity;

    private final FakePrompts prompts = new FakePrompts();
    private final List<JsonNode> messages = new ArrayList<>();
    private Host host;
    /** Certifikát a příznaky stránky, se kterými test vybere identitu. */
    private TestCertificates.Identity selected;
    private int selectFlags = 0;

    @BeforeAll
    static void createIdentity() throws Exception {
        identity = TestCertificates.valid(10);
    }

    /** Host pro stránku origin s vybraným zkušebním certifikátem; vrátí odpovědi na volání. */
    private List<JsonNode> run(String origin) throws Exception {
        messages.add(0, hello(origin));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        host = new Host(new NativeMessaging(new ByteArrayInputStream(HostHarness.frames(messages)), out),
                Client.RELEASE, prompts, Duration.ofHours(1), () -> { });
        host.certStore().selectFrom(TestCertificates.token(List.of(selected != null ? selected : identity), directory),
                selectFlags, null);
        host.run();
        return HostHarness.responses(out.toByteArray());
    }

    private List<JsonNode> run() throws Exception {
        return run("https://sdatt.cnb.cz");
    }

    private static byte[] signature(JsonNode response) {
        return Base64.getDecoder().decode(response.path("outParamsVal").path(0).asText());
    }

    @Test
    void withoutConfirmationNoSignature() throws Exception {
        prompts.confirm(false);
        messages.add(call(1, "IcsxXadesSignDetached", DATA_B64, "zprava.xml"));
        JsonNode r = run().get(0);
        assertEquals(HostException.CANCELLED, r.path("returnVal").asInt());
        assertTrue(r.path("outParamsVal").isEmpty(), "žádný podpis");
        assertEquals(1, prompts.signingRequests.size());
    }

    @Test
    void confirmedSignatureCoversExactlyTheShownBytes() throws Exception {
        prompts.confirm(true);
        messages.add(call(1, "IcsxXadesSignDetached", DATA_B64, "zprava.xml"));
        JsonNode r = run().get(0);
        assertEquals(0, r.path("returnVal").asInt());

        SigningRequest request = prompts.signingRequests.get(0);
        assertArrayEquals(DATA, request.data(), "dialog (a uložení) dostal přesná data ze stránky");
        String sha = HexFormat.ofDelimiter(" ").withUpperCase().formatHex(SigningRequest.sha256(DATA));
        assertEquals(sha, request.dataSha256(), "zobrazený otisk je otisk těch dat");
        assertDoesNotThrow(() -> Signer.verifyDetached(request.data(), signature(r)),
                "podpis sedí právě na ta data");
        byte[] other = Arrays.copyOf(DATA, DATA.length + 1);
        assertThrows(HostException.class, () -> Signer.verifyDetached(other, signature(r)));

        assertEquals("https://sdatt.cnb.cz", request.origin());
        assertEquals("TEST", request.environment());
        assertEquals(identity.cert(), request.cert());
        assertEquals("zprava.xml", request.name());
    }

    @Test
    void productionIsShownAsProduction() throws Exception {
        prompts.confirm(false);
        messages.add(call(1, "IcsxXadesSignDetached", DATA_B64, "zprava.xml"));
        run("https://sdat.cnb.cz");
        assertEquals("PRODUKCE", prompts.signingRequests.get(0).environment());
        assertEquals("https://sdat.cnb.cz", prompts.signingRequests.get(0).origin());
    }

    @Test
    void everySignatureNeedsItsOwnConsent() throws Exception {
        prompts.confirm(true, false);
        messages.add(call(1, "IcsxXadesSignDetached", DATA_B64, "a.xml"));
        messages.add(call(2, "IcsxXadesSignDetached", DATA_B64, "a.xml"));
        messages.add(call(3, "IcsxXadesSignDetached", DATA_B64, "a.xml"));
        List<JsonNode> r = run();
        assertEquals(0, r.get(0).path("returnVal").asInt());
        assertEquals(HostException.CANCELLED, r.get(1).path("returnVal").asInt());
        assertEquals(HostException.CANCELLED, r.get(2).path("returnVal").asInt(), "souhlas se nepamatuje");
        assertEquals(3, prompts.signingRequests.size());
    }

    @Test
    void dataLoadedInPartsIsConfirmedAsAWhole() throws Exception {
        prompts.confirm(true);
        byte[] first = Arrays.copyOfRange(DATA, 0, 9);
        byte[] rest = Arrays.copyOfRange(DATA, 9, DATA.length);
        messages.add(call(1, "IcsxContentLoad", Base64.getEncoder().encodeToString(first)));
        messages.add(call(2, "IcsxContentLoadUpdate", "libresdat-content-1", Base64.getEncoder().encodeToString(rest)));
        messages.add(call(3, "IcsxXadesSignDetached", "libresdat-content-1", ""));
        List<JsonNode> r = run();
        assertEquals(0, r.get(2).path("returnVal").asInt());
        SigningRequest request = prompts.signingRequests.get(0);
        assertArrayEquals(DATA, request.data());
        assertEquals("document", request.name(), "prázdný název je v podpisu i v dialogu „document“");
        assertDoesNotThrow(() -> Signer.verifyDetached(DATA, signature(r.get(2))));
    }

    @Test
    void finalizeForgetsIdentityAndData() throws Exception {
        prompts.confirm(true);
        messages.add(call(1, "IcsxContentLoad", DATA_B64));
        messages.add(call(2, "IcsxFinalizeLibrary"));
        messages.add(call(3, "IcsxGetContent", "libresdat-content-1"));
        messages.add(call(4, "IcsxXadesSignDetached", DATA_B64, "a.xml"));
        messages.add(call(5, "IcsxSignerGetCertificate"));
        List<JsonNode> r = run();
        assertEquals(HostException.NO_CONTENT, r.get(2).path("returnVal").asInt());
        assertEquals(HostException.NO_CERTIFICATE, r.get(3).path("returnVal").asInt());
        assertEquals(HostException.NO_CERTIFICATE, r.get(4).path("returnVal").asInt());
        assertTrue(prompts.signingRequests.isEmpty(), "bez certifikátu se na podpis ani neptá");
    }

    @Test
    void endOfConnectionForgetsIdentity() throws Exception {
        run();
        HostException e = assertThrows(HostException.class, () -> host.certStore().signer());
        assertEquals(HostException.NO_CERTIFICATE, e.code());
    }

    @Test
    void idleHostForgetsIdentityAndEnds() throws Exception {
        PipedOutputStream toHost = new PipedOutputStream();
        PipedInputStream input = new PipedInputStream(toHost, 64 * 1024);
        CountDownLatch ended = new CountDownLatch(1);
        Host idleHost = new Host(new NativeMessaging(input, new ByteArrayOutputStream()), Client.RELEASE,
                prompts, Duration.ofMillis(200), ended::countDown);
        idleHost.certStore().selectFrom(TestCertificates.token(List.of(identity), directory), 0, null);
        Thread running = Thread.ofPlatform().start(() -> {
            try {
                idleHost.run();
            } catch (IOException e) {
                // spojení zavřené testem
            }
        });
        toHost.write(HostHarness.frames(List.of(hello("https://sdatt.cnb.cz"))));
        toHost.flush();
        assertTrue(ended.await(5, TimeUnit.SECONDS), "host po nečinnosti skončil");
        assertThrows(HostException.class, () -> idleHost.certStore().signer());
        toHost.close();
        running.join(5000);
    }
    /** P1-05: řetězec s předponou ID je vždy ID; neznámé ID se nepodepíše jako data. */
    @Test
    void unknownContentIdIsNotSigned() throws Exception {
        prompts.confirm(true);
        messages.add(call(1, "IcsxXadesSignDetached", "libresdat-content-99", "a.xml"));
        JsonNode r = run().get(0);
        assertEquals(HostException.NO_CONTENT, r.path("returnVal").asInt());
        assertTrue(prompts.signingRequests.isEmpty(), "podpisová operace se vůbec nezavolala");
    }

    /** P1-05: base64 striktně, bez konců řádků a znaků navíc. */
    @Test
    void lenientBase64IsRejected() throws Exception {
        prompts.confirm(true, true);
        String wrapped = DATA_B64.substring(0, 20) + "\n" + DATA_B64.substring(20);
        messages.add(call(1, "IcsxXadesSignDetached", wrapped, "a.xml"));
        messages.add(call(2, "IcsxXadesSignDetached", DATA_B64 + "!", "a.xml"));
        List<JsonNode> r = run();
        assertEquals(HostException.BAD_PARAMS, r.get(0).path("returnVal").asInt());
        assertEquals(HostException.BAD_PARAMS, r.get(1).path("returnVal").asInt());
        assertTrue(prompts.signingRequests.isEmpty());
    }

    /** P1-06: příznak stránky IGNORE_TIME_VALIDITY prošlý certifikát nabídne, ale podepsat jím nejde. */
    @Test
    void pageFlagsCannotBypassCheckBeforeSigning() throws Exception {
        Instant now = Instant.now();
        selected = TestCertificates.create(20, now.minus(Duration.ofDays(30)), now.minus(Duration.ofDays(1)),
                org.bouncycastle.asn1.x509.KeyUsage.digitalSignature);
        selectFlags = 16;
        prompts.confirm(true);
        messages.add(call(1, "IcsxXadesSignDetached", DATA_B64, "a.xml"));
        JsonNode r = run().get(0);
        assertEquals(HostException.CERT_NOT_USABLE, r.path("returnVal").asInt());
        assertTrue(prompts.signingRequests.isEmpty(), "na nepoužitelný certifikát se ani neptá");
    }
}
