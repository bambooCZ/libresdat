package rocks.mrvik.libresdat.host;

import java.nio.file.Path;
import java.util.List;

/**
 * Rozšíření, pro které Firefox host spustil, a přesné původy stránek, od kterých smí
 * přijímat požadavky. Firefox hostu předává dva argumenty: cestu k jeho manifestu
 * (~/.mozilla/native-messaging-hosts/&lt;jméno&gt;.json) a ID rozšíření.
 *
 * <p>Vydání a vývojové sestavení mají vlastní ID rozšíření i jméno hostu; testovací
 * stránku na localhostu přijme jen vývojová dvojice.
 */
enum Client {

    RELEASE("rocks.mrvik.libresdat", "libresdat@mrvik.rocks",
            List.of("https://sdat.cnb.cz", "https://sdatt.cnb.cz")),
    DEVELOPMENT("rocks.mrvik.libresdat.dev", "libresdat-dev@mrvik.rocks",
            List.of("https://sdat.cnb.cz", "https://sdatt.cnb.cz", "http://localhost:8765", "http://127.0.0.1:8765"));

    private final String hostName;
    private final String extensionId;
    private final List<String> origins;

    Client(String hostName, String extensionId, List<String> origins) {
        this.hostName = hostName;
        this.extensionId = extensionId;
        this.origins = origins;
    }

    String hostName() {
        return hostName;
    }

    /** Dvojice manifest a ID rozšíření z argumentů, nebo null, když nesedí na žádnou známou. */
    static Client fromArguments(String[] args) {
        if (args.length < 2 || args[0] == null || args[1] == null) {
            return null;
        }
        Path manifest = Path.of(args[0]).getFileName();
        for (Client c : values()) {
            if (manifest != null && manifest.toString().equals(c.hostName + ".json")
                    && args[1].equals(c.extensionId)) {
                return c;
            }
        }
        return null;
    }

    boolean allows(String origin) {
        return origins.contains(origin);
    }

    /** Prostředí SDAT podle původu: produkce jen sdat.cnb.cz, ostatní (sdatt, testovací stránka) test. */
    static String environment(String origin) {
        return "https://sdat.cnb.cz".equals(origin) ? "PRODUKCE" : "TEST";
    }
}
