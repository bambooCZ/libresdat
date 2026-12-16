package rocks.mrvik.libresdat.host;

import eu.europa.esig.dss.enumerations.DigestAlgorithm;
import eu.europa.esig.dss.enumerations.SignatureLevel;
import eu.europa.esig.dss.enumerations.SignaturePackaging;
import eu.europa.esig.dss.model.DSSDocument;
import eu.europa.esig.dss.model.InMemoryDocument;
import eu.europa.esig.dss.model.SignatureValue;
import eu.europa.esig.dss.model.ToBeSigned;
import eu.europa.esig.dss.spi.validation.CommonCertificateVerifier;
import eu.europa.esig.dss.spi.signature.AdvancedSignature;
import eu.europa.esig.dss.model.signature.SignatureCryptographicVerification;
import eu.europa.esig.dss.xades.validation.XMLDocumentAnalyzer;
import eu.europa.esig.dss.xades.XAdESSignatureParameters;
import eu.europa.esig.dss.xades.signature.XAdESService;

import java.io.IOException;
import java.io.InputStream;
import java.util.Date;
import java.util.List;

/**
 * XAdES Baseline-B, oddělený (detached) podpis se SHA-256 – parametry, které ČNB požaduje
 * pro vstupní zprávy SDAT (stejné jako ve své utilitě sdat-xades-podpis.jar).
 */
final class Signer {

    private Signer() {
    }

    /** Název dokumentu v podpisu (URI reference): jak ho dodala stránka, prázdný jako „document“. */
    static String documentName(String uri) {
        return uri == null || uri.isEmpty() ? "document" : uri;
    }

    static byte[] xadesDetached(CertStore.Entry signer, byte[] data, String uri) throws HostException {
        String name = documentName(uri);
        try {
            XAdESSignatureParameters params = new XAdESSignatureParameters();
            params.setSignatureLevel(SignatureLevel.XAdES_BASELINE_B);
            params.setSignaturePackaging(SignaturePackaging.DETACHED);
            params.setDigestAlgorithm(DigestAlgorithm.SHA256);
            // DSS 6 má pro digest certifikátu výchozí SHA-512; utilita ČNB (DSS 5.4) dává SHA-256.
            params.setTokenReferencesDigestAlgorithm(DigestAlgorithm.SHA256);
            params.setSigningCertificateDigestMethod(DigestAlgorithm.SHA256);
            params.bLevel().setSigningDate(new Date());
            params.setSigningCertificate(signer.key().getCertificate());
            params.setCertificateChain(signer.key().getCertificateChain());

            XAdESService service = new XAdESService(new CommonCertificateVerifier());
            DSSDocument document = new InMemoryDocument(data, name);
            ToBeSigned toBeSigned = service.getDataToSign(document, params);
            SignatureValue value = signer.token().sign(toBeSigned, DigestAlgorithm.SHA256, signer.key());
            DSSDocument signed = service.signDocument(document, params, value);
            try (InputStream in = signed.openStream()) {
                byte[] xml = in.readAllBytes();
                Log.info("Podpis vytvořen (" + xml.length + " B)");
                return xml;
            }
        } catch (IOException | RuntimeException e) {
            throw new HostException(HostException.SIGNING_FAILED, "Podpis se nepodařilo vytvořit: " + e.getMessage(), e);
        }
    }

    /**
     * Ověří oddělený XAdES podpis proti datům: podpis musí matematicky sedět a všechny
     * reference musí odpovídat datům. Důvěru v řetězec certifikátů (TSL, revokace)
     * se nekontroluje – SDAT si stejně podpis po odeslání ověří sám.
     */
    static void verifyDetached(byte[] data, byte[] signature) throws HostException {
        try {
            XMLDocumentAnalyzer validator =
                    new XMLDocumentAnalyzer(new InMemoryDocument(signature, "signature.xml"));
            validator.setCertificateVerifier(new CommonCertificateVerifier());
            validator.setDetachedContents(List.of(new InMemoryDocument(data, detachedName(signature))));
            List<AdvancedSignature> signatures = validator.getSignatures();
            if (signatures.isEmpty()) {
                throw new HostException(HostException.VERIFY_FAILED, "V dokumentu není žádný podpis");
            }
            for (AdvancedSignature sig : signatures) {
                sig.checkSignatureIntegrity();
                SignatureCryptographicVerification v = sig.getSignatureCryptographicVerification();
                if (!v.isReferenceDataFound() || !v.isReferenceDataIntact() || !v.isSignatureIntact()) {
                    throw new HostException(HostException.VERIFY_FAILED,
                            "Podpis neodpovídá datům: " + v.getErrorMessage());
                }
            }
            Log.info("Podpis ověřen (" + signatures.size() + "×), data " + data.length + " B");
        } catch (HostException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new HostException(HostException.VERIFY_FAILED, "Podpis se nepodařilo ověřit: " + e.getMessage(), e);
        }
    }

    /** URI první reference na oddělená data, aby je DSS spároval podle jména. */
    private static String detachedName(byte[] signature) {
        String xml = new String(signature, java.nio.charset.StandardCharsets.UTF_8);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("<(?:\\w+:)?Reference\\b[^>]*\\bURI=\"([^\"#][^\"]*)\"").matcher(xml);
        return m.find() ? java.net.URLDecoder.decode(m.group(1), java.nio.charset.StandardCharsets.UTF_8) : "document";
    }
}
