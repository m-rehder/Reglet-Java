package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import java.io.ByteArrayInputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PSSParameterSpec;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/** Verifies a CMS SignedData (detached PDF signature or time-stamp token): digest, signature value, signer certificate. */
final class PdfCmsVerifier {
    private static final String SIGNED_DATA_OID = "1.2.840.113549.1.7.2";
    private static final String CONTENT_TYPE_OID = "1.2.840.113549.1.9.3";
    private static final String MESSAGE_DIGEST_OID = "1.2.840.113549.1.9.4";
    private static final String SIGNING_TIME_OID = "1.2.840.113549.1.9.5";
    private static final String TIMESTAMP_TOKEN_OID = "1.2.840.113549.1.9.16.2.14";
    private static final String TST_INFO_OID = "1.2.840.113549.1.9.16.1.4";
    private static final String RSA_OID = "1.2.840.113549.1.1.1";
    private static final String RSA_PSS_OID = "1.2.840.113549.1.1.10";
    private static final String EC_PUBLIC_KEY_OID = "1.2.840.10045.2.1";

    private PdfCmsVerifier() {}

    /** The JCA digest names standing in for .NET HashAlgorithmName. */
    enum Hash {
        SHA256("SHA-256"), SHA384("SHA-384"), SHA512("SHA-512");

        final String jca;

        Hash(String jca) {
            this.jca = jca;
        }
    }

    static final class CmsResult {
        final List<String> problems = new ArrayList<>();
        final List<X509Certificate> certificates = new ArrayList<>();
        X509Certificate signer;
        String contentType = "";
        byte[] content;
        byte[] signatureValue = new byte[0];
        OffsetDateTime signingTime;
        byte[] timestampToken;
    }

    record TimestampResult(OffsetDateTime time, X509Certificate authority, List<X509Certificate> certificates) {}

