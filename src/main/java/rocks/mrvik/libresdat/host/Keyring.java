package rocks.mrvik.libresdat.host;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Hesla v klíčence uživatele (Secret Service: GNOME Keyring, KWallet…) přes nástroj secret-tool
 * z libsecret. Klíčenka se obvykle odemyká přihlášením, takže heslo k úložišti certifikátů
 * pak není potřeba zadávat. Heslo se nástroji předává přes stdin, ne v argumentech.
 * Bez secret-tool se nic neukládá a LibreSDAT se na heslo ptá jako dřív.
 *
 * Každá operace (i smazání s ověřením) má jeden celkový časový limit včetně čtení výstupu
 * (P2-04, P2-12): zaseknutá klíčenka host nezablokuje, jen se heslo nenačte nebo neuloží.
 *
 * Smazání se ověřuje přímo u služby Secret Service (gdbus, SearchItems): odpověď rozliší
 * heslo nalezeno, prokazatelně nenalezeno a nelze ověřit. Návratový kód secret-tool to
 * nerozliší (lookup vrací 1 jak bez hesla, tak bez klíčenky). SearchItems vrací jen cesty
 * k položkám, nikdy hesla.
 */
final class Keyring {

    /** Celkový limit jedné operace s klíčenkou; testy ho zkracují. */
    static long timeoutSeconds = 30;

    /** Cesta k secret-tool, null bez něj; testy dosazují náhradní skript. */
    static String tool = findTool("secret-tool");

    /** Cesta ke gdbus (GLib) pro ověření smazání; testy dosazují náhradní skript. */
    static String gdbus = findTool("gdbus");

    /** Stav hesla v klíčence po smazání. */
    enum Presence { FOUND, ABSENT, UNKNOWN }

    private Keyring() {
    }

    static boolean available() {
        return tool != null;
    }

    /** Heslo uložené pro daný zdroj certifikátů, nebo null. */
    static char[] lookup(String source) {
        if (tool == null) {
            return null;
        }
        Result r = run(deadline(), null, tool, "lookup", "application", "libresdat", "source", source);
        if (r == null || r.exit != 0 || r.out.length == 0) {
            return null;
        }
        char[] password = new String(r.out, StandardCharsets.UTF_8).toCharArray();
        Arrays.fill(r.out, (byte) 0);
        return password;
    }

    static boolean store(String source, String label, char[] password) {
        if (tool == null) {
            return false;
        }
        byte[] bytes = new String(password).getBytes(StandardCharsets.UTF_8);
        try {
            Result r = run(deadline(), bytes, tool, "store", "--label=LibreSDAT: " + label,
                    "application", "libresdat", "source", source);
            boolean ok = r != null && r.exit == 0;
            Log.info(ok ? "Heslo uloženo do klíčenky" : "Heslo do klíčenky uložit nešlo");
            return ok;
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * Smaže heslo pro daný zdroj a ověří výsledek u služby Secret Service. ABSENT je
     * úspěch; FOUND znamená, že heslo zůstalo; UNKNOWN, že výsledek ověřit nejde (klíčenka
     * nedostupná, chybí gdbus, vypršel limit). Bez secret-tool se nemaže, jen ověří: heslo
     * uložené dřív (nebo jiným programem) se ohlásí jako FOUND.
     */
    static Presence clear(String source) {
        long deadline = deadline();
        if (tool != null) {
            run(deadline, null, tool, "clear", "application", "libresdat", "source", source);
        }
        Presence p = presence(source, deadline);
        switch (p) {
            case FOUND -> Log.warn("Heslo z klíčenky se nepodařilo smazat");
            case UNKNOWN -> Log.warn("Smazání hesla z klíčenky nejde ověřit");
            default -> { }
        }
        return p;
    }

    /** Je pro zdroj v klíčence položka LibreSDAT? Jen cesty k položkám, ne hesla. */
    static Presence presence(String source, long deadline) {
        if (gdbus == null) {
            return Presence.UNKNOWN;
        }
        Result r = run(deadline, null, gdbus, "call", "--session",
                "--timeout", String.valueOf(Math.max(1, remainingSeconds(deadline))),
                "--dest", "org.freedesktop.secrets", "--object-path", "/org/freedesktop/secrets",
                "--method", "org.freedesktop.Secret.Service.SearchItems",
                "{'application': " + gvariantString("libresdat") + ", 'source': " + gvariantString(source) + "}");
        if (r == null || r.exit != 0) {
            return Presence.UNKNOWN;
        }
        String out = new String(r.out, StandardCharsets.UTF_8).strip();
        if (out.equals("(@ao [], @ao [])")) {
            return Presence.ABSENT;
        }
        return out.contains("objectpath") ? Presence.FOUND : Presence.UNKNOWN;
    }

    /** Textový zápis řetězce GVariant (pro argument gdbus). */
    static String gvariantString(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /** Příkaz pro ruční smazání hesla (do hlášky uživateli). */
    static String manualClearCommand(String source) {
        return "secret-tool clear application libresdat source '" + source.replace("'", "'\\''") + "'";
    }

    private record Result(int exit, byte[] out) {
    }

    private static long deadline() {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
    }

    private static long remainingSeconds(long deadline) {
        return TimeUnit.NANOSECONDS.toSeconds(deadline - System.nanoTime());
    }

    /** Spustí příkaz se zbytkem společného limitu; null při chybě nebo vypršení. */
    private static Result run(long deadline, byte[] stdin, String... command) {
        long left = deadline - System.nanoTime();
        if (left <= 0) {
            Log.warn("Klíčenka neodpověděla do " + timeoutSeconds + " s");
            return null;
        }
        Process p;
        try {
            p = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        } catch (IOException e) {
            Log.error("Klíčenka nedostupná", e);
            return null;
        }
        CompletableFuture<byte[]> out = CompletableFuture.supplyAsync(() -> {
            try (InputStream in = p.getInputStream()) {
                return in.readAllBytes();
            } catch (IOException e) {
                return new byte[0];
            }
        });
        try {
            try (OutputStream in = p.getOutputStream()) {
                if (stdin != null) {
                    in.write(stdin);
                }
            }
            if (!p.waitFor(left, TimeUnit.NANOSECONDS)) {
                Log.warn("Klíčenka neodpověděla do " + timeoutSeconds + " s");
                return null;
            }
            return new Result(p.exitValue(), out.get(Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS));
        } catch (Exception e) {
            Log.error("Klíčenka nedostupná", e);
            return null;
        } finally {
            if (p.isAlive()) {
                p.destroyForcibly();
            }
        }
    }

    private static String findTool(String name) {
        String path = System.getenv("PATH");
        if (path == null || path.isEmpty()) {
            path = "/usr/bin:/bin";
        }
        for (String dir : path.split(":")) {
            Path candidate = Path.of(dir.isEmpty() ? "." : dir, name);
            if (Files.isExecutable(candidate)) {
                return candidate.toString();
            }
        }
        return null;
    }
}
