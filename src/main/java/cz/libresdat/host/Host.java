package cz.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Implementace protokolu, kterým s nativní aplikací mluví stránky postavené na knihovně
 * ICAPKIService.js / ICAClientSign.js (např. SDAT ČNB).
 *
 * <p>Zpráva {@code {type:"call", id, content}} nese v {@code content} base64 JSON
 * {@code {library, function:{name, inParams, inParamsVal, outParams}}}. Odpověď je tentýž objekt
 * doplněný o {@code function.returnVal} (0 = OK) a {@code function.outParamsVal}, zakódovaný do
 * base64 a rozdělený do zpráv {@code {type:"response", id, length, number, content}}.
 */
final class Host {

    /**
     * Stránka z této cesty regulárním výrazem {@code .*(PKIService).*?(\\|/)} odvozuje cestu
     * k logu, kterou nám pak pošle zpět. Musí tedy obsahovat „PKIService/“; jinak se nikde nepoužije.
     */
    private static final String VIRTUAL_LIBRARY_DIR = "/usr/lib/libresdat/PKIService/lib/";

    /** Kolik znaků base64 poslat v jedné zprávě (s rezervou pod limitem 1 MiB). */
    private static final int CHUNK = 512 * 1024;

    private final NativeMessaging channel;
    private final CertStore certStore = new CertStore();
    private final ContentStore contents = new ContentStore();
    private final Map<Integer, String> errorMessages = new HashMap<>();

    Host(NativeMessaging channel) {
        this.channel = channel;
    }

    void run() throws IOException {
        JsonNode msg;
        while ((msg = channel.read()) != null) {
            String type = msg.path("type").asText();
            switch (type) {
                case "call":
                    handleCall(msg);
                    break;
                case "confirm":
                    // Potvrzení přijetí části odpovědi; nic dalšího nepotřebujeme.
                    break;
                case "directive":
                    if ("close".equals(msg.path("content").asText())) {
                        Log.info("Prohlížeč požádal o ukončení");
                        return;
                    }
                    Log.info("Ignoruji direktivu: " + msg.path("content"));
                    break;
                default:
                    Log.warn("Neznámý typ zprávy: " + type);
            }
        }
    }

    private void handleCall(JsonNode msg) throws IOException {
        JsonNode id = msg.get("id");
        ObjectNode call;
        try {
            byte[] json = Base64.getDecoder().decode(msg.path("content").asText());
            call = (ObjectNode) channel.mapper().readTree(json);
        } catch (RuntimeException | IOException e) {
            Log.error("Nečitelná zpráva typu call", e);
            return;
        }
        ObjectNode function = (ObjectNode) call.path("function");
        String name = function.path("name").asText();
        JsonNode in = function.path("inParamsVal");
        Log.info("→ " + name + describeParams(in));

        int code = 0;
        List<Object> out = new ArrayList<>();
        try {
            dispatch(name, in, out);
        } catch (HostException e) {
            code = e.code();
            errorMessages.put(code, e.getMessage());
            if (e.expected()) {
                Log.info(name + ": " + e.getMessage());
            } else if (e.getCause() != null) {
                Log.error(name + " selhalo: " + e.getMessage(), e.getCause());
            } else {
                Log.warn(name + " selhalo: " + e.getMessage());
            }
        } catch (RuntimeException e) {
            code = HostException.GENERAL;
            errorMessages.put(code, "Neočekávaná chyba: " + e);
            Log.error(name + " selhalo neočekávanou chybou", e);
        } catch (Dialogs.Unavailable | LinkageError e) {
            // LinkageError: chybí swt.jar nebo jeho nativní knihovny, třída Dialogs se nenačetla.
            code = HostException.GENERAL;
            String message = e instanceof Dialogs.Unavailable ? e.getMessage() : Dialogs.Unavailable.message(e);
            errorMessages.put(code, message);
            Log.error(name + " selhalo: " + message, e);
        }

        function.put("returnVal", code);
        ArrayNode outVals = function.putArray("outParamsVal");
        for (Object o : out) {
            if (o instanceof Integer) {
                outVals.add((Integer) o);
            } else {
                outVals.add(String.valueOf(o));
            }
        }
        Log.info("← " + name + " = " + code);
        sendResponse(id, call);
    }

