package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Protokol ICAPKIService přes native messaging: zprávy dovnitř, odpovědi ven. */
class HostProtocolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final List<JsonNode> sent = new ArrayList<>();
    private final List<JsonNode> hellos = new ArrayList<>();
    private boolean sendHello = true;

    private void send(JsonNode message) {
        sent.add(message);
    }

    private static ObjectNode hello(String origin, String version) {
        ObjectNode msg = MAPPER.createObjectNode();
        msg.put("type", "libresdat-hello");
        msg.put("origin", origin);
        msg.put("extensionVersion", version);
        msg.put("protocol", Version.PROTOCOL);
        return msg;
    }

    private static ObjectNode call(int id, String name, Object... in) {
        ObjectNode function = MAPPER.createObjectNode();
        function.put("name", name);
        ArrayNode values = function.putArray("inParamsVal");
        for (Object o : in) {
            if (o instanceof Integer i) {
                values.add(i);
            } else {
                values.add(String.valueOf(o));
            }
        }
        ObjectNode content = MAPPER.createObjectNode();
        content.put("library", "test");
        content.set("function", function);
        ObjectNode msg = MAPPER.createObjectNode();
        msg.put("type", "call");
        msg.put("id", id);
        msg.put("content", Base64.getEncoder().encodeToString(content.toString().getBytes(StandardCharsets.UTF_8)));
        return msg;
    }

    /** Pošle zprávy hostu a vrátí obsah jeho odpovědí (dekódovaný objekt function podle id). */
    private List<JsonNode> run() throws IOException {
        return run(Client.RELEASE);
    }

    /**
     * Pošle zprávy hostu (napřed úvodní zprávu ze SDAT, pokud ji test nevypnul) a vrátí
     * obsah jeho odpovědí na volání (objekt function s _id). Odpovědi na úvodní zprávu
     * jsou v {@link #hellos}.
     */
    private List<JsonNode> run(Client client) throws IOException {
        if (sendHello) {
            sent.add(0, hello("https://sdatt.cnb.cz", Version.VERSION));
        }
        ByteArrayOutputStream in = new ByteArrayOutputStream();
        NativeMessaging framing = new NativeMessaging(new ByteArrayInputStream(new byte[0]), in);
        for (JsonNode m : sent) {
            framing.write(m);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new Host(new NativeMessaging(new ByteArrayInputStream(in.toByteArray()), out), client).run();

        NativeMessaging reader = new NativeMessaging(new ByteArrayInputStream(out.toByteArray()),
                OutputStream.nullOutputStream());
        List<JsonNode> responses = new ArrayList<>();
        StringBuilder parts = new StringBuilder();
        JsonNode r;
        while ((r = reader.read()) != null) {
            if ("libresdat-hello".equals(r.path("type").asText())) {
                hellos.add(r);
                continue;
            }
            assertEquals("response", r.path("type").asText());
            parts.append(r.path("content").asText());
            if (r.path("number").asInt() == r.path("length").asInt()) {
                JsonNode call = MAPPER.readTree(Base64.getDecoder().decode(parts.toString()));
                ((ObjectNode) call.path("function")).put("_id", r.path("id").asInt());
                responses.add(call.path("function"));
                parts.setLength(0);
            }
        }
        return responses;
    }

    @Test
    void reportsHostVersion() throws IOException {
        send(call(1, "GetNativeHostVersion"));
        List<JsonNode> r = run();
        assertEquals(1, r.size());
        assertEquals(1, r.get(0).path("_id").asInt());
        assertEquals(0, r.get(0).path("returnVal").asInt());
        assertEquals(Version.VERSION, r.get(0).path("outParamsVal").path(0).asText());
    }

    @Test
    void unknownFunctionIsNotImplemented() throws IOException {
        send(call(2, "IcsxNeexistujici"));
        JsonNode r = run().get(0);
        assertEquals(HostException.NOT_IMPLEMENTED, r.path("returnVal").asInt());
    }

    @Test
    void contentRoundTrip() throws IOException {
        String part1 = Base64.getEncoder().encodeToString("první ".getBytes(StandardCharsets.UTF_8));
        send(call(1, "IcsxContentLoad", part1));
        send(call(2, "IcsxContentLoadUpdate", "libresdat-content-1",
                Base64.getEncoder().encodeToString("druhá".getBytes(StandardCharsets.UTF_8))));
        send(call(3, "IcsxGetContent", "libresdat-content-1"));
        List<JsonNode> r = run();
        assertEquals("libresdat-content-1", r.get(0).path("outParamsVal").path(0).asText());
        assertEquals(0, r.get(1).path("returnVal").asInt());
        String stored = r.get(2).path("outParamsVal").path(0).asText();
        assertTrue(stored.startsWith(part1), "obsah začíná první částí");
    }

    @Test
    void appendToUnknownContentFails() throws IOException {
        send(call(1, "IcsxContentLoadUpdate", "libresdat-content-9", "QUJD"));
        assertEquals(HostException.NO_CONTENT, run().get(0).path("returnVal").asInt());
    }

    @Test
    void signingWithoutCertificateFails() throws IOException {
        send(call(1, "IcsxXadesSignDetached", "QUJD", "zprava.xml"));
        assertEquals(HostException.NO_CERTIFICATE, run().get(0).path("returnVal").asInt());
    }

    @Test
    void unreadableCallGetsNoResponseAndHostContinues() throws IOException {
        ObjectNode broken = MAPPER.createObjectNode();
        broken.put("type", "call");
        broken.put("id", 1);
        broken.put("content", "toto není base64 JSON");
        send(broken);
        send(call(2, "GetNativeHostVersion"));
        List<JsonNode> r = run();
        assertEquals(1, r.size());
        assertEquals(2, r.get(0).path("_id").asInt());
    }

    @Test
    void closeDirectiveEndsSession() throws IOException {
        ObjectNode close = MAPPER.createObjectNode();
        close.put("type", "directive");
        close.put("content", "close");
        send(close);
        send(call(1, "GetNativeHostVersion"));
        assertTrue(run().isEmpty(), "po close host nic dalšího nezpracuje");
    }
    @Test
    void helloFromAllowedOriginWithSameVersionIsAccepted() throws IOException {
        send(call(1, "GetNativeHostVersion"));
        List<JsonNode> r = run();
        assertEquals(1, hellos.size());
        assertTrue(hellos.get(0).path("ok").asBoolean());
        assertEquals(Version.VERSION, hellos.get(0).path("hostVersion").asText());
        assertEquals(Version.PROTOCOL, hellos.get(0).path("protocol").asInt());
        assertEquals(1, r.size());
    }

    @Test
    void callWithoutHelloIsNotProcessed() throws IOException {
        sendHello = false;
        send(call(1, "GetNativeHostVersion"));
        assertTrue(run().isEmpty());
        assertTrue(hellos.isEmpty(), "bez úvodní zprávy host neodpoví vůbec");
    }

    @Test
    void helloLaterInSessionDoesNotHelp() throws IOException {
        sendHello = false;
        send(call(1, "GetNativeHostVersion"));
        send(hello("https://sdatt.cnb.cz", Version.VERSION));
        send(call(2, "GetNativeHostVersion"));
        assertTrue(run().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "https://example.com", "http://sdat.cnb.cz", "https://sdat.cnb.cz:8443", "https://sdat.cnb.cz.example.com",
        "http://localhost:8765", "http://127.0.0.1:8765", "", "null",
    })
    void disallowedOriginIsRejected(String origin) throws IOException {
        sendHello = false;
        send(hello(origin, Version.VERSION));
        send(call(1, "GetNativeHostVersion"));
        assertTrue(run().isEmpty());
        assertEquals(1, hellos.size());
        assertFalse(hellos.get(0).path("ok").asBoolean());
    }

    /** Jiné vydání se stejnou verzí protokolu spolupracuje. */
    @Test
    void differentExtensionVersionWithSameProtocolIsAccepted() throws IOException {
        sendHello = false;
        send(hello("https://sdatt.cnb.cz", Version.VERSION + ".1"));
        send(call(1, "GetNativeHostVersion"));
        assertEquals(1, run().size());
        assertTrue(hellos.get(0).path("ok").asBoolean());
    }

    @Test
    void differentProtocolIsRejected() throws IOException {
        sendHello = false;
        ObjectNode msg = hello("https://sdatt.cnb.cz", Version.VERSION);
        msg.put("protocol", Version.PROTOCOL + 1);
        send(msg);
        send(call(1, "GetNativeHostVersion"));
        assertTrue(run().isEmpty());
        assertFalse(hellos.get(0).path("ok").asBoolean());
        assertEquals(Version.PROTOCOL, hellos.get(0).path("protocol").asInt(), "host řekne svou verzi");
    }

    /** Rozšíření 0.1.11 a starší verzi protokolu neposílá (P1-11: nový host ho odmítne). */
    @ParameterizedTest
    @ValueSource(strings = {"chybí", "text", "desetinné"})
    void extensionWithoutProtocolIsRejected(String variant) throws IOException {
        sendHello = false;
        ObjectNode msg = hello("https://sdatt.cnb.cz", Version.VERSION);
        switch (variant) {
            case "chybí" -> msg.remove("protocol");
            case "text" -> msg.put("protocol", String.valueOf(Version.PROTOCOL));
            default -> msg.put("protocol", Version.PROTOCOL + 0.5);
        }
        send(msg);
        send(call(1, "GetNativeHostVersion"));
        assertTrue(run().isEmpty());
        assertFalse(hellos.get(0).path("ok").asBoolean());
    }

    @Test
    void developmentClientAcceptsTestPage() throws IOException {
        sendHello = false;
        send(hello("http://localhost:8765", Version.VERSION));
        send(call(1, "GetNativeHostVersion"));
        assertEquals(1, run(Client.DEVELOPMENT).size());
        assertTrue(hellos.get(0).path("ok").asBoolean());
    }
}
