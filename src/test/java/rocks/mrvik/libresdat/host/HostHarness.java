package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/** Zprávy pro host a čtení jeho odpovědí, jak je posílá rozšíření. */
final class HostHarness {

    static final ObjectMapper MAPPER = new ObjectMapper();

    private HostHarness() {
    }

    static ObjectNode hello(String origin) {
        ObjectNode msg = MAPPER.createObjectNode();
        msg.put("type", "libresdat-hello");
        msg.put("origin", origin);
        msg.put("extensionVersion", Version.VERSION);
        msg.put("protocol", Version.PROTOCOL);
        return msg;
    }

    static ObjectNode call(int id, String name, Object... in) {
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

    static byte[] frames(List<JsonNode> messages) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NativeMessaging framing = new NativeMessaging(new ByteArrayInputStream(new byte[0]), bytes);
        for (JsonNode m : messages) {
            framing.write(m);
        }
        return bytes.toByteArray();
    }

    /** Odpovědi na volání (objekt function s doplněným _id); úvodní odpověď přeskočí. */
    static List<JsonNode> responses(byte[] output) throws IOException {
        NativeMessaging reader = new NativeMessaging(new ByteArrayInputStream(output), OutputStream.nullOutputStream());
        List<JsonNode> responses = new ArrayList<>();
        StringBuilder parts = new StringBuilder();
        JsonNode r;
        while ((r = reader.read()) != null) {
            if (!"response".equals(r.path("type").asText())) {
                continue;
            }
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
}
