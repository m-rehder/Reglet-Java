package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfTokenWriter;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Appends a Document Security Store (DSS, PAdES-LTV) with certificates, OCSP responses and CRLs as an incremental update. */
final class PdfLongTermValidation {
    private PdfLongTermValidation() {}

    static byte[] append(PdfFile file, byte[] data, Integer dssObject, byte[] signatureContents, PdfValidationData validation) {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(validation, "validation");
        Objects.requireNonNull(signatureContents, "signatureContents");
        PdfIncrementalUpdate update = new PdfIncrementalUpdate(file, data);
        List<Integer> certificates = new ArrayList<>();
        for (X509Certificate certificate : validation.certificates()) {
            try {
                certificates.add(writeStream(update, certificate.getEncoded()));
            } catch (CertificateEncodingException exception) {
                throw new IllegalArgumentException("A validation certificate cannot be encoded.", exception);
            }
        }
        List<Integer> ocsp = validation.ocspResponses().stream().map(response -> writeStream(update, response)).toList();
        List<Integer> crls = validation.crls().stream().map(crl -> writeStream(update, crl)).toList();
        if (certificates.size() + ocsp.size() + crls.size() == 0) {
            return data;
        }
        // The key of the VRI entry: the SHA-1 of the signature contents in upper-case hex.
        String key;
        try {
            key = HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-1").digest(signatureContents));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
        int store = dssObject != null ? dssObject : update.reserve();
        update.writeObject(store, tokens -> tokens.writeDictionary(dss -> {
            dss.writeName("Type");
            dss.writeName("DSS");
            writeReferences(dss, "Certs", certificates);
            writeReferences(dss, "OCSPs", ocsp);
            writeReferences(dss, "CRLs", crls);
            dss.writeName("VRI");
            dss.writeDictionary(vri -> {
                vri.writeName(key);
                vri.writeDictionary(entry -> {
                    writeReferences(entry, "Cert", certificates);
                    writeReferences(entry, "OCSP", ocsp);
                    writeReferences(entry, "CRL", crls);
                });
            });
        }));
        // The catalog of the first revision has to name the store when it is new.
        if (dssObject == null) {
            int catalogNumber = ((PdfReference) file.trailer().get("Root")).objectNumber();
            PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
            if (catalog == null) {
                throw new DocumentValidationException("PDF catalog is missing.");
            }
            update.writeObject(catalogNumber, tokens -> tokens.writeDictionary(rewritten -> {
                for (Map.Entry<String, PdfValue> entry : catalog.entries().entrySet()) {
                    if (!entry.getKey().equals("DSS")) {
                        rewritten.writeName(entry.getKey());
                        PdfPageOperations.writeValue(rewritten, entry.getValue());
                    }
                }
                rewritten.writeName("DSS");
                rewritten.writeReference(store);
            }));
        }
        return update.complete();
    }

    private static int writeStream(PdfIncrementalUpdate update, byte[] content) {
        int number = update.reserve();
        update.writeStreamObject(number, content, null);
        return number;
    }

    private static void writeReferences(PdfTokenWriter tokens, String name, List<Integer> numbers) {
        if (numbers.isEmpty()) {
            return;
        }
        tokens.writeName(name);
        tokens.writeArray(array -> numbers.forEach(array::writeReference));
    }
}
