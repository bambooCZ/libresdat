package rocks.mrvik.libresdat.host;

import org.bouncycastle.asn1.x509.KeyUsage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * P1-06: QUALIFIED a QUALIFIED_ON_QSCD podle rozboru QCStatements (ETSI EN 319 412-5),
 * CHECK_SHA256_SUPPORT podle typu klíče, kontrola certifikátu před podpisem.
 * Očekávané výsledky: QcCompliance = kvalifikovaný; QcCompliance + QcSSCD = kvalifikovaný
 * v QSCD; cokoli jiného (i samotné QcSSCD, jiné nebo poškozené QCStatements) = ne.
 */
class QualifiedCertificateTest {

    private static final String COMPLIANCE = "0.4.0.1862.1.1";
    private static final String SSCD = "0.4.0.1862.1.4";
    private static final String QC_TYPE = "0.4.0.1862.1.6";
    private static final String PDS = "0.4.0.1862.1.5";

    private static String qualified(X509Certificate cert) {
        return CertInfo.valueByName(cert, "QUALIFIED") + CertInfo.valueByName(cert, "QUALIFIED_ON_QSCD");
    }

    @ParameterizedTest(name = "{0} → QUALIFIED {1}, QSCD {2}")
    @CsvSource({
        "'',                                         0, 0",
        "'" + COMPLIANCE + "',                       1, 0",
        "'" + SSCD + "',                             0, 0",
        "'" + COMPLIANCE + " " + SSCD + "',          1, 1",
        "'" + COMPLIANCE + " " + QC_TYPE + " " + PDS + "', 1, 0",
        "'" + QC_TYPE + " " + PDS + "',              0, 0",
    })
    void qcStatements(String oids, int expectedQualified, int expectedQscd) throws Exception {
        String[] list = oids.isBlank() ? new String[0] : oids.trim().split(" ");
        X509Certificate cert = TestCertificates.withQcStatements(1, list).cert();
        assertEquals("" + expectedQualified + expectedQscd, qualified(cert));
    }

    @Test
    void withoutQcStatementsExtension() throws Exception {
        assertEquals("00", qualified(TestCertificates.valid(2).cert()));
    }

    @Test
    void damagedQcStatementsAreNotQualified() throws Exception {
        // Bajty, které obsahují DER OID QcSSCD i QcCompliance, ale nejsou platná sekvence QCStatements.
        byte[] damaged = {0x04, 0x10, 0x06, 0x06, 0x04, 0x00, (byte) 0x8E, 0x46, 0x01, 0x04,
            0x06, 0x06, 0x04, 0x00, (byte) 0x8E, 0x46, 0x01, 0x01};
        assertEquals("00", qualified(TestCertificates.withRawQcStatements(3, damaged).cert()));
    }

    @Test
    void sha256SupportByKeyType() throws Exception {
        assertEquals("1", CertInfo.valueByName(TestCertificates.valid(4).cert(), "CHECK_SHA256_SUPPORT"));
        assertEquals("1", CertInfo.valueByName(TestCertificates.ec(5).cert(), "CHECK_SHA256_SUPPORT"));
    }

    @Test
    void validCertificateIsUsableForSigning() throws Exception {
        assertDoesNotThrow(() -> CertInfo.checkUsableForSigning(TestCertificates.valid(6).cert()));
    }

    @Test
    void expiredNotYetValidAndWrongKeyUsageAreRejected() throws Exception {
        Instant now = Instant.now();
        X509Certificate expired = TestCertificates.create(7, now.minus(Duration.ofDays(30)),
                now.minus(Duration.ofDays(1)), KeyUsage.digitalSignature).cert();
        X509Certificate notYet = TestCertificates.create(8, now.plus(Duration.ofDays(1)),
                now.plus(Duration.ofDays(30)), KeyUsage.digitalSignature).cert();
        X509Certificate encryptionOnly = TestCertificates.create(9, now.minus(Duration.ofDays(1)),
                now.plus(Duration.ofDays(30)), KeyUsage.keyEncipherment).cert();
        for (X509Certificate cert : new X509Certificate[] {expired, notYet, encryptionOnly}) {
            HostException e = assertThrows(HostException.class, () -> CertInfo.checkUsableForSigning(cert));
            assertEquals(HostException.CERT_NOT_USABLE, e.code());
        }
    }
}
