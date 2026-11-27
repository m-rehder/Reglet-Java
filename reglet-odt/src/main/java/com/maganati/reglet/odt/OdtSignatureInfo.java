package com.maganati.reglet.odt;

import java.security.cert.X509Certificate;
import java.util.List;

/**
 * The result of reading one signature of an ODT package (OF-E05).
 *
 * @param certificate the certificate of the signer from the signature (null when the signature has none)
 * @param signedParts the parts the signature covers, as they are named in the signature
 * @param isValid whether the signature and every digest are valid
 * @param problems what is wrong with the signature; empty when it is valid
 */
public record OdtSignatureInfo(X509Certificate certificate, List<String> signedParts, boolean isValid, List<String> problems) {
    /** Copies the lists. */
    public OdtSignatureInfo {
        signedParts = List.copyOf(signedParts);
        problems = List.copyOf(problems);
    }

    /** The subject of the certificate, for display. */
    public String subject() {
        return certificate != null ? certificate.getSubjectX500Principal().getName() : null;
    }
}