    static CmsResult verify(byte[] cms, Function<Hash, byte[]> detachedDigest) {
        CmsResult result = new CmsResult();
        try {
            verifyCore(cms, detachedDigest, result, 0);
        } catch (DocumentValidationException exception) {
            result.problems.add(exception.getMessage());
        } catch (GeneralSecurityException exception) {
            result.problems.add("PDF signature: the cryptographic check failed (" + exception.getMessage() + ").");
        }
        return result;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    private static void verifyCore(byte[] cms, Function<Hash, byte[]> detachedDigest, CmsResult result, int depth) throws GeneralSecurityException {
        DerNode root = DerNode.parse(cms, 0, cms.length);
        List<DerNode> rootChildren = root.tag() == 0x30 ? root.children() : List.of();
        if (rootChildren.size() < 2 || !SIGNED_DATA_OID.equals(rootChildren.get(0).oidValue()) || rootChildren.get(1).tag() != 0xA0) {
            throw new DocumentValidationException("PDF signature: the contents are not a CMS SignedData.");
        }
        List<DerNode> wrapper = rootChildren.get(1).children();
        DerNode signedData = wrapper.isEmpty() ? null : wrapper.get(0);
        if (signedData == null || signedData.tag() != 0x30) {
            throw new DocumentValidationException("PDF signature: the SignedData is empty.");
        }
        List<DerNode> parts = signedData.children();
        if (parts.size() < 4) {
            throw new DocumentValidationException("PDF signature: the SignedData is incomplete.");
        }
        // version, digestAlgorithms, encapContentInfo, [0] certificates, [1] crls, signerInfos.
        List<DerNode> encapsulated = parts.get(2).children();
        result.contentType = !encapsulated.isEmpty() ? encapsulated.get(0).oidValue() : "";
        byte[] content = null;
        if (encapsulated.size() > 1 && encapsulated.get(1).tag() == 0xA0 && !encapsulated.get(1).children().isEmpty()) {
            content = encapsulated.get(1).children().get(0).octetValue();
        }
        result.content = content;
        DerNode signerInfos = null;
        for (DerNode part : parts.subList(3, parts.size())) {
            if (part.tag() == 0xA0) {
                for (DerNode certificate : part.children()) {
                    if (certificate.tag() != 0x30) {
                        continue;
                    }
                    try {
                        result.certificates.add((X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(certificate.raw())));
                    } catch (CertificateException exception) {
                        result.problems.add("PDF signature: a certificate of the signature is not valid X.509.");
                    }
                }
            } else if (part.tag() == 0x31) {
                signerInfos = part;
            }
        }
        List<DerNode> signers = signerInfos == null ? List.of() : signerInfos.children();
        if (signers.isEmpty()) {
            throw new DocumentValidationException("PDF signature: the signature has no signer.");
        }
        if (signers.size() > 1) {
            result.problems.add("PDF signature: only the first of several signers is checked.");
        }
        verifySigner(signers.get(0), content, detachedDigest, result, depth);
    }

    private static void verifySigner(DerNode signer, byte[] content, Function<Hash, byte[]> detachedDigest, CmsResult result, int depth) throws GeneralSecurityException {
        List<DerNode> fields = signer.children();
        int index = 0;
        if (fields.size() < 5 || fields.get(index++).tag() != 0x02) {
            throw new DocumentValidationException("PDF signature: the signer information is incomplete.");
        }
        DerNode identifier = fields.get(index++);
        DerNode digestAlgorithm = fields.get(index++);
        DerNode signedAttributes = fields.get(index).tag() == 0xA0 ? fields.get(index++) : null;
        if (index + 1 >= fields.size()) {
            throw new DocumentValidationException("PDF signature: the signer information is incomplete.");
        }
        DerNode signatureAlgorithm = fields.get(index++);
        byte[] signature = fields.get(index++).octetValue();
        DerNode unsignedAttributes = index < fields.size() && fields.get(index).tag() == 0xA1 ? fields.get(index) : null;
        result.signatureValue = signature;
        List<DerNode> digestParts = digestAlgorithm.children();
        Hash hash = hashOf(!digestParts.isEmpty() ? digestParts.get(0).oidValue() : "");
        if (hash == null) {
            result.problems.add("PDF signature: the digest algorithm is not supported (SHA-256, SHA-384 and SHA-512 are).");
            return;
        }
        byte[] contentDigest = content != null ? hashData(hash, content) : detachedDigest != null ? detachedDigest.apply(hash) : null;
        if (contentDigest == null) {
            result.problems.add("PDF signature: the signature has no content to check.");
            return;
        }
        X509Certificate signerCertificate = findCertificate(identifier, result.certificates);
        result.signer = signerCertificate;
        if (signerCertificate == null) {
            result.problems.add("PDF signature: the certificate of the signer is not part of the signature.");
        }
        byte[] signedBytes;
        if (signedAttributes != null) {
            byte[] messageDigest = null;
            for (DerNode attribute : signedAttributes.children()) {
                List<DerNode> pair = attribute.children();
                if (pair.size() != 2 || pair.get(1).children().isEmpty()) {
                    continue;
                }
                DerNode value = pair.get(1).children().get(0);
                String oid = pair.get(0).oidValue();
                if (MESSAGE_DIGEST_OID.equals(oid)) {
                    messageDigest = value.octetValue();
                } else if (SIGNING_TIME_OID.equals(oid)) {
                    result.signingTime = utc(value.timeValue());
                } else if (CONTENT_TYPE_OID.equals(oid)) {
                    String type = value.oidValue();
                    if (type != null && !type.isEmpty() && !result.contentType.isEmpty() && !type.equals(result.contentType)) {
                        result.problems.add("PDF signature: the signed content type differs from the content type of the signature.");
                    }
                }
            }
            if (messageDigest == null) {
                result.problems.add("PDF signature: the signed attributes carry no message digest.");
            } else if (!MessageDigest.isEqual(messageDigest, contentDigest)) {
                result.problems.add("PDF signature: the document was changed after signing (the digest does not match the signed bytes).");
            }
            // The signature covers the attributes as an explicit SET (0x31), not the [0] tag of the SignerInfo.
            signedBytes = signedAttributes.raw();
            signedBytes[0] = 0x31;
        } else if (content != null) {
            signedBytes = content;
        } else {
            result.problems.add("PDF signature: the signature has neither signed attributes nor content.");
            return;
        }
        if (signerCertificate != null && !verifySignatureValue(signatureAlgorithm, hash, signedBytes, signature, signerCertificate, result)) {
            result.problems.add("PDF signature: the signature value does not match the signed data.");
        }
        if (unsignedAttributes != null && depth == 0) {
            for (DerNode attribute : unsignedAttributes.children()) {
                List<DerNode> pair = attribute.children();
                if (pair.size() == 2 && TIMESTAMP_TOKEN_OID.equals(pair.get(0).oidValue()) && !pair.get(1).children().isEmpty()) {
                    result.timestampToken = pair.get(1).children().get(0).raw();
                }
            }
        }
    }

    static TimestampResult verifyTimestamp(byte[] token, byte[] stamped, List<String> problems) {
        CmsResult inner = new CmsResult();
        try {
            verifyCore(token, null, inner, 1);
        } catch (DocumentValidationException exception) {
            inner.problems.add(exception.getMessage());
        } catch (GeneralSecurityException exception) {
            inner.problems.add("the cryptographic check failed (" + exception.getMessage() + ").");
        }
        List<X509Certificate> certificates = List.copyOf(inner.certificates);
        inner.problems.forEach(problem -> problems.add("Time-stamp: " + problem));
        if (!TST_INFO_OID.equals(inner.contentType) || inner.content == null) {
            problems.add("Time-stamp: the token holds no TSTInfo.");
            return new TimestampResult(null, inner.signer, certificates);
        }
        try {
            // TSTInfo: version, policy, messageImprint, serialNumber, genTime, ...
            List<DerNode> info = DerNode.parse(inner.content, 0, inner.content.length).children();
            List<DerNode> imprint = info.get(2).children();
            Hash hash = hashOf(imprint.get(0).children().get(0).oidValue());
            if (hash == null) {
                problems.add("Time-stamp: the imprint digest is not supported.");
                return new TimestampResult(null, inner.signer, certificates);
            }
            if (!MessageDigest.isEqual(imprint.get(1).octetValue(), hashData(hash, stamped))) {
                problems.add("Time-stamp: the imprint does not match the stamped data.");
                return new TimestampResult(null, inner.signer, certificates);
            }
            Instant time = info.get(4).timeValue();
            if (time == null) {
                throw new DocumentValidationException("Time-stamp: the time is not readable.");
            }
            return new TimestampResult(utc(time), inner.signer, certificates);
        } catch (DocumentValidationException | IndexOutOfBoundsException | IllegalStateException exception) {
            problems.add("Time-stamp: the TSTInfo is malformed.");
            return new TimestampResult(null, inner.signer, certificates);
        }
    }

    private static boolean verify(String algorithm, PublicKey key, byte[] data, byte[] signature) throws GeneralSecurityException {
        Signature verifier = Signature.getInstance(algorithm);
        verifier.initVerify(key);
        verifier.update(data);
        return verifier.verify(signature);
    }

    private static boolean verifySignatureValue(DerNode algorithm, Hash digest, byte[] data, byte[] signature, X509Certificate certificate, CmsResult result)
            throws GeneralSecurityException {
        List<DerNode> parts = algorithm.children();
        String oid = !parts.isEmpty() ? parts.get(0).oidValue() : "";
        PublicKey key = certificate.getPublicKey();
        if (oid.equals(RSA_PSS_OID)) {
            List<DerNode> parameters = parts.size() > 1 ? parts.get(1).children() : List.of();
            Hash pssHash = digest;
            long salt = 20;
            for (DerNode parameter : parameters) {
                if (parameter.tag() == 0xA0 && !parameter.children().isEmpty() && !parameter.children().get(0).children().isEmpty()) {
                    Hash named = hashOf(parameter.children().get(0).children().get(0).oidValue());
                    pssHash = named != null ? named : digest;
                } else if (parameter.tag() == 0xA2 && !parameter.children().isEmpty()) {
                    salt = parameter.children().get(0).integerValue();
                }
            }
            if (salt != hashData(pssHash, new byte[0]).length) {
                result.problems.add("PDF signature: RSASSA-PSS is supported only with a salt as long as the digest.");
                return true;
            }
            if (!(key instanceof RSAPublicKey)) {
                return false;
            }
            Signature verifier = Signature.getInstance("RSASSA-PSS");
            verifier.setParameter(new PSSParameterSpec(pssHash.jca, "MGF1", new MGF1ParameterSpec(pssHash.jca), (int) salt, 1));
            verifier.initVerify(key);
            verifier.update(data);
            return verifier.verify(signature);
        }
        Hash algorithmHash = switch (oid) {
            case "1.2.840.113549.1.1.11", "1.2.840.10045.4.3.2" -> Hash.SHA256;
            case "1.2.840.113549.1.1.12", "1.2.840.10045.4.3.3" -> Hash.SHA384;
            case "1.2.840.113549.1.1.13", "1.2.840.10045.4.3.4" -> Hash.SHA512;
            default -> digest;
        };
        String jcaHash = algorithmHash.name();
        if (oid.equals(RSA_OID) || oid.startsWith("1.2.840.113549.1.1.")) {
            if (!(key instanceof RSAPublicKey)) {
                result.problems.add("PDF signature: the certificate has no RSA public key.");
                return true;
            }
            return verify(jcaHash + "withRSA", key, data, signature);
        }
        if (oid.equals(EC_PUBLIC_KEY_OID) || oid.startsWith("1.2.840.10045.4.3.")) {
            if (!(key instanceof ECPublicKey)) {
                result.problems.add("PDF signature: the certificate has no ECDSA public key.");
                return true;
            }
            return verify(jcaHash + "withECDSA", key, data, signature);
        }
        result.problems.add("PDF signature: the signature algorithm " + oid + " is not supported (RSA and ECDSA are).");
        return true;
    }

    private static X509Certificate findCertificate(DerNode identifier, List<X509Certificate> certificates) {
        if (identifier.tag() == 0x80) {
            byte[] keyIdentifier = identifier.content();
            for (X509Certificate certificate : certificates) {
                byte[] extension = certificate.getExtensionValue("2.5.29.14");
                if (extension != null) {
                    // OCTET STRING (extnValue) holding the OCTET STRING of the key identifier.
                    DerNode outer = DerNode.parse(extension, 0, extension.length);
                    byte[] inner = outer.content();
                    if (Arrays.equals(DerNode.parse(inner, 0, inner.length).content(), keyIdentifier)) {
                        return certificate;
                    }
                }
            }
            return null;
        }
        List<DerNode> pair = identifier.children();
        if (pair.size() != 2) {
            return null;
        }
        byte[] issuer = pair.get(0).raw();
        byte[] serial = trim(pair.get(1).content());
        for (X509Certificate certificate : certificates) {
            if (Arrays.equals(certificate.getIssuerX500Principal().getEncoded(), issuer) && Arrays.equals(trim(certificate.getSerialNumber().toByteArray()), serial)) {
                return certificate;
            }
        }
        return null;
    }

    private static byte[] trim(byte[] value) {
        int start = 0;
        while (value.length - start > 1 && value[start] == 0) {
            start++;
        }
        return Arrays.copyOfRange(value, start, value.length);
    }

    private static Hash hashOf(String oid) {
        return switch (oid == null ? "" : oid) {
            case "2.16.840.1.101.3.4.2.1" -> Hash.SHA256;
            case "2.16.840.1.101.3.4.2.2" -> Hash.SHA384;
            case "2.16.840.1.101.3.4.2.3" -> Hash.SHA512;
            default -> null;
        };
    }

    static byte[] hashData(Hash name, byte[] data) {
        try {
            return MessageDigest.getInstance(name.jca).digest(data);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
