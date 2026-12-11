package cz.libresdat.host;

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
 * Otevřená úložiště se drží v paměti po dobu běhu hostu (jedna stránka), aby se heslo
 * nezadávalo při každém volání.
 */
final class CertStore {

    // Příznaky CERTLOAD_* z ICAClientSign.js
    private static final int SIGNING = 1;
    private static final int ENCIPHERMENT = 2;
    private static final int IGNORE_TIME_VALIDITY = 16;

    record Entry(SignatureTokenConnection token, DSSPrivateKeyEntry key, X509Certificate cert, String pem) {
    }

    private final Config config = Config.load();
    private final Map<Config.Source, SignatureTokenConnection> open = new HashMap<>();
    private Config.Source chosen;
    private List<Entry> current = List.of();
    private Entry signer;

    int load(boolean cardOnly, int flags, Set<BigInteger> serials) throws HostException {
        if (chosen == null || (cardOnly && chosen.type() != Config.Type.PKCS11)) {
            chosen = null;
            signer = null;
        }
        SignatureTokenConnection token = chosen != null ? open.get(chosen) : chooseAndOpen(cardOnly);

        List<Entry> found = new ArrayList<>();
        for (DSSPrivateKeyEntry key : token.getKeys()) {
            X509Certificate cert = key.getCertificate().getCertificate();
            if (accept(cert, flags, serials)) {
                found.add(new Entry(token, key, cert, CertInfo.toPem(cert)));
            }
        }
        current = found;
        Log.info("Načteno certifikátů: " + found.size() + " z " + chosen.shortLabel());
        if (found.isEmpty()) {
            Dialogs.error("V " + chosen.shortLabel() + " není žádný platný certifikát pro podpis.");
            chosen = null; // příště nabídnout výběr znovu
        }
        return found.size();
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
            Dialogs.Choice choice = Dialogs.chooseSource("Odkud vzít certifikát pro podpis?", labels, !cardOnly);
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
            if (source.type() == Config.Type.PKCS12 && !newFile
                    && Dialogs.confirm("Odebrat " + source.shortLabel() + " ze seznamu certifikátů LibreSDAT?")) {
                config.removePkcs12(source.path());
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
        X509Certificate wanted = CertInfo.parsePem(pem);
        for (Entry e : current) {
            if (e.cert().equals(wanted)) {
                signer = e;
                Log.info("Vybrán podepisující certifikát SN " + e.cert().getSerialNumber());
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
        // Příznaky „kvalifikovaný“ záměrně nevyhodnocujeme: SDAT přijímá i komerční certifikáty.
        return true;
    }

    private static SignatureTokenConnection openPkcs12(Config.Source source) {
        Path file = Path.of(source.path());
        if (!Files.isReadable(file)) {
            Log.warn("Soubor s certifikátem není dostupný: " + file);
            Dialogs.error("Soubor s certifikátem není dostupný:\n" + file);
            return null;
        }
        for (int attempt = 1; attempt <= 3; attempt++) {
            char[] password = Dialogs.password("Heslo k souboru " + source.shortLabel() + ":");
            if (password == null) {
                Log.info("Zadání hesla k " + source.shortLabel() + " zrušeno");
                return null;
            }
            try {
                Pkcs12SignatureToken token = new Pkcs12SignatureToken(file.toFile(),
                        new KeyStore.PasswordProtection(password));
                token.getKeys(); // ověří heslo
                return token;
            } catch (Exception e) {
                Log.warn("Nelze otevřít " + source.shortLabel() + ": " + e.getMessage());
                Dialogs.error("Soubor " + source.shortLabel() + " nelze otevřít. Je heslo správné?");
            } finally {
                Arrays.fill(password, '\0');
            }
        }
        return null;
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
        // Heslo nejdřív z klíčenky (odemčené přihlášením), pak dialog; po úspěchu nabídnout uložení.
        char[] saved = Keyring.lookup(source.path());
        boolean savedFailed = false;
        String lastError = "";
        int prompts = 0;
        while (prompts < 3) {
            final boolean useSaved = saved != null && !savedFailed;
            final String prompt = (prompts == 0 ? "" : "Heslo nesouhlasí. ")
                    + "Heslo k úložišti " + source.shortLabel() + ":";
            final char[][] typed = {null};
            final boolean[] asked = {false};
            final boolean[] cancelled = {false};
            try {
                Pkcs11SignatureToken token = new Pkcs11SignatureToken(lib, () -> {
                    asked[0] = true;
                    if (useSaved) {
                        return saved.clone();
                    }
                    char[] pw = Dialogs.password(prompt);
                    if (pw == null) {
                        cancelled[0] = true;
                        return null;
                    }
                    typed[0] = pw.clone();
                    return pw;
                }, 2, extra);
                token.getKeys();
                if (useSaved) {
                    Log.info("Heslo k " + source.shortLabel() + " vzato z klíčenky");
                } else if (typed[0] != null && Keyring.available() && Dialogs.confirm(
                        "Uložit heslo k úložišti " + source.shortLabel() + " do klíčenky?\n"
                                + "Klíčenka se odemyká přihlášením, takže ho příště nebudete zadávat.")) {
                    Keyring.store(source.path(), "úložiště certifikátů " + source.path(), typed[0]);
                }
                return token;
            } catch (Exception e) {
                lastError = rootMessage(e);
                if (cancelled[0]) {
                    return null;
                }
                if (!asked[0]) {
                    break; // chyba nesouvisí s heslem
                }
                if (useSaved) {
                    Log.warn("Heslo z klíčenky k " + source.shortLabel() + " nesouhlasí");
                    savedFailed = true;
                    continue;
                }
                prompts++;
            } finally {
                if (typed[0] != null) {
                    Arrays.fill(typed[0], '\0');
                }
            }
        }
        Log.warn("Úložiště " + source.shortLabel() + " nelze použít: " + lastError);
        Dialogs.error("Certifikáty z " + source.shortLabel() + " se nepodařilo načíst.\n\n" + lastError);
        return null;
    }

    /**
     * Otevře první slot s klíči. Sloty se procházejí podle pořadí (slotListIndex), protože ID slotů
     * se liší modul od modulu (ProID od 0, tpm2-pkcs11 od 1). Po chybném nebo zrušeném PINu se
     * další sloty nezkoušejí, aby se karta nezablokovala.
     */
    private static SignatureTokenConnection openPkcs11(Config.Source source) {
        if (!Files.isReadable(Path.of(source.path()))) {
            Log.warn("Knihovna PKCS#11 není dostupná: " + source.path());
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
                    Log.info("Použit slot č. " + index + " modulu " + source.shortLabel());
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
                    Log.info("Zadání PINu k " + source.shortLabel() + " zrušeno");
                    return null;
                }
                lastError = root;
                Log.warn("Slot č. " + index + " modulu " + source.shortLabel() + ": " + root);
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
