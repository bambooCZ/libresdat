package cz.libresdat.host;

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

    private final int code;

    HostException(int code, String message) {
        super(message);
        this.code = code;
    }

    HostException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    int code() {
        return code;
    }
}
