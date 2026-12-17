package rocks.mrvik.libresdat.host;

import java.nio.file.Path;

/** Pomocný proces pro ConfigTest: jako další host přidá do konfigurace n souborů. */
public final class ConfigWriterMain {
    private ConfigWriterMain() {
    }

    public static void main(String[] args) {
        Config c = Config.at(Path.of(args[0]));
        for (int i = 0; i < Integer.parseInt(args[2]); i++) {
            c.addPkcs12(Path.of("/" + args[1] + "-" + i + ".p12"));
        }
    }
}