    private void dispatch(String name, JsonNode in, List<Object> out) throws HostException {
        switch (name) {
            // --- hostitel a knihovna ---
            case "InitHost":
            case "IcsxInitializeLibrary":
            case "IcsxFinalizeLibrary":
            case "IcsxLogClear":
                return;
            case "LoadLibrary":
                out.add(VIRTUAL_LIBRARY_DIR);
                return;
            case "GetNativeHostVersion":
                out.add(Version.VERSION);
                return;
            case "GetOsVersion":
                out.add("Linux " + System.getProperty("os.version"));
                return;
            case "IcsxGetAbout":
                out.add("LibreSDAT " + Version.VERSION);
                return;
            case "IcsxGetErrorMessage":
            case "GetHostErrorString":
                out.add(errorMessage(in.path(0).asInt()));
                return;

            // --- certifikáty ---
            case "IcsxCertificateLoadUserKeyStore":
                out.add(certStore.load(in.path(0).asInt() == 1, flags(in.path(2)), null));
                return;
            case "IcsxCertificateLoadUserKeyStoreJSON":
                out.add(certStore.load(in.path(0).asInt() == 1, flags(in.path(3)), null));
                return;
            case "IcsxCertificateLoadUserKeyStoreSN":
                out.add(certStore.load(in.path(0).asInt() == 1, 0,
                        CertStore.parseSerials(in.path(1).asText(), in.path(2).asInt() == 1)));
                return;
            case "IcsxCertificateLoadAndListUserKeyStoreJSON":
                certStore.load(in.path(0).asInt() == 1, flags(in.path(3)), null);
                out.add(certStore.listJson(channel.mapper(), in.path(1).asText("{}")));
                return;
            case "IcsxCertificateEnumerateStore":
                out.add(certStore.pemAt(in.path(0).asInt()));
                return;
            case "IcsxCertificateGetValue":
                out.add(CertInfo.value(CertInfo.parsePem(in.path(0).asText()), in.path(1).asInt()));
                return;
            case "IcsxSignerSetCertificate":
                certStore.selectSigner(in.path(0).asText());
                return;
            case "IcsxSignerGetCertificate":
                out.add(certStore.signerPem());
                return;

            // --- obsah ---
            case "IcsxContentLoad":
            case "IcsxContentLoadJSON":
                out.add(contents.load(in.path(0).asText()));
                return;
            case "IcsxContentLoadUpdate":
                contents.append(in.path(0).asText(), in.path(1).asText());
                return;
            case "IcsxGetContent":
            case "IcsxGetSignature":
                out.add(contents.base64(in.path(0).asText()));
                return;

            // --- podpis ---
            case "IcsxXadesSignDetached": {
                byte[] data = contents.resolve(in.path(0).asText());
                String uri = in.path(1).asText("");
                byte[] signature = Signer.xadesDetached(certStore.signer(), data, uri);
                String b64 = Base64.getEncoder().encodeToString(signature);
                contents.store(b64);
                out.add(b64);
                return;
            }

            case "IcsxXadesVerifyHashDetached": {
                byte[] data = contents.resolve(in.path(0).asText());
                byte[] signature = contents.resolve(in.path(1).asText());
                Signer.verifyDetached(data, signature);
                return;
            }

            default:
                throw new HostException(HostException.NOT_IMPLEMENTED,
                        "LibreSDAT zatím neumí funkci " + name);
        }
    }

    private static int flags(JsonNode node) {
        return node.isMissingNode() || node.isNull() ? 0 : node.asInt();
    }

    private String errorMessage(int code) {
        String msg = errorMessages.get(code);
        return msg != null ? msg : "Chyba LibreSDAT č. " + code;
    }

    private void sendResponse(JsonNode id, ObjectNode call) throws IOException {
        byte[] json = channel.mapper().writeValueAsBytes(call);
        String b64 = Base64.getEncoder().encodeToString(json);
        int parts = Math.max(1, (b64.length() + CHUNK - 1) / CHUNK);
        for (int i = 0; i < parts; i++) {
            ObjectNode resp = channel.mapper().createObjectNode();
            resp.put("type", "response");
            resp.set("id", id);
            resp.put("length", parts);
            resp.put("number", i + 1);
            resp.put("content", b64.substring(i * CHUNK, Math.min(b64.length(), (i + 1) * CHUNK)));
            channel.write(resp);
        }
    }

    private static String describeParams(JsonNode in) {
        if (!in.isArray() || in.size() == 0) {
            return "()";
        }
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < in.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            JsonNode p = in.get(i);
            sb.append(p.isTextual() ? '"' + Log.abbreviate(p.asText()) + '"' : Log.abbreviate(String.valueOf(p)));
        }
        return sb.append(')').toString();
    }

    /** Úložiště dat nahraných stránkou (IcsxContentLoad*). Data se drží jen v paměti. */
    static final class ContentStore {
        private final Map<String, StringBuilder> items = new HashMap<>();
        private int counter;

        String load(String base64) {
            String id = "libresdat-content-" + (++counter);
            items.put(id, new StringBuilder(base64));
            return id;
        }

        void store(String base64) {
            load(base64);
        }

        void append(String id, String base64Part) throws HostException {
            StringBuilder sb = items.get(id);
            if (sb == null) {
                throw new HostException(HostException.NO_CONTENT, "Neznámý obsah: " + id);
            }
            sb.append(base64Part);
        }

        String base64(String id) throws HostException {
            StringBuilder sb = items.get(id);
            if (sb == null) {
                throw new HostException(HostException.NO_CONTENT, "Neznámý obsah: " + id);
            }
            return sb.toString();
        }

        /** Parametr „contentIdOrBase64“: buď ID dříve nahraného obsahu, nebo přímo base64 data. */
        byte[] resolve(String idOrBase64) throws HostException {
            StringBuilder sb = items.get(idOrBase64);
            String b64 = sb != null ? sb.toString() : idOrBase64;
            try {
                return Base64.getMimeDecoder().decode(b64.getBytes(StandardCharsets.US_ASCII));
            } catch (IllegalArgumentException e) {
                throw new HostException(HostException.BAD_PARAMS, "Data k podpisu nejsou platné base64", e);
            }
        }
    }
}
