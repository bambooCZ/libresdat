package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Rámcování native messaging: každá zpráva je 32bitová délka (nativní pořadí bajtů,
 * na x86/ARM little-endian) následovaná JSON v UTF-8.
 */
final class NativeMessaging {

    /** Prohlížeč nepřijme od hostu zprávu větší než 1 MiB. */
    static final int MAX_OUTGOING = 1024 * 1024;
    /** Ochrana proti nesmyslné délce na vstupu. */
    private static final int MAX_INCOMING = 256 * 1024 * 1024;

    private final InputStream in;
    private final OutputStream out;
    private final ObjectMapper mapper = new ObjectMapper();

    NativeMessaging(InputStream in, OutputStream out) {
        this.in = in;
        this.out = out;
    }

    ObjectMapper mapper() {
        return mapper;
    }

    /** Přečte další zprávu; vrátí null, když prohlížeč zavřel spojení. */
    JsonNode read() throws IOException {
        byte[] header = new byte[4];
        int got = in.readNBytes(header, 0, 4);
        if (got == 0) {
            return null;
        }
        if (got < 4) {
            throw new EOFException("Neúplná hlavička zprávy");
        }
        int length = (header[0] & 0xff)
                | (header[1] & 0xff) << 8
                | (header[2] & 0xff) << 16
                | (header[3] & 0xff) << 24;
        if (length < 0 || length > MAX_INCOMING) {
            throw new IOException("Neplatná délka zprávy: " + length);
        }
        byte[] body = in.readNBytes(length);
        if (body.length < length) {
            throw new EOFException("Neúplná zpráva");
        }
        return mapper.readTree(body);
    }

    synchronized void write(JsonNode message) throws IOException {
        byte[] body = mapper.writeValueAsBytes(message);
        if (body.length > MAX_OUTGOING) {
            throw new IOException("Zpráva pro prohlížeč je příliš velká: " + body.length);
        }
        int n = body.length;
        out.write(new byte[] {(byte) n, (byte) (n >>> 8), (byte) (n >>> 16), (byte) (n >>> 24)});
        out.write(body);
        out.flush();
    }
}
