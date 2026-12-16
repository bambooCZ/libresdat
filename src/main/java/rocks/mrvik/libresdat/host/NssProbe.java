package rocks.mrvik.libresdat.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.Provider;
import java.security.Security;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Zjistí, jestli profil Firefoxu/Thunderbirdu obsahuje použitelnou identitu (certifikát
 * s klíčem, časově platný). Softoken NSS jde v jednom procesu inicializovat jen jednou,
 * proto každý profil prověřujeme v samostatném krátkém procesu Javy.
 *
 * Výstup procesu: "KEYS n" (n platných identit), "LOCKED" (primární heslo; bez něj
 * klíče nejsou vidět) nebo "ERROR text".
 */
final class NssProbe {

    enum Result { HAS_KEYS, LOCKED, EMPTY }

    private NssProbe() {
    }

    /** Vstupní bod podřízeného procesu: java -cp libresdat-host.jar rocks.mrvik.libresdat.host.NssProbe lib profil */
    public static void main(String[] args) {
        try {
            System.out.println(probeHere(args[0], args[1]));
        } catch (EmptyDatabase e) {
            System.out.println("KEYS 0");
        } catch (Throwable e) {
            System.out.println("ERROR " + e);
        }
        System.out.flush();
        Runtime.getRuntime().halt(0);
    }

    static String nssArgs(String profile) {
        return "nssArgs=\"configdir='sql:" + profile
                + "' certPrefix='' keyPrefix='' secmod='secmod.db' flags=readOnly\"";
    }

    private static String probeHere(String lib, String profile) throws Exception {
        String cfg = "--name=LibreSDAT-probe\nlibrary=\"" + lib + "\"\nslot=2\n" + nssArgs(profile) + "\n";
        Provider p = Security.getProvider("SunPKCS11").configure(cfg);
        KeyStore ks = KeyStore.getInstance("PKCS11", p);
        if (!login(ks, null) && !login(ks, new char[0])) {
            return "LOCKED"; // nastavené primární heslo
        }
        int valid = 0;
        for (String alias : Collections.list(ks.aliases())) {
            if (!ks.isKeyEntry(alias)) {
                continue;
            }
            Certificate c = ks.getCertificate(alias);
            if (c instanceof X509Certificate x && CertInfo.isTimeValid(x)) {
                valid++;
            }
        }
        return "KEYS " + valid;
    }

    /**
     * Přihlášení bez hesla. Neinicializovaná databáze (heslo nikdy nenastaveno, CKR_USER_TYPE_INVALID)
     * žádné klíče nemá, takže ji bereme jako prázdnou.
     */
    private static boolean login(KeyStore ks, char[] password) throws Exception {
        try {
            ks.load(null, password);
            return true;
        } catch (IOException e) {
            for (Throwable c = e; c != null; c = c.getCause()) {
                if (String.valueOf(c.getMessage()).contains("CKR_USER_TYPE_INVALID")) {
                    throw new EmptyDatabase();
                }
            }
            return false;
        }
    }

    private static final class EmptyDatabase extends Exception {
    }

    /** Prověří profily souběžně v podřízených procesech; vrací výsledek pro každý profil (ve stejném pořadí). */
    static List<Result> probe(String lib, List<String> profiles) {
        String java = ProcessHandle.current().info().command().orElse("java");
        String jar;
        try {
            jar = Path.of(NssProbe.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (Exception e) {
            jar = System.getProperty("java.class.path");
        }
        List<Process> procs = new ArrayList<>();
        for (String profile : profiles) {
            try {
                procs.add(new ProcessBuilder(java, "-cp", jar, NssProbe.class.getName(), lib, profile)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start());
            } catch (IOException e) {
                procs.add(null);
            }
        }
        List<Result> results = new ArrayList<>();
        for (int i = 0; i < profiles.size(); i++) {
            Process proc = procs.get(i);
            String out = "";
            try {
                if (proc != null && proc.waitFor(15, TimeUnit.SECONDS)) {
                    out = new String(proc.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
                } else if (proc != null) {
                    proc.destroyForcibly();
                }
            } catch (InterruptedException | IOException e) {
                Thread.currentThread().interrupt();
            }
            Result r;
            if (out.equals("LOCKED")) {
                r = Result.LOCKED;
            } else if (out.startsWith("KEYS ") && !out.equals("KEYS 0")) {
                r = Result.HAS_KEYS;
            } else {
                r = Result.EMPTY;
            }
            Log.info("Výsledek kontroly profilu NSS: " + (out.startsWith("ERROR ") || out.isEmpty() ? "chyba" : r));
            results.add(r);
        }
        return results;
    }
}
