package com.maganati.reglet.internal;

import java.security.GeneralSecurityException;
import java.security.cert.CertPathBuilder;
import java.security.cert.CertStore;
import java.security.cert.CollectionCertStoreParameters;
import java.security.cert.PKIXBuilderParameters;
import java.security.cert.PKIXCertPathBuilderResult;
import java.security.cert.TrustAnchor;
import java.security.cert.X509CertSelector;
import java.security.cert.X509Certificate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** The certificate chain check of all signature readers: a signer chains to exactly the trusted roots. Internal API. */
public final class CertificateChain {
    private CertificateChain() {}

    /**
     * Builds the chain of the certificate against the roots, with the certificates the signature carries as
     * intermediates, at the time (null: now). Revocation is checked only when asked (the PKIX checker of the
     * JDK then goes online, like .NET {@code X509RevocationMode.Online}). The reasons of a failure are added
     * to {@code problems}.
     */
    public static boolean check(X509Certificate certificate, Collection<X509Certificate> carried, List<X509Certificate> roots,
        boolean checkRevocation, OffsetDateTime time, List<String> problems) {
        try {
            Set<TrustAnchor> anchors = new HashSet<>();
            for (X509Certificate root : roots) {
                anchors.add(new TrustAnchor(root, null));
            }
            if (anchors.isEmpty()) {
                problems.add("PartialChain: no trusted root was given.");
                return false;
            }
            X509CertSelector target = new X509CertSelector();
            target.setCertificate(certificate);
            PKIXBuilderParameters parameters = new PKIXBuilderParameters(anchors, target);
            parameters.setRevocationEnabled(checkRevocation);
            if (time != null) {
                parameters.setDate(Date.from(time.toInstant()));
            }
            List<X509Certificate> store = new ArrayList<>(carried);
            store.add(certificate);
            parameters.addCertStore(CertStore.getInstance("Collection", new CollectionCertStoreParameters(store)));
            PKIXCertPathBuilderResult result = (PKIXCertPathBuilderResult) CertPathBuilder.getInstance("PKIX").build(parameters);
            // PKIX does not check the anchor's validity (.NET's X509Chain does): an expired root must not be trusted.
            result.getTrustAnchor().getTrustedCert().checkValidity(time != null ? Date.from(time.toInstant()) : new Date());
            return true;
        } catch (GeneralSecurityException exception) {
            // shortcut: the JDK reports one reason, not the per-status list of .NET's X509Chain.
            problems.add("The certificate chain could not be built: " + exception.getMessage());
            return false;
        }
    }
}
