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

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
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

    private static final String DSIG = "http://www.w3.org/2000/09/xmldsig#";
    private static final String SIGNED_PROPERTIES = "http://uri.etsi.org/01903#SignedProperties";
    private static final String XADES = "http://uri.etsi.org/01903/v1.3.2#";

    /**
     * Ověří oddělený XAdES podpis proti datům (P2-02). Jde o kontrolu integrity, ne důvěry:
     * podpis musí matematicky sedět a pokrývat právě dodaná data. Důvěru v certifikát
     * (vydavatel, revokace, kvalifikace) host neověřuje – SDAT si podpis po odeslání ověří sám.
     *
     * Struktura se nejdřív přečte parserem bez DOCTYPE a vnějších zdrojů: v dokumentu musí
     * být právě jeden podpis a v něm právě jedna reference na oddělená data (vedle
     * SignedProperties). Jméno v referenci se s daty neporovnává; při jediném dodaném
     * dokumentu ho DSS nepoužívá. Profil podpisu se nevyžaduje, aby změna u ČNB nerozbila
     * podepisování kvůli kontrole, která nic nechrání.
     */
    static void verifyDetached(byte[] data, byte[] signature) throws HostException {
        checkStructure(signature);
        try {
            XMLDocumentAnalyzer validator =
                    new XMLDocumentAnalyzer(new InMemoryDocument(signature, "signature.xml"));
            validator.setCertificateVerifier(new CommonCertificateVerifier());
            validator.setDetachedContents(List.of(new InMemoryDocument(data, "document")));
            List<AdvancedSignature> signatures = validator.getSignatures();
            if (signatures.size() != 1) {
                throw new HostException(HostException.VERIFY_FAILED,
                        "V dokumentu má být právě jeden podpis, je jich " + signatures.size());
            }
            AdvancedSignature sig = signatures.get(0);
            sig.checkSignatureIntegrity();
            SignatureCryptographicVerification v = sig.getSignatureCryptographicVerification();
            if (!v.isReferenceDataFound() || !v.isReferenceDataIntact() || !v.isSignatureIntact()) {
                throw new HostException(HostException.VERIFY_FAILED,
                        "Podpis neodpovídá datům: " + v.getErrorMessage());
            }
            Log.info("Podpis ověřen, data " + data.length + " B");
        } catch (HostException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new HostException(HostException.VERIFY_FAILED, "Podpis se nepodařilo ověřit: " + e.getMessage(), e);
        }
    }

    /**
     * Právě jeden ds:Signature, v něm právě jedno SignedInfo, právě jedna reference na
     * oddělená data a právě jedna reference na SignedProperties, která míří na existující
     * xades:SignedProperties v tomto podpisu.
     */
    static void checkStructure(byte[] signature) throws HostException {
        Document doc = parse(signature);
        NodeList signatures = doc.getElementsByTagNameNS(DSIG, "Signature");
        if (signatures.getLength() != 1) {
            throw new HostException(HostException.VERIFY_FAILED,
                    "V dokumentu má být právě jeden podpis, je jich " + signatures.getLength());
        }
        Element signature0 = (Element) signatures.item(0);
        Element signedInfo = null;
        int signedInfos = 0;
        for (Node n = signature0.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (isDsig(n, "SignedInfo")) {
                signedInfo = (Element) n;
                signedInfos++;
            }
        }
        if (signedInfos != 1) {
            throw new HostException(HostException.VERIFY_FAILED,
                    "Podpis má mít právě jedno SignedInfo, má jich " + signedInfos);
        }
        int dataReferences = 0;
        int propertyReferences = 0;
        for (Node n = signedInfo.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!isDsig(n, "Reference")) {
                continue;
            }
            Element ref = (Element) n;
            String uri = ref.getAttribute("URI");
            if (SIGNED_PROPERTIES.equals(ref.getAttribute("Type"))) {
                if (!uri.startsWith("#") || !hasSignedProperties(signature0, uri.substring(1))) {
                    throw new HostException(HostException.VERIFY_FAILED,
                            "Reference na SignedProperties nemíří na SignedProperties tohoto podpisu");
                }
                propertyReferences++;
                continue;
            }
            if (uri.isEmpty() || uri.startsWith("#")) {
                throw new HostException(HostException.VERIFY_FAILED,
                        "Podpis odkazuje na obsah uvnitř dokumentu, ne na oddělená data");
            }
            dataReferences++;
        }
        if (dataReferences != 1) {
            throw new HostException(HostException.VERIFY_FAILED,
                    "Podpis má mít právě jednu referenci na podepisovaná data, má jich " + dataReferences);
        }
        if (propertyReferences != 1) {
            throw new HostException(HostException.VERIFY_FAILED,
                    "Podpis má mít právě jednu referenci na SignedProperties, má jich " + propertyReferences);
        }
    }

    /** Je v podpisu xades:SignedProperties s daným Id? */
    private static boolean hasSignedProperties(Element signature, String id) {
        NodeList props = signature.getElementsByTagNameNS(XADES, "SignedProperties");
        int found = 0;
        for (int i = 0; i < props.getLength(); i++) {
            if (id.equals(((Element) props.item(i)).getAttribute("Id"))) {
                found++;
            }
        }
        return found == 1;
    }

    private static boolean isDsig(Node n, String name) {
        return n.getNodeType() == Node.ELEMENT_NODE && DSIG.equals(n.getNamespaceURI())
                && name.equals(n.getLocalName());
    }

    /** XML ze stránky: se jmennými prostory, bez DOCTYPE, entit a vnějších zdrojů. */
    private static Document parse(byte[] xml) throws HostException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            f.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            return b.parse(new ByteArrayInputStream(xml));
        } catch (ParserConfigurationException | SAXException | IOException e) {
            throw new HostException(HostException.VERIFY_FAILED, "Podpis není čitelné XML: " + e.getMessage(), e);
        }
    }
}
