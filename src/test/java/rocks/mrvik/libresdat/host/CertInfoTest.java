package rocks.mrvik.libresdat.host;

import org.bouncycastle.asn1.x509.KeyUsage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CertInfoTest {

    private static X509Certificate cert;

    @BeforeAll
    static void create() throws Exception {
        cert = TestCertificates.valid(0x1234).cert();
    }

    @Test
    void pemRoundTrip() throws HostException {
        assertEquals(cert, CertInfo.parsePem(CertInfo.toPem(cert)));
    }

    @Test
    void emptyPemIsExpectedError() {
        HostException e = assertThrows(HostException.class, () -> CertInfo.parsePem(""));
        assertEquals(HostException.BAD_PARAMS, e.code());
        assertTrue(e.expected());
    }

    @Test
    void invalidPemIsError() {
        HostException e = assertThrows(HostException.class,
                () -> CertInfo.parsePem("-----BEGIN CERTIFICATE-----\nnení base64\n-----END CERTIFICATE-----"));
        assertEquals(HostException.BAD_PARAMS, e.code());
    }

    @Test
    void identityValues() {
        assertEquals("4660", CertInfo.valueByName(cert, "SN_DEC"));
        assertEquals("1234", CertInfo.valueByName(cert, "SN_HEX"));
        assertEquals("LibreSDAT Test", CertInfo.valueByName(cert, "CN"));
        assertEquals("C=CZ,O=Zkouska,CN=LibreSDAT Test", CertInfo.valueByName(cert, "SUBJECT_DN"));
        assertEquals("C=CZ,O=Zkouska,CN=LibreSDAT Test", CertInfo.valueByName(cert, "ISSUER_DN"));
    }

    /** Hodnoty podle čísla CERTVAL_* z ICAClientSign.js. */
    @Test
    void valuesByIndex() {
        assertEquals("4660", CertInfo.value(cert, 1));
        assertEquals("LibreSDAT Test", CertInfo.value(cert, 3));
        assertEquals("", CertInfo.value(cert, 0));
        assertEquals("", CertInfo.value(cert, 99));
    }

    @Test
    void thumbprintIsSha1OfDer() throws Exception {
        String expected = HexFormat.of().withUpperCase()
                .formatHex(MessageDigest.getInstance("SHA-1").digest(cert.getEncoded()));
        assertEquals(expected, CertInfo.valueByName(cert, "SHA1_HASH_HEX"));
    }

    @Test
    void timeValidity() throws Exception {
        Instant now = Instant.now();
        int usage = KeyUsage.digitalSignature;
        X509Certificate expired = TestCertificates.create(2, now.minus(Duration.ofDays(30)),
                now.minus(Duration.ofDays(1)), usage).cert();
        X509Certificate notYet = TestCertificates.create(3, now.plus(Duration.ofDays(1)),
                now.plus(Duration.ofDays(30)), usage).cert();
        assertEquals("1", CertInfo.valueByName(cert, "CHECK_VALIDITY"));
        assertEquals("0", CertInfo.valueByName(expired, "CHECK_VALIDITY"));
        assertEquals("0", CertInfo.valueByName(notYet, "CHECK_VALIDITY"));
    }

    @Test
    void certificateWithoutQcStatementsIsNotQualified() {
        assertEquals("0", CertInfo.valueByName(cert, "QUALIFIED"));
        assertEquals("0", CertInfo.valueByName(cert, "QUALIFIED_ON_QSCD"));
    }
    /** Atributy kvalifikovaných certifikátů podle jména, ne jako OID s hex hodnotou. */
    @Test
    void readableNameDecodesQualifiedCertificateAttributes() throws Exception {
        javax.security.auth.x500.X500Principal p = new javax.security.auth.x500.X500Principal(
                "SERIALNUMBER=ICA - 10753990, OID.2.5.4.97=NTRCZ-06678815, SURNAME=Mrvík, GIVENNAME=Jan, "
                + "O=\"První certifikační autorita, a.s.\", CN=Jan Mrvík, C=CZ");
        String shown = CertInfo.readableName(p);
        assertTrue(shown.contains("SERIALNUMBER=ICA - 10753990"), shown);
        assertTrue(shown.contains("organizationIdentifier=NTRCZ-06678815"), shown);
        assertTrue(shown.contains("SURNAME=Mrvík"), shown);
        assertTrue(shown.contains("O=První certifikační autorita, a.s."), shown);
        assertTrue(!shown.contains("#"), "žádné hex hodnoty: " + shown);
    }
}
