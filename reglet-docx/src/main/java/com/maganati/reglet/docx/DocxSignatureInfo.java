package com.maganati.reglet.docx;

import java.security.cert.X509Certificate;
import java.util.List;

/**
 * The result of reading one signature of a DOCX package (OF-E02).
 *
 * @param certificate the certificate of the signer from the signature (null when the signature has none)
 * @param signedParts the parts the signature covers, as they are named in the signature
 * @param isValid whether the signature and every digest are valid
 * @param isTrusted whether the certificate chains to a trusted root of the read options; null when no roots were given
 * @param chainProblems the problems of the chain check (expired, untrusted root, revocation, …)
 * @param problems what is wrong with the signature; empty when it is valid
 */
public record DocxSignatureInfo(X509Certificate certificate, List<String> signedParts, boolean isValid, Boolean isTrusted,
        List<String> chainProblems, List<String> problems) {
    /** Copies the lists. */
    public DocxSignatureInfo {
        signedParts = List.copyOf(signedParts);
        chainProblems = List.copyOf(chainProblems);
        problems = List.copyOf(problems);
    }

    /** A signature that could not be read, with its problems. */
    static DocxSignatureInfo failed(String problem) {
        return new DocxSignatureInfo(null, List.of(), false, null, List.of(), List.of(problem));
    }

    /** The subject of the certificate, for display. */
    public String subject() {
        return certificate != null ? certificate.getSubjectX500Principal().getName() : null;
    }
}
