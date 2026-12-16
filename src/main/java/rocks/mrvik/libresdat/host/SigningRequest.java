package rocks.mrvik.libresdat.host;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.HexFormat;

/**
 * Jeden podpis ke schválení: přesné bajty, které se podepíší, a s čím. Po souhlasu se
 * podepisuje právě {@link #data()}; dialog z nich počítá otisk a ukládá je do souboru.
 *
 * @param origin      původ stránky z úvodní zprávy (ověřený rozšířením i hostem)
 * @param environment PRODUKCE nebo TEST podle původu
 * @param cert        certifikát, kterým se podepíše
 * @param name        název dokumentu, jak ho dodala stránka (a jak bude v podpisu)
 * @param data        přesná data k podpisu; nikdo je nesmí měnit
 */
record SigningRequest(String origin, String environment, X509Certificate cert, String name, byte[] data) {

    /** SHA-256 dat, hex velkými písmeny po dvojicích oddělených mezerou. */
    String dataSha256() {
        return hex(sha256(data));
    }

    /** SHA-256 certifikátu (DER), stejný formát. */
    String certSha256() {
        try {
            return hex(sha256(cert.getEncoded()));
        } catch (CertificateEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] sha256(byte[] bytes) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] digest) {
        return HexFormat.ofDelimiter(" ").withUpperCase().formatHex(digest);
    }

    /**
     * Název ze stránky pro zobrazení: bez řídicích znaků a znaků pro změnu směru textu,
     * nejvýš 200 znaků. Stránka ho může zvolit libovolně.
     */
    String displayName() {
        String clean = name.replaceAll("[\\p{Cc}\\p{Cf}]", "?");
        return clean.length() > 200 ? clean.substring(0, 200) + "…" : clean;
    }

    /** Návrh jména souboru pro uložení dat: jen poslední část názvu a bez nebezpečných znaků. */
    String suggestedFileName() {
        String base = name.replaceAll("[\\p{Cc}\\p{Cf}]", "").replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1).trim();
        if (base.isEmpty() || base.equals(".") || base.equals("..")) {
            return "data-k-podpisu.bin";
        }
        return base.length() > 100 ? base.substring(0, 100) : base;
    }
}
