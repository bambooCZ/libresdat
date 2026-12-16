package rocks.mrvik.libresdat.host;

import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.concurrent.TimeUnit;

/** Převody certifikátů a hodnoty, které stránka čte (IcsxCertificateGetValue, ValueTypes v JSON). */
final class CertInfo {

    /** Hodnoty výčtu CERTVAL_* z ICAClientSign.js. */
    private static final String[] PARTS = {
        null, "SN_DEC", "SN_HEX", "CN", "SUBJECT_DN", "ISSUER_DN", "CHECK_VALIDITY",
        "DAYS_TO_NOTAFTER", "NOTBEFORE", "NOTAFTER", "SHA1_HASH_HEX", "QUALIFIED", "QUALIFIED_ON_QSCD",
        "IK_MPSV", "CHECK_SHA256_SUPPORT", "ICA_CARD_NUMBER",
    };

    private static final String OID_QC_STATEMENTS = "1.3.6.1.5.5.7.1.3";
    /** DER kódování OID 0.4.0.1862.1.4 (QcSSCD – klíč v kvalifikovaném zařízení). */
    private static final byte[] DER_QC_SSCD = {0x06, 0x06, 0x04, 0x00, (byte) 0x8E, 0x46, 0x01, 0x04};

    private CertInfo() {
    }

    static X509Certificate parsePem(String pem) throws HostException {
        if (pem == null || pem.isBlank()) {
            // SDAT se po načtení stránky ptá na údaje ještě nevybraného certifikátu; není to chyba.
            throw new HostException(HostException.BAD_PARAMS, "Žádný certifikát (stránka ho ještě nevybrala)", true);
        }
        try {
            String body = pem.replaceAll("-----(BEGIN|END) CERTIFICATE-----", "").replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(body);
            return (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(new ByteArrayInputStream(der));
        } catch (IllegalArgumentException | CertificateException e) {
            throw new HostException(HostException.BAD_PARAMS, "Neplatný certifikát (PEM)", e);
        }
    }

    static String toPem(X509Certificate cert) {
        try {
            String b64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                    .encodeToString(cert.getEncoded());
            return "-----BEGIN CERTIFICATE-----\n" + b64 + "\n-----END CERTIFICATE-----\n";
        } catch (java.security.cert.CertificateEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static String value(X509Certificate cert, int part) {
        String name = part > 0 && part < PARTS.length ? PARTS[part] : null;
        return name == null ? "" : valueByName(cert, name);
    }

    static String valueByName(X509Certificate cert, String name) {
        switch (name) {
            case "SN_DEC":
                return cert.getSerialNumber().toString();
            case "SN_HEX":
                return cert.getSerialNumber().toString(16).toUpperCase();
            case "CN":
                return rdn(cert.getSubjectX500Principal().getName(), "CN");
            case "SUBJECT_DN":
                return cert.getSubjectX500Principal().getName();
            case "ISSUER_DN":
                return cert.getIssuerX500Principal().getName();
            case "CHECK_VALIDITY":
                return isTimeValid(cert) ? "1" : "0";
            case "DAYS_TO_NOTAFTER":
                return String.valueOf(TimeUnit.MILLISECONDS.toDays(
                        cert.getNotAfter().getTime() - System.currentTimeMillis()));
            case "NOTBEFORE":
                return formatDate(cert.getNotBefore());
            case "NOTAFTER":
                return formatDate(cert.getNotAfter());
            case "SHA1_HASH_HEX":
                // Otisk (thumbprint) certifikátu, jak ho ukazují Windows: SHA-1 z DER, hex velkými.
                return sha1Hex(cert);
            case "CHECK_SHA256_SUPPORT":
                return "1";
            case "IK_MPSV":
            case "ICA_CARD_NUMBER":
                // Identifikátor MPSV a číslo karty I.CA nemáme odkud vzít.
                return "";
            case "QUALIFIED":
                return cert.getExtensionValue(OID_QC_STATEMENTS) != null ? "1" : "0";
            case "QUALIFIED_ON_QSCD":
                return isQscd(cert) ? "1" : "0";
            default:
                Log.warn("Neznámá položka certifikátu: " + Log.identifier(name));
                return "";
        }
    }

    private static String sha1Hex(X509Certificate cert) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-1").digest(cert.getEncoded());
            return java.util.HexFormat.of().withUpperCase().formatHex(digest);
        } catch (java.security.GeneralSecurityException e) {
            Log.error("Otisk certifikátu nelze spočítat", e);
            return "";
        }
    }

    static boolean isTimeValid(X509Certificate cert) {
        Date now = new Date();
        return !now.before(cert.getNotBefore()) && !now.after(cert.getNotAfter());
    }

    private static boolean isQscd(X509Certificate cert) {
        byte[] ext = cert.getExtensionValue(OID_QC_STATEMENTS);
        if (ext == null) {
            return false;
        }
        outer:
        for (int i = 0; i <= ext.length - DER_QC_SSCD.length; i++) {
            for (int j = 0; j < DER_QC_SSCD.length; j++) {
                if (ext[i + j] != DER_QC_SSCD[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    /**
     * DN pro člověka: atributy podle jména i tam, kde je Java vypisuje jako OID s hex
     * hodnotou (sériové číslo, IČ, jméno a příjmení v kvalifikovaných certifikátech).
     */
    static String readableName(javax.security.auth.x500.X500Principal principal) {
        try {
            org.bouncycastle.asn1.x500.X500Name name =
                    org.bouncycastle.asn1.x500.X500Name.getInstance(principal.getEncoded());
            java.util.StringJoiner joined = new java.util.StringJoiner(", ");
            for (org.bouncycastle.asn1.x500.RDN rdn : name.getRDNs()) {
                for (org.bouncycastle.asn1.x500.AttributeTypeAndValue atv : rdn.getTypesAndValues()) {
                    String key = org.bouncycastle.asn1.x500.style.BCStyle.INSTANCE.oidToDisplayName(atv.getType());
                    String value = atv.getValue() instanceof org.bouncycastle.asn1.ASN1String text
                            ? text.getString()
                            : org.bouncycastle.asn1.x500.style.IETFUtils.valueToString(atv.getValue());
                    joined.add((key != null ? key : atv.getType().getId()) + "=" + value);
                }
            }
            return joined.toString();
        } catch (RuntimeException e) {
            return principal.getName();
        }
    }

    /** Hodnota CN z DN, nebo celé DN, když CN nemá. */
    static String commonName(String dn) {
        String cn = rdn(dn, "CN");
        return cn.isEmpty() ? dn : cn;
    }

    private static String formatDate(Date d) {
        return new SimpleDateFormat("dd.MM.yyyy HH:mm:ss").format(d);
    }

    private static String rdn(String dn, String type) {
        try {
            for (Rdn r : new LdapName(dn).getRdns()) {
                if (r.getType().equalsIgnoreCase(type)) {
                    return String.valueOf(r.getValue());
                }
            }
        } catch (InvalidNameException e) {
            Log.warn("Nelze rozebrat identitu v certifikátu");
        }
        return "";
    }
}
