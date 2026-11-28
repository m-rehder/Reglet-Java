package com.maganati.reglet.pdf;

import java.security.cert.X509Certificate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * One signature or document timestamp of a PDF.
 *
 * @param fieldName the full name of the signature field
 * @param subFilter the /SubFilter (e.g. ETSI.CAdES.detached, ETSI.RFC3161)
 * @param isDocumentTimestamp whether it is a document timestamp rather than a signature
 * @param certificate the signer's (or time-stamp authority's) certificate; null when the signature has none
 * @param signerName the /Name of the signature dictionary
 * @param reason the /Reason
 * @param location the /Location
 * @param signingTime the signing time (signed attribute, time-stamp or /M)
 * @param timestampTime the verified time of the time-stamp, if any
 * @param coversWholeFile whether the byte range reaches the end of the file (no later revision)
 * @param isValid whether the signature has no problem
 * @param isTrusted whether the certificate chains to a trusted root; null when no roots were given
 * @param chainProblems the problems of the chain check
 * @param problems what is wrong with the signature; empty when it is valid
 */
public record PdfSignatureInfo(String fieldName, String subFilter, boolean isDocumentTimestamp, X509Certificate certificate, String signerName, String reason,
        String location, OffsetDateTime signingTime, OffsetDateTime timestampTime, boolean coversWholeFile, boolean isValid, Boolean isTrusted,
        List<String> chainProblems, List<String> problems) {
    /** Copies the lists. */
    public PdfSignatureInfo {
        chainProblems = List.copyOf(chainProblems);
        problems = List.copyOf(problems);
    }

    /** The subject of the certificate, for display. */
    public String subject() {
        return certificate != null ? certificate.getSubjectX500Principal().getName() : null;
    }
}
