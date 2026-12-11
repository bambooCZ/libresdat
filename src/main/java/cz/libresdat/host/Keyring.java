package cz.libresdat.host;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Hesla v klíčence uživatele (Secret Service: GNOME Keyring, KWallet…) přes nástroj secret-tool
 * z libsecret. Klíčenka se obvykle odemyká přihlášením, takže heslo k úložišti certifikátů
 * pak není potřeba zadávat. Heslo se nástroji předává přes stdin, ne v argumentech.
 * Bez secret-tool se nic neukládá a LibreSDAT se na heslo ptá jako dřív.
 */
final class Keyring {

    private static final String TOOL = findTool();

    private Keyring() {
    }

    static boolean available() {
        return TOOL != null;
    }

    /** Heslo uložené pro daný zdroj certifikátů, nebo null. */
    static char[] lookup(String source) {
        if (TOOL == null) {
            return null;
        }
        try {
            Process p = new ProcessBuilder(TOOL, "lookup", "application", "libresdat", "source", source)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            p.getOutputStream().close();
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(30, TimeUnit.SECONDS) || p.exitValue() != 0 || out.length == 0) {
                return null;
            }
            return new String(out, StandardCharsets.UTF_8).toCharArray();
        } catch (IOException | InterruptedException e) {
            Log.warn("Klíčenka nedostupná: " + e.getMessage());
            return null;
        }
    }

    static boolean store(String source, String label, char[] password) {
        if (TOOL == null) {
            return false;
        }
        try {
            Process p = new ProcessBuilder(TOOL, "store", "--label=LibreSDAT: " + label,
                    "application", "libresdat", "source", source)
                    .redirectErrorStream(true).start();
            try (OutputStream in = p.getOutputStream()) {
                byte[] bytes = new String(password).getBytes(StandardCharsets.UTF_8);
                in.write(bytes);
                java.util.Arrays.fill(bytes, (byte) 0);
            }
            p.getInputStream().readAllBytes();
            boolean ok = p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0;
            Log.info(ok ? "Heslo k " + label + " uloženo do klíčenky" : "Heslo do klíčenky uložit nešlo");
            return ok;
        } catch (IOException | InterruptedException e) {
            Log.warn("Klíčenka nedostupná: " + e.getMessage());
            return false;
        }
    }

    static void clear(String source) {
        if (TOOL == null) {
            return;
        }
        try {
            Process p = new ProcessBuilder(TOOL, "clear", "application", "libresdat", "source", source)
                    .redirectErrorStream(true).start();
            p.getOutputStream().close();
            p.getInputStream().readAllBytes();
            p.waitFor(30, TimeUnit.SECONDS);
        } catch (IOException | InterruptedException e) {
            Log.warn("Klíčenka nedostupná: " + e.getMessage());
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
