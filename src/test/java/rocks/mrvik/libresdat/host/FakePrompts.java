package rocks.mrvik.libresdat.host;

import java.security.cert.X509Certificate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Náhrada dialogů: odpovědi předem, záznam toho, na co se host ptal. */
final class FakePrompts implements Prompts {

    /** Odpovědi na potvrzení podpisu v pořadí; když dojdou, odpověď je „Zrušit“. */
    final Deque<Boolean> confirmations = new ArrayDeque<>();
    /** Index certifikátu, který „uživatel“ vybere; -1 = zrušit. */
    int identityChoice = 0;
    final List<List<X509Certificate>> identityPrompts = new ArrayList<>();
    final List<SigningRequest> signingRequests = new ArrayList<>();

    FakePrompts confirm(Boolean... answers) {
        confirmations.addAll(List.of(answers));
        return this;
    }

    @Override
    public int chooseIdentity(List<X509Certificate> certificates) {
        identityPrompts.add(List.copyOf(certificates));
        return identityChoice;
    }

    @Override
    public boolean confirmSignature(SigningRequest request) {
        signingRequests.add(request);
        Boolean answer = confirmations.poll();
        return answer != null && answer;
    }
}
