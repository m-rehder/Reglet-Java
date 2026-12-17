package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfFile;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * Writes the signature field and dictionary with placeholders for the byte range and the contents, and signs the
 * finished file (BJ02): detached CMS, optionally PAdES with a document security store and long-term validation data.
 */
final class PdfSignatureWriter {
    private static final int BYTE_RANGE_DIGITS = 12;
    private static final DateTimeFormatter PDF_DATE = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC);

    private final PdfFileWriter file;
    private final SeekableBuffer stream;
    private final PdfSignatureOptions options;
    private final int fieldObject;
    private final int signatureObject;
    private final int dssObject;
    private final int certificateObject;
    private long byteRangeStart;
    private long contentsStart;
    private long contentsEnd;

    PdfSignatureWriter(PdfFileWriter file, SeekableBuffer stream, PdfSignatureOptions options) {
        this.file = Objects.requireNonNull(file, "file");
        this.stream = Objects.requireNonNull(stream, "stream");
        this.options = Objects.requireNonNull(options, "options");
        if (options.longTermValidation() != null && !options.pades()) {
            throw new IllegalArgumentException("The validation material of a long-term signature requires the PAdES baseline (Pades = true).");
        }
        fieldObject = file.reserveObject();
        signatureObject = file.reserveObject();
        dssObject = file.reserveObject();
        certificateObject = file.reserveObject();
    }

    int fieldObject() {
        return fieldObject;
    }

    int dssObject() {
        return options.pades() ? dssObject : -1;
    }

    void writeObjects(Integer pageObject) {
        file.writeObject(fieldObject, tokens -> tokens.writeDictionary(field -> {
            field.writeName("Type");
            field.writeName("Annot");
            field.writeName("Subtype");
            field.writeName("Widget");
            field.writeName("FT");
            field.writeName("Sig");
            field.writeName("T");
            tokens.writeLiteralString("Signature1");
            field.writeName("V");
            field.writeReference(signatureObject);
            field.writeName("Rect");
            field.writeArray(rect -> {
                rect.writeInteger(0);
                rect.writeInteger(0);
                rect.writeInteger(0);
                rect.writeInteger(0);
            });
            field.writeName("F");
            field.writeInteger(4);
            if (pageObject != null) {
                field.writeName("P");
                field.writeReference(pageObject);
            }
        }));
        file.writeObject(signatureObject, tokens -> tokens.writeDictionary(signature -> {
            signature.writeName("Type");
            signature.writeName("Sig");
            signature.writeName("Filter");
            signature.writeName("Adobe.PPKLite");
            signature.writeName("SubFilter");
            tokens.writeName(options.pades() ? "ETSI.CAdES.detached" : "adbe.pkcs7.detached");
            signature.writeName("ByteRange");
            // The placeholders of the byte range: "[0 <a> <b> <c>]" with a fixed width.
            byteRangeStart = file.position();
            String zeros = "0".repeat(BYTE_RANGE_DIGITS);
            tokens.writeRaw("[0 ");
            tokens.writeRaw(zeros);
            tokens.writeRaw(" ");
            tokens.writeRaw(zeros);
            tokens.writeRaw(" ");
            tokens.writeRaw(zeros);
            tokens.writeRaw("]");
            signature.writeName("Contents");
            // The gap of the byte range is the whole hex string including "<" and ">" (ISO 32000-2, 12.8.1).
            contentsStart = file.position();
            tokens.writeRaw("<");
            tokens.writeRaw("0".repeat(options.reservedSize() * 2));
            tokens.writeRaw(">");
            contentsEnd = file.position();
            if (options.name() != null && !options.name().isEmpty()) {
                signature.writeName("Name");
                tokens.writeLiteralString(options.name());
            }
            if (options.reason() != null && !options.reason().isEmpty()) {
                signature.writeName("Reason");
                tokens.writeLiteralString(options.reason());
            }
            if (options.location() != null && !options.location().isEmpty()) {
                signature.writeName("Location");
                tokens.writeLiteralString(options.location());
            }
            signature.writeName("M");
            tokens.writeLiteralString("D:" + PDF_DATE.format(Instant.now()) + "Z");
            // The signature build properties name the creating software.
            signature.writeName("Prop_Build");
            signature.writeDictionary(build -> {
                build.writeName("App");
                build.writeDictionary(app -> {
                    app.writeName("Name");
                    app.writeName("Reglet");
                });
            });
        }));
        if (options.pades()) {
            // The document security store (ETSI EN 319 142-1, 5.4): the certificates as DER streams.
            file.writeStreamObject(certificateObject, PdfCms.encoded(options.certificate()));
            List<Integer> chain = new ArrayList<>();
            for (X509Certificate certificate : options.additionalCertificates()) {
                int number = file.reserveObject();
                file.writeStreamObject(number, PdfCms.encoded(certificate));
                chain.add(number);
            }
            file.writeObject(dssObject, tokens -> tokens.writeDictionary(dss -> {
                dss.writeName("Type");
                dss.writeName("DSS");
                dss.writeName("Certs");
                dss.writeArray(certs -> {
                    certs.writeReference(certificateObject);
                    chain.forEach(certs::writeReference);
                });
            }));
        }
    }

    void sign() {
        long length = file.position();
        // The byte range belongs to the signed data: the values must be final before the digest is calculated.
        String range = "[0 " + digits(contentsStart) + " " + digits(contentsEnd) + " " + digits(length - contentsEnd) + "]";
        stream.patch(byteRangeStart, range.getBytes(StandardCharsets.US_ASCII));
        // The signed data: the file without the signature value.
        byte[] data = stream.toByteArray();
        byte[] signed = new byte[(int) (contentsStart + (length - contentsEnd))];
        System.arraycopy(data, 0, signed, 0, (int) contentsStart);
        System.arraycopy(data, (int) contentsEnd, signed, (int) contentsStart, (int) (length - contentsEnd));
        byte[] signature = PdfCms.signDetached(signed, options.certificate(), options.privateKey(), Instant.now(), options.pades(), options.additionalCertificates(),
                options.timestamp());
        if (signature.length > options.reservedSize()) {
            throw new IllegalStateException("The signature needs " + signature.length + " bytes, but only " + options.reservedSize() + " are reserved.");
        }
        StringBuilder hex = new StringBuilder(HexFormat.of().withUpperCase().formatHex(signature));
        while (hex.length() < options.reservedSize() * 2) {
            hex.append('0');
        }
        stream.patch(contentsStart + 1, hex.toString().getBytes(StandardCharsets.US_ASCII)); // after "<"
        // OF-E03 (B-LT): the validation material goes into an incremental update, so the signed revision stays untouched.
        if (options.longTermValidation() != null && !options.longTermValidation().isEmpty()) {
            byte[] signedFile = Arrays.copyOf(stream.toByteArray(), (int) length);
            byte[] extended = PdfLongTermValidation.append(PdfFile.load(signedFile), signedFile, options.pades() ? dssObject : null, signature,
                    options.longTermValidation());
            if (extended.length > length) {
                stream.replace(extended);
            }
        }
    }

    private static String digits(long value) {
        String text = Long.toString(value);
        return "0".repeat(Math.max(0, BYTE_RANGE_DIGITS - text.length())) + text;
    }
}
