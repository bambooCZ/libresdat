package rocks.mrvik.libresdat.host;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.PrintStream;

/**
 * Vstupní bod nativního hostu. Spouští ho prohlížeč přes native messaging;
 * argumenty (cesta k manifestu, ID rozšíření) nepoužíváme.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        // stdout patří protokolu. Výpisy knihoven mohou obsahovat uživatelská data.
        BufferedOutputStream protocolOut = new BufferedOutputStream(new FileOutputStream(FileDescriptor.out));
        System.setOut(new PrintStream(OutputStream.nullOutputStream()));

        Log.info("LibreSDAT host " + Version.VERSION + " spuštěn, Java " + System.getProperty("java.version"));
        try {
            NativeMessaging channel = new NativeMessaging(
                    new BufferedInputStream(new FileInputStream(FileDescriptor.in)), protocolOut);
            new Host(channel).run();
        } catch (Exception e) {
            Log.error("Host skončil chybou", e);
            System.exit(1);
        }
        Log.info("Host ukončen");
        System.exit(0);
    }
}
