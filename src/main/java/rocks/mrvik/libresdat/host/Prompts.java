package rocks.mrvik.libresdat.host;

import java.security.cert.X509Certificate;
import java.util.List;

/**
 * Rozhodnutí, která dělá uživatel v místních dialozích hostu, ne stránka. Ve skutečném
 * běhu dialogy SWT ({@link #DIALOGS}), v testech náhrada.
 */
interface Prompts {

    /** Index vybraného certifikátu, nebo -1, když uživatel výběr zrušil. */
    int chooseIdentity(List<X509Certificate> certificates);

    /** true jen tehdy, když uživatel tento jeden podpis výslovně potvrdil. */
    boolean confirmSignature(SigningRequest request);

    Prompts DIALOGS = new Prompts() {
        @Override
        public int chooseIdentity(List<X509Certificate> certificates) {
            return Dialogs.chooseIdentity(certificates);
        }

        @Override
        public boolean confirmSignature(SigningRequest request) {
            return Dialogs.confirmSignature(request);
        }
    };
}
