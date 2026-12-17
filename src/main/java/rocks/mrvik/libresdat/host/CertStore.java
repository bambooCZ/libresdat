package rocks.mrvik.libresdat.host;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import eu.europa.esig.dss.token.DSSPrivateKeyEntry;
import eu.europa.esig.dss.token.Pkcs11SignatureToken;
import eu.europa.esig.dss.token.Pkcs12SignatureToken;
import eu.europa.esig.dss.token.SignatureTokenConnection;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Certifikáty se soukromým klíčem ze souborů PKCS#12 a z karet (PKCS#11).
 * Otevřená úložiště se drží v paměti, dokud stránka nezavolá IcsxFinalizeLibrary, nespojení
 * neskončí nebo host nezavře nečinnost ({@link #close()}), aby se heslo nezadávalo při
 * každém volání.
 *
 * <p>Certifikát vybírá uživatel v dialogu hostu. Stránka dostane jen ten vybraný
 * ({@link #current}); při každém načtení se předchozí výběr nejdřív zahodí.
 */
final class CertStore {

    // Příznaky CERTLOAD_* z ICAClientSign.js
    private static final int SIGNING = 1;
    private static final int ENCIPHERMENT = 2;
    private static final int QUALIFIED = 4;
    /** Dvojice certifikátů na kartě I.CA; LibreSDAT ji nezná, požadavek odmítne. */
    private static final int TWINS_QUALIFIED = 8;
    private static final int IGNORE_TIME_VALIDITY = 16;
    private static final int QSCD_QUALIFIED = 32;
    private static final int SHA256_SUPPORTED = 64;
    /** Klíčenka macOS: na Linuxu nemá význam, ignoruje se. */
    private static final int KEYCHAIN_SUPPORTED = 128;
    private static final int KNOWN_FLAGS = SIGNING | ENCIPHERMENT | QUALIFIED | IGNORE_TIME_VALIDITY
            | QSCD_QUALIFIED | SHA256_SUPPORTED | KEYCHAIN_SUPPORTED;

    /**
     * Požadavek stránky, který LibreSDAT neumí splnit (neznámý příznak, dvojice I.CA), se
     * odmítne, místo aby se tiše ignoroval.
     */
    static void checkFlags(int flags) throws HostException {
        if ((flags & ~KNOWN_FLAGS) != 0 || (flags & TWINS_QUALIFIED) != 0) {
            throw new HostException(HostException.NOT_IMPLEMENTED, "Nepodporovaný požadavek na certifikát", true);
        }
    }

    record Entry(SignatureTokenConnection token, DSSPrivateKeyEntry key, X509Certificate cert, String pem) {
    }

    private final Prompts prompts;
    private final Config config = Config.load();
    private final Map<Config.Source, SignatureTokenConnection> open = new HashMap<>();
    private Config.Source chosen;
    /** Certifikát, který uživatel vybral v dialogu; platí jen pro otevřený zdroj {@link #chosen}. */
    private Entry identity;
    /** Co vidí stránka: nejvýš jeden, uživatelem vybraný certifikát. */
    private List<Entry> current = List.of();
    private Entry signer;
    /**
     * Poslední IcsxSignerSetCertificate selhalo: dokud stránka nenastaví platný certifikát
     * nebo znovu nenačte úložiště, nepodepisuje se ani dříve nastaveným certifikátem.
     */
    private boolean signerRejected;

    CertStore(Prompts prompts) {
        this.prompts = prompts;
    }

    int load(boolean cardOnly, int flags, Set<BigInteger> serials) throws HostException {
        // Starý výběr zahodit dřív, než se cokoli zkusí: při chybě nebo zrušení nezůstane nic.
        current = List.of();
        signer = null;
        Log.info("Příznaky výběru certifikátů: " + flags);
        checkFlags(flags);
        if (chosen == null || (cardOnly && chosen.type() != Config.Type.PKCS11)) {
            chosen = null;
            identity = null;
        }
        SignatureTokenConnection token = chosen != null ? open.get(chosen) : chooseAndOpen(cardOnly);
        int count = selectFrom(token, flags, serials);
        if (count == 0) {
            Dialogs.error("V " + chosen.shortLabel() + " není žádný platný certifikát pro podpis.");
            chosen = null; // příště nabídnout výběr znovu
        }
        return count;
    }

    /**
     * Z certifikátů zdroje, které projdou filtrem stránky, vybere jeden: dříve vybraný, pokud
     * filtrem pořád projde, jediný, nebo ten, který uživatel zvolí v dialogu. Stránka pak
     * vidí jen jeho. Vrací 0, když filtrem neprojde žádný, jinak 1.
     */
    int selectFrom(SignatureTokenConnection token, int flags, Set<BigInteger> serials) throws HostException {
        current = List.of();
        signer = null;
        signerRejected = false;
        checkFlags(flags);
        List<Entry> found = new ArrayList<>();
        List<DSSPrivateKeyEntry> keys = token.getKeys();
        for (DSSPrivateKeyEntry key : keys) {
            X509Certificate cert = key.getCertificate().getCertificate();
            if (accept(cert, flags, serials)) {
                found.add(new Entry(token, key, cert, CertInfo.toPem(cert)));
            }
        }
        Log.info("Certifikátů vyhovujících stránce: " + found.size());
        Entry kept = null;
        if (identity != null) {
            for (Entry e : found) {
                if (e.cert().equals(identity.cert())) {
                    kept = e;
                }
            }
        }
        identity = null;
        if (found.isEmpty()) {
            return 0;
        }
        // Bez dotazu jen jediná identita celého zdroje: tu uživatel vybral volbou zdroje.
        // Zúží-li výběr na jednu filtr stránky, rozhoduje uživatel, ne stránka.
        if (kept == null && found.size() == 1 && keys.size() == 1) {
            kept = found.get(0);
        }
        if (kept == null) {
            int index = prompts.chooseIdentity(found.stream().map(Entry::cert).toList());
            if (index < 0 || index >= found.size()) {
                throw new HostException(HostException.CANCELLED, "Výběr certifikátu zrušen", true);
            }
            kept = found.get(index);
        }
        identity = kept;
        current = List.of(kept);
        return 1;
    }

    /** Zavře otevřené zdroje (karty, soubory) a zapomene výběr. */
    void close() {
        for (SignatureTokenConnection token : open.values()) {
            try {
                token.close();
            } catch (RuntimeException e) {
                Log.warn("Zdroj certifikátů nejde zavřít");
            }
        }
        open.clear();
        chosen = null;
        identity = null;
        current = List.of();
        signer = null;
        signerRejected = false;
    }

    /** Zeptá se, odkud certifikát vzít, a zdroj otevře. Opakuje, dokud se otevření nepovede nebo uživatel nezruší. */
    private SignatureTokenConnection chooseAndOpen(boolean cardOnly) throws HostException {
        while (true) {
            List<Config.Source> sources = new ArrayList<>();
            if (!cardOnly) {
                sources.addAll(config.pkcs12());
            }
            sources.addAll(config.pkcs11());
            if (!cardOnly) {
                sources.addAll(usableNssProfiles());
            }

            if (sources.isEmpty() && cardOnly) {
                throw new HostException(HostException.NO_CERTIFICATE, "Nebyla nalezena žádná knihovna pro čipové karty (PKCS#11)");
            }
            List<String> labels = new ArrayList<>();
            sources.forEach(s -> labels.add(s.label()));
            Dialogs.Choice choice = Dialogs.chooseSource("Odkud vzít certifikát pro podpis?", labels, !cardOnly,
                    i -> sources.get(i).type() == Config.Type.PKCS12 ? Path.of(sources.get(i).path()) : null,
                    i -> sources.get(i).type() == Config.Type.PKCS12,
                    i -> {
                        String path = sources.get(i).path();
                        config.removePkcs12(path);
                        Log.info("Soubor s certifikátem odebrán ze seznamu");
                        Keyring.Presence left = Keyring.clear(path);
                        if (left != Keyring.Presence.ABSENT) {
                            Dialogs.error("Soubor je odebraný ze seznamu, ale "
                                    + (left == Keyring.Presence.FOUND
                                            ? "uložené heslo k němu se z klíčenky nepodařilo smazat.\n"
                                            : "nejde ověřit, že uložené heslo k němu z klíčenky zmizelo.\n")
                                    + (Keyring.available()
                                            ? "Zkontrolujte to v aplikaci pro správu hesel, nebo heslo smažte příkazem:\n\n"
                                                    + Keyring.manualClearCommand(path)
                                            : "Zkontrolujte to a heslo smažte v aplikaci pro správu hesel."));
                        }
                    });
            if (choice == null) {
                throw new HostException(HostException.CANCELLED, "Výběr certifikátu zrušen");
            }
            boolean newFile = choice.file() != null;
            Config.Source source = newFile
                    ? new Config.Source(Config.Type.PKCS12, choice.file().toString(), null)
                    : sources.get(choice.index());

            SignatureTokenConnection token = switch (source.type()) {
                case PKCS12 -> openPkcs12(source);
                case PKCS11 -> openPkcs11(source);
                case NSS -> openNss(source);
            };
            if (token != null) {
                if (newFile) {
                    config.addPkcs12(Path.of(source.path()));
                }
                open.put(source, token);
                chosen = source;
                return token;
            }
        }
    }

    String listJson(ObjectMapper mapper, String filterJson) throws HostException {
        List<String> valueTypes = new ArrayList<>();
        try {
            JsonNode filter = mapper.readTree(filterJson == null || filterJson.isEmpty() ? "{}" : filterJson);
            filter.path("ValueTypes").forEach(n -> valueTypes.add(n.asText()));
        } catch (IOException e) {
            throw new HostException(HostException.BAD_PARAMS, "Neplatný JSON filtr certifikátů", e);
        }
        ObjectNode root = mapper.createObjectNode();
        ArrayNode certs = root.putArray("Certificates");
        for (Entry e : current) {
            ObjectNode c = certs.addObject();
            c.put("X509PEM", e.pem());
            ObjectNode values = c.putObject("Value");
            for (String type : valueTypes) {
                values.put(type, CertInfo.valueByName(e.cert(), type));
            }
        }
        try {
            return mapper.writeValueAsString(root);
        } catch (IOException e) {
            throw new HostException(HostException.GENERAL, "Nelze sestavit seznam certifikátů", e);
        }
    }

    String pemAt(int index) throws HostException {
        if (index < 0 || index >= current.size()) {
            throw new HostException(HostException.NO_CERTIFICATE, "Certifikát s indexem " + index + " neexistuje");
        }
        return current.get(index).pem();
    }

    void selectSigner(String pem) throws HostException {
        // Při chybě nepokračovat s dříve nastaveným certifikátem.
        signer = null;
        signerRejected = true;
        X509Certificate wanted = CertInfo.parsePem(pem);
        for (Entry e : current) {
            if (e.cert().equals(wanted)) {
                signer = e;
                signerRejected = false;
                Log.info("Vybrán podepisující certifikát");
                return;
            }
        }
        throw new HostException(HostException.NO_CERTIFICATE,
                "Vybraný certifikát nemá v LibreSDAT dostupný soukromý klíč");
    }

    String signerPem() throws HostException {
        return signer().pem();
    }

    Entry signer() throws HostException {
        if (signerRejected) {
            throw new HostException(HostException.NO_CERTIFICATE, "Podepisující certifikát se nepodařilo nastavit");
        }
        if (signer != null) {
            return signer;
        }
        if (current.size() == 1) {
            return current.get(0);
        }
        throw new HostException(HostException.NO_CERTIFICATE, "Není vybrán podepisující certifikát");
    }

    static Set<BigInteger> parseSerials(String text, boolean hex) throws HostException {
        Set<BigInteger> set = new HashSet<>();
        for (String s : text.split("[,;\\s]+")) {
            if (s.isEmpty()) {
                continue;
            }
            try {
                set.add(new BigInteger(s.replace(":", ""), hex ? 16 : 10));
            } catch (NumberFormatException e) {
                throw new HostException(HostException.BAD_PARAMS, "Neplatné sériové číslo: " + s);
            }
        }
        return set;
    }

    private static boolean accept(X509Certificate cert, int flags, Set<BigInteger> serials) {
        if (serials != null && !serials.contains(cert.getSerialNumber())) {
            return false;
        }
        if ((flags & IGNORE_TIME_VALIDITY) == 0 && !CertInfo.isTimeValid(cert)) {
            return false;
        }
        boolean[] ku = cert.getKeyUsage();
        if ((flags & SIGNING) != 0 && ku != null && !(ku[0] || ku[1])) {
            return false;
        }
        if ((flags & ENCIPHERMENT) != 0 && ku != null && !(ku[2] || ku[3])) {
            return false;
        }
        // Kvalifikace jen podle QCStatements v certifikátu, ne podle důvěryhodného seznamu EU.
        if ((flags & QUALIFIED) != 0 && !CertInfo.isQualified(cert)) {
            return false;
        }
        if ((flags & QSCD_QUALIFIED) != 0 && !CertInfo.isQualifiedOnQscd(cert)) {
            return false;
        }
        if ((flags & SHA256_SUPPORTED) != 0 && !CertInfo.supportsSha256(cert)) {
            return false;
        }
        return true;
    }

    private static SignatureTokenConnection openPkcs12(Config.Source source) {
        Path file = Path.of(source.path());
        if (!Files.isReadable(file)) {
            Log.warn("Soubor s certifikátem není dostupný");
            Dialogs.error("Soubor s certifikátem není dostupný:\n" + file);
            return null;
        }
        // Heslo nejdřív z klíčenky (odemčené přihlášením), pak dialog; po úspěchu nabídnout uložení.
        // Chybné heslo se hlásí přímo v dialogu s heslem při dalším pokusu, ne v dalším okně.
        String problem = null;
        char[] saved = Keyring.lookup(source.path());
        if (saved != null) {
            try {
                Pkcs12SignatureToken token = new Pkcs12SignatureToken(file.toFile(),
                        new KeyStore.PasswordProtection(saved));
                token.getKeys(); // ověří heslo
                Log.info("Heslo načteno z klíčenky");
                return token;
            } catch (Exception e) {
                Log.warn("Heslo z klíčenky nesouhlasí");
                problem = "Heslo uložené v klíčence už nesedí. Zadejte ho znovu.";
            } finally {
                Arrays.fill(saved, '\0');
            }
        }
        // Heslo v klíčence nesedí: uživatel ho ukládat chtěl, tak nabídnout uložení nového.
        boolean staleSaved = problem != null;
        Pkcs12SignatureToken[] opened = {null};
        char[][] good = {null};
        Dialogs.Outcome outcome = Dialogs.password("Heslo k souboru " + source.shortLabel() + ":",
                Keyring.available(), problem, staleSaved, password -> {
                    try {
                        Pkcs12SignatureToken token = new Pkcs12SignatureToken(file.toFile(),
                                new KeyStore.PasswordProtection(password));
                        token.getKeys(); // ověří heslo
                        opened[0] = token;
                        good[0] = password.clone();
                        return null;
                    } catch (Exception e) {
                        Log.error("Soubor PKCS#12 nelze otevřít", e);
                        return "Heslo není správné.";
                    }
                });
        try {
            if (outcome == null) {
                Log.info("Zadání hesla zrušeno");
                return null;
            }
            if (!outcome.accepted()) {
                return null;
            }
            if (outcome.save()) {
                Keyring.store(source.path(), "soubor s certifikátem " + source.path(), good[0]);
            } else if (staleSaved) {
                Keyring.clear(source.path()); // neplatné heslo v klíčence nenechávat
            }
            return opened[0];
        } finally {
            if (good[0] != null) {
                Arrays.fill(good[0], '\0');
            }
        }
    }

    /** Knihovna softokenu NSS; databázi profilu jí předáme v nssArgs. */
    private static final List<String> SOFTOKN = List.of(
            "/usr/lib/libsoftokn3.so",
            "/usr/lib64/libsoftokn3.so",
            "/usr/lib/x86_64-linux-gnu/libsoftokn3.so",
            "/usr/lib/x86_64-linux-gnu/nss/libsoftokn3.so",
            "/usr/lib/aarch64-linux-gnu/libsoftokn3.so",
            "/usr/lib/aarch64-linux-gnu/nss/libsoftokn3.so");

    /** Profily s identitou; zjišťuje se jednou za běh hostu (pomocí podřízených procesů). */
    private List<Config.Source> nssUsable;

    private List<Config.Source> usableNssProfiles() {
        if (nssUsable != null) {
            return nssUsable;
        }
        List<Config.Source> all = config.nss();
        String lib = softokn();
        if (lib == null || all.isEmpty()) {
            return nssUsable = List.of();
        }
        List<NssProbe.Result> results = NssProbe.probe(lib, all.stream().map(Config.Source::path).toList());
        List<Config.Source> usable = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            Config.Source s = all.get(i);
            switch (results.get(i)) {
                case HAS_KEYS -> usable.add(s);
                case LOCKED -> usable.add(new Config.Source(s.type(), s.path(), s.name() + " (chráněno heslem)"));
                case EMPTY -> { }
            }
        }
        return nssUsable = usable;
    }

    private static String softokn() {
        return SOFTOKN.stream().filter(p -> Files.isReadable(Path.of(p))).findFirst().orElse(null);
    }

    /** Softoken NSS jde v jednom procesu inicializovat jen jednou, tedy jen pro jeden profil. */
    private static String nssProfileInUse;

    private static SignatureTokenConnection openNss(Config.Source source) {
        String lib = softokn();
        if (lib == null) {
            Dialogs.error("Knihovna NSS (libsoftokn3.so) nebyla nalezena. Nainstalujte balíček nss.");
            return null;
        }
        if (source.path().contains("'") || source.path().contains("\"")) {
            Dialogs.error("Cesta k profilu obsahuje nepodporované znaky:\n" + source.path());
            return null;
        }
        if (nssProfileInUse != null && !nssProfileInUse.equals(source.path())) {
            Dialogs.error("Na této stránce už je otevřený jiný profil (" + nssProfileInUse
                    + ").\nPro jiný profil stránku obnovte.");
            return null;
        }
        // Sdílený přístup jen pro čtení: Firefox/Thunderbird může běžet; moduly z pkcs11.txt se nenačítají.
        String extra = NssProbe.nssArgs(source.path());
        nssProfileInUse = source.path();
        // Nejdřív bez dialogu: heslo z klíčenky, nebo prázdné (úložiště bez hesla). Teprve když
        // nesedí, dialog s heslem, který si heslo ověří sám a chybu ukáže v sobě.
        char[] saved = Keyring.lookup(source.path());
        boolean[] asked = {false};
        String[] lastError = {""};
        try {
            Pkcs11SignatureToken token = new Pkcs11SignatureToken(lib, () -> {
                asked[0] = true;
                return saved != null ? saved.clone() : new char[0];
            }, 2, extra);
            token.getKeys();
            if (saved != null && asked[0]) {
                Log.info("Heslo načteno z klíčenky");
            }
            return token;
        } catch (Exception e) {
            lastError[0] = rootMessage(e);
            if (!asked[0]) {
                return nssFailed(source, lastError[0]); // chyba nesouvisí s heslem
            }
            if (saved != null) {
                Log.warn("Heslo z klíčenky nesouhlasí");
            }
        } finally {
            if (saved != null) {
                Arrays.fill(saved, '\0');
            }
        }
        boolean staleSaved = saved != null;
        Pkcs11SignatureToken[] opened = {null};
        char[][] good = {null};
        Dialogs.Outcome outcome = Dialogs.password("Heslo k úložišti " + source.shortLabel() + ":\n"
                + "Je to hlavní heslo celého úložiště; u profilu Firefoxu nebo Thunderbirdu chrání\n"
                + "i uložená hesla. Uložením do klíčenky ho zpřístupníte každému programu,\n"
                + "který klíčenku odemkne.",
                Keyring.available(), staleSaved ? "Heslo uložené v klíčence už nesedí. Zadejte ho znovu." : null,
                staleSaved, password -> {
                    boolean[] loginAsked = {false};
                    try {
                        Pkcs11SignatureToken token = new Pkcs11SignatureToken(lib, () -> {
                            loginAsked[0] = true;
                            return password.clone();
                        }, 2, extra);
                        token.getKeys();
                        opened[0] = token;
                        good[0] = password.clone();
                        return null;
                    } catch (Exception e) {
                        lastError[0] = rootMessage(e);
                        if (!loginAsked[0]) {
                            throw new Dialogs.Stop();
                        }
                        Log.warn("Heslo k úložišti NSS nesouhlasí");
                        return "Heslo není správné.";
                    }
                });
        try {
            if (outcome == null) {
                Log.info("Zadání hesla zrušeno");
                return null;
            }
            if (!outcome.accepted()) {
                return nssFailed(source, lastError[0]); // chyba nesouvisí s heslem (Stop)
            }
            if (outcome.save()) {
                Keyring.store(source.path(), "úložiště certifikátů " + source.path(), good[0]);
            } else if (staleSaved) {
                Keyring.clear(source.path()); // neplatné heslo v klíčence nenechávat
            }
            return opened[0];
        } finally {
            if (good[0] != null) {
                Arrays.fill(good[0], '\0');
            }
        }
    }

    private static SignatureTokenConnection nssFailed(Config.Source source, String error) {
        Log.warn("Úložiště NSS nelze použít");
        Dialogs.error("Certifikáty z " + source.shortLabel() + " se nepodařilo načíst.\n\n" + error);
        return null;
    }

    /**
     * Otevře první slot s klíči. Sloty se procházejí podle pořadí (slotListIndex), protože ID slotů
     * se liší modul od modulu (ProID od 0, tpm2-pkcs11 od 1). Po chybném nebo zrušeném PINu se
     * další sloty nezkoušejí, aby se karta nezablokovala.
     */
    private static SignatureTokenConnection openPkcs11(Config.Source source) {
        if (!Files.isReadable(Path.of(source.path()))) {
            Log.warn("Knihovna PKCS#11 není dostupná");
            return null;
        }
        boolean[] pinAsked = {false};
        boolean[] cancelled = {false};
        String lastError = "na kartě nejsou žádné certifikáty s klíčem";
        for (int index = 0; index < 16; index++) {
            pinAsked[0] = false;
            Pkcs11SignatureToken token = null;
            try {
                token = new Pkcs11SignatureToken(source.path(), () -> {
                    pinAsked[0] = true;
                    char[] pin = Dialogs.password("PIN (" + source.shortLabel() + "):");
                    if (pin == null) {
                        cancelled[0] = true;
                    }
                    return pin;
                }, -1, index, null);
                if (!token.getKeys().isEmpty()) {
                    Log.info("Použit slot č. " + index);
                    return token;
                }
                token.close();
            } catch (Exception e) {
                if (token != null) {
                    try {
                        token.close();
                    } catch (Exception ignored) {
                        // už zavřeno
                    }
                }
                String root = rootMessage(e);
                if (root.contains("only has")) {
                    break; // další sloty nejsou
                }
                if (cancelled[0]) {
                    Log.info("Zadání PINu zrušeno");
                    return null;
                }
                lastError = root;
                Log.error("Slot PKCS#11 č. " + index + " nelze použít", e);
                if (pinAsked[0]) {
                    break; // PIN byl zadán a nevyšel: dál nezkoušet
                }
            }
        }
        Dialogs.error("Kartu (" + source.shortLabel() + ") se nepodařilo použít.\nJe vložená ve čtečce a PIN správný?\n\n" + lastError);
        return null;
    }

    private static String rootMessage(Throwable e) {
        Throwable c = e;
        while (c.getCause() != null) {
            c = c.getCause();
        }
        return c.getClass().getSimpleName() + ": " + c.getMessage();
    }
}
