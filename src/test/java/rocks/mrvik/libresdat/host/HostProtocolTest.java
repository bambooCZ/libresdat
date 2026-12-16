package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Protokol ICAPKIService přes native messaging: zprávy dovnitř, odpovědi ven. */
class HostProtocolTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private final List<JsonNode> sent = new ArrayList<>();

    private void send(JsonNode message) {
        sent.add(message);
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
        ByteArrayOutputStream in = new ByteArrayOutputStream();
        NativeMessaging framing = new NativeMessaging(new ByteArrayInputStream(new byte[0]), in);
        for (JsonNode m : sent) {
            framing.write(m);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new Host(new NativeMessaging(new ByteArrayInputStream(in.toByteArray()), out)).run();

        NativeMessaging reader = new NativeMessaging(new ByteArrayInputStream(out.toByteArray()),
                OutputStream.nullOutputStream());
        List<JsonNode> responses = new ArrayList<>();
        StringBuilder parts = new StringBuilder();
        JsonNode r;
        while ((r = reader.read()) != null) {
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
}
