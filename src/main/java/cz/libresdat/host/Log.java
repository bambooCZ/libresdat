package cz.libresdat.host;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Jednoduchý log do souboru ~/.local/state/libresdat/host.log (a na stderr, který Firefox
 * zobrazí v konzoli prohlížeče). Nikdy nezapisuje hesla ani obsah podepisovaných dat.
 */
final class Log {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Path FILE = stateDir().resolve("host.log");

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

    static void error(String msg, Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        write("ERROR", msg + "\n" + sw);
    }

    /** Zkrátí dlouhé hodnoty (např. base64 data) pro zápis do logu. */
    static String abbreviate(String s) {
        if (s == null) {
            return "null";
        }
        // Hodnoty typu cookie („název=hodnota“) nezapisujeme vůbec.
        if (s.matches("(?s)^[\\w.$-]+=.*")) {
            return "…(" + s.length() + " znaků, skryto)";
        }
        return s.length() <= 60 ? s : s.substring(0, 30) + "…(" + s.length() + " znaků)";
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
