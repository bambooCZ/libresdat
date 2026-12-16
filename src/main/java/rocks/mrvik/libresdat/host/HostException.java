package rocks.mrvik.libresdat.host;

/** Chyba, kterou vracíme stránce jako nenulový návratový kód volané funkce. */
final class HostException extends Exception {

    static final int GENERAL = 9001;
    static final int NOT_IMPLEMENTED = 9002;
    static final int BAD_PARAMS = 9003;
    static final int CANCELLED = 9004;
    static final int NO_CERTIFICATE = 9005;
    static final int NO_CONTENT = 9006;
    static final int SIGNING_FAILED = 9007;
    static final int KEYSTORE = 9008;
    static final int VERIFY_FAILED = 9009;
    static final int CERT_NOT_USABLE = 9010;
    static final int DIALOG_UNAVAILABLE = 9011;

    /**
     * Text chyby pro stránku (IcsxGetErrorMessage, GetHostErrorString): pevný podle kódu.
     * Nic z počítače, z výjimek ani z dat; podrobnosti jsou jen v místním logu.
     */
    static String publicText(int code) {
        return switch (code) {
            case GENERAL -> "Neočekávaná chyba LibreSDAT, podrobnosti jsou v jeho diagnostickém logu.";
            case NOT_IMPLEMENTED -> "LibreSDAT tuto funkci nepodporuje.";
            case BAD_PARAMS -> "Neplatné parametry volání.";
            case CANCELLED -> "Zrušeno uživatelem.";
            case NO_CERTIFICATE -> "Certifikát pro podpis není vybraný nebo dostupný.";
            case NO_CONTENT -> "Data nejsou k dispozici.";
            case SIGNING_FAILED -> "Podpis se nepodařilo vytvořit.";
            case KEYSTORE -> "Úložiště certifikátů není dostupné.";
            case VERIFY_FAILED -> "Podpis neodpovídá datům.";
            case CERT_NOT_USABLE -> "Certifikát nelze k podpisu použít (platnost nebo použití klíče).";
            case DIALOG_UNAVAILABLE -> "Okno LibreSDAT nejde otevřít, podrobnosti jsou v jeho diagnostickém logu.";
            default -> "Chyba LibreSDAT č. " + code + ".";
        };
    }

    private final int code;
    private final boolean expected;

    HostException(int code, String message) {
        this(code, message, false);
    }

    /** expected: běžná situace (ne chyba), host ji zaloguje jen jako INFO. */
    HostException(int code, String message, boolean expected) {
        super(message);
        this.code = code;
        this.expected = expected;
    }

    HostException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.expected = false;
    }

    int code() {
        return code;
    }

    boolean expected() {
        return expected;
    }
}
