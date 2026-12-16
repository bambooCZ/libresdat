package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static rocks.mrvik.libresdat.host.HostHarness.call;
import static rocks.mrvik.libresdat.host.HostHarness.hello;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** P1-07: odpovědi stránce bez místních údajů, jen veřejné kódy a pevné texty. */
class PublicErrorTextTest {

    private static final String HOME = System.getProperty("user.home");

    /** Prompts, které selžou jako nefunkční SWT, s cestou a textem výjimky. */
    private static final class BrokenDialogs implements Prompts {
        @Override
        public int chooseIdentity(List<X509Certificate> certificates) {
            throw new Dialogs.Unavailable(new IllegalStateException(HOME + "/.swt/libswt-gtk.so: tajny text"));
        }

        @Override
        public boolean confirmSignature(SigningRequest request) {
            throw new Dialogs.Unavailable(new IllegalStateException(HOME + "/.swt/libswt-gtk.so: tajny text"));
        }
    }

    @Test
    void responsesContainNoLocalDetails() throws Exception {
        List<JsonNode> messages = new ArrayList<>();
        messages.add(hello("https://sdatt.cnb.cz"));
        messages.add(call(1, "GetOsVersion"));
        // Chyby, jejichž výjimky by nesly vstup stránky, cestu nebo text vnořené výjimky.
        messages.add(call(2, "IcsxCertificateLoadUserKeyStoreSN", 0, HOME + "/x;zz", 1));
        messages.add(call(3, "IcsxXadesSignDetached", "není base64 " + HOME, "a.xml"));
        messages.add(call(4, "IcsxCertificateGetValue", "-----BEGIN CERTIFICATE-----\n" + HOME + "\n", 3));
        messages.add(call(5, "IcsxNeexistujici" + HOME.replace("/", "")));
        messages.add(call(6, "IcsxSignerSetCertificate", "nesmysl"));
        for (int code = 9001; code <= 9012; code++) {
            messages.add(call(100 + code, "IcsxGetErrorMessage", code));
            messages.add(call(200 + code, "GetHostErrorString", code));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Host host = new Host(new NativeMessaging(new ByteArrayInputStream(HostHarness.frames(messages)), out),
                Client.RELEASE, new BrokenDialogs(), Duration.ofHours(1), () -> { });
        host.run();
        String all = out.toString(java.nio.charset.StandardCharsets.ISO_8859_1);
        List<JsonNode> responses = HostHarness.responses(out.toByteArray());

        assertEquals("Linux", responses.get(0).path("outParamsVal").path(0).asText(), "bez verze jádra");
        for (JsonNode r : responses) {
            String text = r.path("outParamsVal").toString();
            assertFalse(text.contains(HOME), "domovská cesta v odpovědi: " + text);
            assertFalse(text.contains("tajny text"), "text vnořené výjimky: " + text);
            assertFalse(text.contains("Exception"), "název výjimky: " + text);
            assertFalse(text.contains(".swt"), text);
        }
        assertFalse(all.isEmpty());
    }

    @Test
    void dialogFailureHasOwnPublicCodeWithoutPath() {
        String text = HostException.publicText(HostException.DIALOG_UNAVAILABLE);
        assertFalse(text.contains("/"), text);
        assertFalse(text.contains(HOME), text);
    }
}
