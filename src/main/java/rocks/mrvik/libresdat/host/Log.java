package rocks.mrvik.libresdat.host;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Lokální diagnostika. Texty zpráv smějí obsahovat jen provozní metadata; názvy ze stránky
 * jen ze známého slovníku ({@link #known}). Log je čitelný jen pro vlastníka (0600 v adresáři
 * 0700) a nad 1 MB se přesune na diagnostics.log.1, takže zabírá nejvýš asi 2 MB.
 */
final class Log {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    private static final Pattern ICA_FUNCTION = Pattern.compile("^Icsx[A-Z][A-Za-z0-9]{0,60}$");
    private static final long MAX_SIZE = 1024 * 1024;
    static final Set<PosixFilePermission> PRIVATE_DIR = PosixFilePermissions.fromString("rwx------");
    static final Set<PosixFilePermission> PRIVATE_FILE = PosixFilePermissions.fromString("rw-------");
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

    /**
     * Název ze stránky pro log: jen ze známého slovníku. Neznámý název se zapíše, jen když
     * má tvar jména funkce I.CA (aby šlo zjistit, kterou funkci stránka chce a LibreSDAT ji
     * neumí), jinak jen jeho délka.
     */
    static String known(String text, Set<String> vocabulary) {
        if (vocabulary.contains(text)) {
            return text;
        }
        if (ICA_FUNCTION.matcher(text).matches()) {
            return "neznámé " + text;
        }
        return "(neznámý text, " + text.length() + " znaků)";
    }

    /** Před zápisem: adresář 0700, soubor 0600, nad 1 MB se starý log přesune na .1. */
    private static boolean prepared;

    private static void prepare() throws IOException {
        Path dir = FILE.getParent();
        Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PRIVATE_DIR));
        if (!prepared) {
            Files.setPosixFilePermissions(dir, PRIVATE_DIR);
            if (Files.exists(FILE)) {
                Files.setPosixFilePermissions(FILE, PRIVATE_FILE);
            }
            prepared = true;
        }
        if (Files.exists(FILE) && Files.size(FILE) > MAX_SIZE) {
            Files.move(FILE, FILE.resolveSibling(FILE_NAME + ".1"),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
    }

    private static synchronized void write(String level, String msg) {
        String line = TS.format(LocalDateTime.now()) + " " + level + " " + msg + "\n";
        System.err.print(line);
        try {
            prepare();
            try (FileChannel ch = FileChannel.open(FILE, Set.of(StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE, StandardOpenOption.APPEND),
                    PosixFilePermissions.asFileAttribute(PRIVATE_FILE))) {
                ch.write(ByteBuffer.wrap(line.getBytes(StandardCharsets.UTF_8)));
            }
        } catch (IOException ignored) {
            // Log není kritický; chyba zápisu nesmí shodit host.
        }
    }
}
