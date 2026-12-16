package rocks.mrvik.libresdat.host;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Lokální diagnostika. Texty zpráv smějí obsahovat jen provozní metadata.
 */
final class Log {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Pattern IDENTIFIER = Pattern.compile("^[A-Za-z][A-Za-z0-9_.-]{0,63}$");
    static final String FILE_NAME = "diagnostics.log";
    private static final Path FILE = stateDir().resolve(FILE_NAME);

    private Log() {
    }

    static Path stateDir() {
        String xdg = System.getenv("XDG_STATE_HOME");
        Path base = (xdg != null && !xdg.isEmpty())
                ? Path.of(xdg)
                : Path.of(System.getProperty("user.home"), ".local", "state");
        return base.resolve("libresdat");
    }

    static void info(String msg) {
        write("INFO ", msg);
    }

    static void warn(String msg) {
        write("WARN ", msg);
    }

    /** Nejvýš tolik rámců zásobníku na jednu výjimku v řetězci příčin. */
    private static final int MAX_FRAMES = 15;

    static void error(String msg, Throwable t) {
        // Zpráva výjimky (getMessage, toString) může obsahovat úryvek JSON, XML nebo
        // certifikátu, proto se nezapisuje. Zásobník obsahuje jen místa v kódu.
        StringBuilder sb = new StringBuilder(msg).append(" (").append(t.getClass().getSimpleName()).append(')');
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable e = t; e != null && seen.add(e); e = e.getCause()) {
            if (e != t) {
                sb.append("\n  caused by ").append(e.getClass().getSimpleName());
            }
            StackTraceElement[] frames = e.getStackTrace();
            int shown = Math.min(frames.length, MAX_FRAMES);
            for (int i = 0; i < shown; i++) {
                sb.append("\n    at ").append(frames[i]);
            }
            if (frames.length > shown) {
                sb.append("\n    … a dalších ").append(frames.length - shown);
            }
        }
        write("ERROR", sb.toString());
    }

    static String identifier(String text) {
        return IDENTIFIER.matcher(text).matches() ? text : "(text, " + text.length() + " znaků)";
    }

    private static synchronized void write(String level, String msg) {
        String line = TS.format(LocalDateTime.now()) + " " + level + " " + msg + "\n";
        System.err.print(line);
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, line, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // Log není kritický; chyba zápisu nesmí shodit host.
        }
    }
}
