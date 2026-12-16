package rocks.mrvik.libresdat.host;

import eu.europa.esig.dss.token.DSSPrivateKeyEntry;
import eu.europa.esig.dss.token.Pkcs12SignatureToken;
import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.asn1.x509.Extension;
import org.bouncycastle.asn1.x509.KeyUsage;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;

import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Zkušební klíče a certifikáty, vytvořené při každém běhu testů. V repozitáři žádný
 * klíč není.
 */
final class TestCertificates {

    static final String SUBJECT = "CN=LibreSDAT Test,O=Zkouska,C=CZ";
    static final char[] PASSWORD = "test".toCharArray();

    private TestCertificates() {
    }

    record Identity(KeyPair keys, X509Certificate cert) {
    }

    /** Certifikát RSA 2048 platný od včerejška na rok, s použitím klíče pro podpis. */
    static Identity valid(long serial) throws Exception {
        Instant now = Instant.now();
        return create(serial, now.minus(Duration.ofDays(1)), now.plus(Duration.ofDays(365)),
                KeyUsage.digitalSignature | KeyUsage.nonRepudiation);
    }

    static Identity create(long serial, Instant notBefore, Instant notAfter, int keyUsage) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair keys = generator.generateKeyPair();
        X500Name name = new X500Name(SUBJECT);
        JcaX509v3CertificateBuilder builder = new JcaX509v3CertificateBuilder(name, BigInteger.valueOf(serial),
                Date.from(notBefore), Date.from(notAfter), name, keys.getPublic());
        builder.addExtension(Extension.keyUsage, true, new KeyUsage(keyUsage));
        X509Certificate cert = new JcaX509CertificateConverter().getCertificate(
                builder.build(new JcaContentSignerBuilder("SHA256withRSA").build(keys.getPrivate())));
        return new Identity(keys, cert);
    }

    /** Uloží identity do souboru PKCS#12 s heslem {@link #PASSWORD}. */
    static Path pkcs12(Identity identity, Path directory) throws Exception {
        return pkcs12(java.util.List.of(identity), directory);
    }

    static Path pkcs12(java.util.List<Identity> identities, Path directory) throws Exception {
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        for (int i = 0; i < identities.size(); i++) {
            Identity identity = identities.get(i);
            store.setKeyEntry("test" + i, identity.keys().getPrivate(), PASSWORD, new Certificate[] {identity.cert()});
        }
        Path file = Files.createTempFile(directory, "test", ".p12");
        try (OutputStream out = Files.newOutputStream(file)) {
            store.store(out, PASSWORD);
        }
        return file;
    }

    /** Zdroj certifikátů (soubor PKCS#12) s danými identitami, otevřený jako v CertStore. */
    static Pkcs12SignatureToken token(java.util.List<Identity> identities, Path directory) throws Exception {
        return new Pkcs12SignatureToken(pkcs12(identities, directory).toFile(), new KeyStore.PasswordProtection(PASSWORD));
    }

    /** Podepisující identita tak, jak ji vrací CertStore. */
    static CertStore.Entry signer(Identity identity, Path directory) throws Exception {
        Pkcs12SignatureToken token = new Pkcs12SignatureToken(pkcs12(identity, directory).toFile(),
                new KeyStore.PasswordProtection(PASSWORD));
        DSSPrivateKeyEntry key = token.getKeys().get(0);
        X509Certificate cert = key.getCertificate().getCertificate();
        return new CertStore.Entry(token, key, cert, CertInfo.toPem(cert));
    }
}
