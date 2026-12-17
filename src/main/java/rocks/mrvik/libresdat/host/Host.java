package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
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

    /**
     * Po jak dlouhé nečinnosti host zavře zdroje certifikátů, zapomene data a skončí. Další
     * požadavek stránky spustí nový host, který se na zdroj a heslo zeptá znovu.
     */
    static final Duration IDLE = Duration.ofMinutes(10);

    private final NativeMessaging channel;
    private final Client client;
    private final Prompts prompts;
    private final Duration idle;
    private final Runnable onIdle;
    /** Obsluha volání a úklid po nečinnosti se nesmějí prolnout. */
    private final Object lock = new Object();
    private long lastActivity = System.nanoTime();
    /** Původ stránky z úvodní zprávy (ověřený backgroundem rozšíření i hostem). */
    private String origin;
    private final CertStore certStore;
    private final ContentStore contents = new ContentStore();

    Host(NativeMessaging channel, Client client) {
        this(channel, client, Prompts.DIALOGS, IDLE, () -> System.exit(0));
    }

    Host(NativeMessaging channel, Client client, Prompts prompts, Duration idle, Runnable onIdle) {
        this.channel = channel;
        this.client = client;
        this.prompts = prompts;
        this.idle = idle;
        this.onIdle = onIdle;
        this.certStore = new CertStore(prompts);
    }

    /** Původ stránky, pro kterou host běží (po úspěšné úvodní výměně). */
    String origin() {
        return origin;
    }

    /** Pro testy: úložiště certifikátů, do kterého jde vložit zkušební zdroj. */
    CertStore certStore() {
        return certStore;
    }

    void run() throws IOException {
        Thread watchdog = Thread.ofPlatform().daemon().name("libresdat-idle").start(this::watchIdle);
        try {
            JsonNode first = channel.read();
            if (first == null) {
                return;
            }
            synchronized (lock) {
                lastActivity = System.nanoTime();
                if (!hello(first)) {
                    return;
                }
            }
            JsonNode msg;
            while ((msg = channel.read()) != null) {
                synchronized (lock) {
                    lastActivity = System.nanoTime();
                    if (!handle(msg)) {
                        return;
                    }
                    lastActivity = System.nanoTime();
                }
            }
        } finally {
            watchdog.interrupt();
            synchronized (lock) {
                forget();
            }
        }
    }

    /** Obslouží jednu zprávu; false, když má host skončit. */
    private boolean handle(JsonNode msg) throws IOException {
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
                    return false;
                }
                Log.info("Ignoruji direktivu " + describeIdentifier(msg.path("content")));
                break;
            default:
                Log.warn("Neznámý typ zprávy " + describeIdentifier(msg.path("type")));
        }
        return true;
    }

    /** Zavře zdroje certifikátů a zapomene výběr a data stránky. */
    private void forget() {
        certStore.close();
        contents.clear();
    }

    private void watchIdle() {
        long step = Math.max(10, Math.min(idle.toMillis() / 4, 30_000));
        try {
            while (true) {
                Thread.sleep(step);
                synchronized (lock) {
                    if (System.nanoTime() - lastActivity >= idle.toNanos()) {
                        Log.info("Host byl " + idle.toMinutes() + " min nečinný, zavírá zdroje a končí");
                        forget();
                        onIdle.run();
                        return;
                    }
                }
            }
        } catch (InterruptedException e) {
            // spojení skončilo
        }
    }

    /**
     * Úvodní zpráva od backgroundu rozšíření:
     * {@code {type:"libresdat-hello", origin, extensionVersion, protocol}}. Host odpoví
     * {@code {type:"libresdat-hello", ok, hostVersion, protocol}}. Dál pokračuje, jen když je
     * původ povolený pro toto rozšíření a verze protokolu je stejná ({@link Version#PROTOCOL});
     * verze vydání se jen zapíše do logu. Rozšíření bez verze protokolu (0.1.11 a starší) se odmítne.
     * Bez úvodní zprávy host neodpoví nic a skončí.
     */
    private boolean hello(JsonNode msg) throws IOException {
        if (!"libresdat-hello".equals(msg.path("type").asText())) {
            Log.warn("První zpráva není úvodní zpráva rozšíření, host končí");
            return false;
        }
        String requested = msg.path("origin").asText("");
        boolean originOk = client.allows(requested);
        JsonNode protocol = msg.path("protocol");
        boolean versionOk = protocol.isInt() && protocol.intValue() == Version.PROTOCOL;
        if (!originOk) {
            Log.warn("Nepovolený původ stránky, host končí");
        }
        if (!versionOk) {
            Log.warn("Rozšíření má jinou verzi protokolu než host (" + Version.PROTOCOL + "), host končí");
        } else if (!Version.VERSION.equals(msg.path("extensionVersion").asText(""))) {
            Log.info("Rozšíření je z jiného vydání než host " + Version.VERSION + ", protokol stejný");
        }
        ObjectNode reply = channel.mapper().createObjectNode();
        reply.put("type", "libresdat-hello");
        reply.put("ok", originOk && versionOk);
        reply.put("hostVersion", Version.VERSION);
        reply.put("protocol", Version.PROTOCOL);
        channel.write(reply);
        if (originOk && versionOk) {
            origin = requested;
            Log.info("Spojení se stránkou, prostředí " + Client.environment(origin));
            return true;
        }
        return false;
    }

    private void handleCall(JsonNode msg) throws IOException {
        JsonNode id = msg.get("id");
        ObjectNode call;
        ObjectNode function;
        try {
            byte[] json = Base64.getDecoder().decode(msg.path("content").asText());
            if (!(channel.mapper().readTree(json) instanceof ObjectNode object)
                    || !(object.path("function") instanceof ObjectNode operation)) {
                Log.warn("Neplatná struktura zprávy typu call");
                return;
            }
            call = object;
            function = operation;
        } catch (RuntimeException | IOException e) {
            Log.error("Nečitelná zpráva typu call", e);
            return;
        }
        String name = function.path("name").asText();
        JsonNode in = function.path("inParamsVal");

        int code = 0;
        List<Object> out = new ArrayList<>();
        try {
            dispatch(name, in, out);
        } catch (HostException e) {
            code = e.code();
            if (!e.expected() && e.getCause() != null) {
                Log.error("Obsluha volání selhala", e.getCause());
            }
        } catch (RuntimeException e) {
            code = HostException.GENERAL;
            Log.error("Obsluha volání selhala neočekávanou chybou", e);
        } catch (Dialogs.Unavailable | LinkageError e) {
            // LinkageError: chybí swt.jar nebo jeho nativní knihovny, třída Dialogs se nenačetla.
            code = HostException.DIALOG_UNAVAILABLE;
            Log.error("Dialog LibreSDAT není dostupný", e);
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
        Log.info("Funkce " + describeIdentifier(function.path("name")) + " skončila s kódem " + code);
        sendResponse(id, call);
    }

    /** Známé názvy pro log (Log.known): typy zpráv, direktivy a funkce, které host obsluhuje. */
    static final Set<String> KNOWN_NAMES = Set.of("call", "confirm", "directive", "close",
            "InitHost", "IcsxInitializeLibrary", "IcsxLogClear",
            "IcsxFinalizeLibrary", "LoadLibrary", "GetNativeHostVersion",
            "GetOsVersion", "IcsxGetAbout", "IcsxGetErrorMessage",
            "GetHostErrorString", "IcsxCertificateLoadUserKeyStore", "IcsxCertificateLoadUserKeyStoreJSON",
            "IcsxCertificateLoadUserKeyStoreSN", "IcsxCertificateLoadAndListUserKeyStoreJSON", "IcsxCertificateEnumerateStore",
            "IcsxCertificateGetValue", "IcsxSignerSetCertificate", "IcsxSignerGetCertificate",
            "IcsxContentLoad", "IcsxContentLoadJSON", "IcsxContentLoadUpdate",
            "IcsxGetContent", "IcsxGetSignature", "IcsxXadesSignDetached",
            "IcsxXadesVerifyHashDetached");

    private static String describeIdentifier(JsonNode node) {
        if (!node.isTextual()) {
            return "(" + node.getNodeType() + ")";
        }
        return Log.known(node.textValue(), KNOWN_NAMES);
    }

    private void dispatch(String name, JsonNode in, List<Object> out) throws HostException {
        switch (name) {
            // --- hostitel a knihovna ---
            case "InitHost":
            case "IcsxInitializeLibrary":
            case "IcsxLogClear":
                return;
            case "IcsxFinalizeLibrary":
                // Stránka skončila s knihovnou: zavřít karty a soubory, zapomenout výběr a data.
                forget();
                Log.info("Knihovna ukončena, zdroje certifikátů zavřeny");
                return;
            case "LoadLibrary":
                out.add(VIRTUAL_LIBRARY_DIR);
                return;
            case "GetNativeHostVersion":
                out.add(Version.VERSION);
                return;
            case "GetOsVersion":
                // Jen to, že jde o Linux; verze jádra stránce nic nedává.
                out.add("Linux");
                return;
            case "IcsxGetAbout":
                out.add("LibreSDAT " + Version.VERSION);
                return;
            case "IcsxGetErrorMessage":
            case "GetHostErrorString":
                out.add(HostException.publicText(in.path(0).asInt()));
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
                CertStore.Entry signer = certStore.signer();
                CertInfo.checkUsableForSigning(signer.cert());
                // Nová kopie dat: dialog ukazuje otisk a ukládá přesně ty bajty, které se podepíší.
                byte[] data = contents.resolve(in.path(0).asText());
                String document = Signer.documentName(in.path(1).asText(""));
                SigningRequest request = new SigningRequest(origin, Client.environment(origin), signer.cert(), document, data);
                if (!prompts.confirmSignature(request)) {
                    throw new HostException(HostException.CANCELLED, "Podpis zrušen", true);
                }
                Log.info("Podpis potvrzen (" + data.length + " B)");
                byte[] signature = Signer.xadesDetached(signer, request.data(), document);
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

    /** Úložiště dat nahraných stránkou (IcsxContentLoad*). Data se drží jen v paměti. */
    static final class ContentStore {
        /** Předpona ID uloženého obsahu; řetězec s ní je vždy ID, nikdy data. */
        static final String ID_PREFIX = "libresdat-content-";

        private final Map<String, StringBuilder> items = new HashMap<>();
        private int counter;

        String load(String base64) {
            String id = ID_PREFIX + (++counter);
            items.put(id, new StringBuilder(base64));
            return id;
        }

        void store(String base64) {
            load(base64);
        }

        /** Zapomene všechna data. Čítač ID běží dál, aby staré ID nikdy neukázalo na nová data. */
        void clear() {
            items.clear();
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
            String b64 = idOrBase64;
            if (idOrBase64.startsWith(ID_PREFIX)) {
                // Neznámé ID se nesmí podepsat jako data (vypadá jako platné base64).
                StringBuilder sb = items.get(idOrBase64);
                if (sb == null) {
                    throw new HostException(HostException.NO_CONTENT, "Neznámý obsah", true);
                }
                b64 = sb.toString();
            }
            try {
                // Striktní base64: bez konců řádků a jiných znaků navíc.
                return Base64.getDecoder().decode(b64.getBytes(StandardCharsets.US_ASCII));
            } catch (IllegalArgumentException e) {
                throw new HostException(HostException.BAD_PARAMS, "Data k podpisu nejsou platné base64", e);
            }
        }
    }
}
