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
 * Každé volání secret-tool má celkový časový limit včetně čtení výstupu (P2-04): zaseknutá
 * klíčenka host nezablokuje, jen se heslo nenačte nebo neuloží.
 */
final class Keyring {

    /** Celkový limit jednoho volání secret-tool; testy ho zkracují. */
    static long timeoutSeconds = 30;

    /** Cesta k secret-tool, null bez něj; testy dosazují náhradní skript. */
    static String tool = findTool();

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
        Result r = run(null, tool, "lookup", "application", "libresdat", "source", source);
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
            Result r = run(bytes, tool, "store", "--label=LibreSDAT: " + label,
                    "application", "libresdat", "source", source);
            boolean ok = r != null && r.exit == 0;
            Log.info(ok ? "Heslo uloženo do klíčenky" : "Heslo do klíčenky uložit nešlo");
            return ok;
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * Smaže heslo pro daný zdroj. Vrátí true, když v klíčence po smazání žádné heslo není
     * (ověří se dotazem: návratový kód secret-tool clear to neříká spolehlivě). Bez
     * secret-tool není co mazat.
     */
    static boolean clear(String source) {
        if (tool == null) {
            return true;
        }
        run(null, tool, "clear", "application", "libresdat", "source", source);
        char[] left = lookup(source);
        if (left == null) {
            return true;
        }
        Arrays.fill(left, '\0');
        Log.warn("Heslo z klíčenky se nepodařilo smazat");
        return false;
    }

    /** Příkaz pro ruční smazání hesla (do hlášky uživateli). */
    static String manualClearCommand(String source) {
        return "secret-tool clear application libresdat source '" + source.replace("'", "'\\''") + "'";
    }

    private record Result(int exit, byte[] out) {
    }

    /** Spustí příkaz s celkovým limitem timeoutSeconds; null při chybě nebo vypršení. */
    private static Result run(byte[] stdin, String... command) {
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
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                Log.warn("Klíčenka neodpověděla do " + timeoutSeconds + " s");
                return null;
            }
            return new Result(p.exitValue(), out.get(timeoutSeconds, TimeUnit.SECONDS));
        } catch (Exception e) {
            Log.error("Klíčenka nedostupná", e);
            return null;
        } finally {
            if (p.isAlive()) {
                p.destroyForcibly();
            }
        }
    }

    private static String findTool() {
        String path = System.getenv("PATH");
        if (path == null || path.isEmpty()) {
            path = "/usr/bin:/bin";
        }
        for (String dir : path.split(":")) {
            Path candidate = Path.of(dir.isEmpty() ? "." : dir, "secret-tool");
            if (Files.isExecutable(candidate)) {
                return candidate.toString();
            }
        }
        return null;
    }
}
