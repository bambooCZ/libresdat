package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class NativeMessagingTest {

    private static byte[] frame(String json) {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        int n = body.length;
        byte[] out = new byte[4 + n];
        out[0] = (byte) n;
        out[1] = (byte) (n >>> 8);
        out[2] = (byte) (n >>> 16);
        out[3] = (byte) (n >>> 24);
        System.arraycopy(body, 0, out, 4, n);
        return out;
    }

    private static NativeMessaging reading(byte[] input) {
        return new NativeMessaging(new ByteArrayInputStream(input), OutputStream.nullOutputStream());
    }

    @Test
    void readsFramedMessage() throws IOException {
        JsonNode msg = reading(frame("{\"type\":\"call\",\"id\":7}")).read();
        assertEquals("call", msg.path("type").asText());
        assertEquals(7, msg.path("id").asInt());
    }

    @Test
    void returnsNullWhenBrowserClosesPipe() throws IOException {
        assertNull(reading(new byte[0]).read());
    }

    @Test
    void rejectsTruncatedHeader() {
        assertThrows(EOFException.class, () -> reading(new byte[] {1, 0}).read());
    }

    @Test
    void rejectsTruncatedBody() {
        byte[] full = frame("{\"type\":\"call\"}");
        byte[] cut = java.util.Arrays.copyOf(full, full.length - 3);
        assertThrows(EOFException.class, () -> reading(cut).read());
    }

    @Test
    void rejectsNegativeLength() {
        InputStream in = new ByteArrayInputStream(new byte[] {(byte) 0xff, (byte) 0xff, (byte) 0xff, (byte) 0xff});
        assertThrows(IOException.class, () -> new NativeMessaging(in, OutputStream.nullOutputStream()).read());
    }

    @Test
    void writesLittleEndianLengthAndJson() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NativeMessaging channel = new NativeMessaging(new ByteArrayInputStream(new byte[0]), out);
        channel.write(channel.mapper().createObjectNode().put("type", "response"));
        assertArrayEquals(frame("{\"type\":\"response\"}"), out.toByteArray());
    }

    @Test
    void refusesMessageOverBrowserLimit() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        NativeMessaging channel = new NativeMessaging(new ByteArrayInputStream(new byte[0]), out);
        String big = "x".repeat(NativeMessaging.MAX_OUTGOING);
        assertThrows(IOException.class, () -> channel.write(channel.mapper().createObjectNode().put("content", big)));
        assertEquals(0, out.size());
    }
}
