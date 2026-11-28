package com.maganati.reglet.pdf;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The PDF/A part a file claims in its XMP metadata, and its file identifier. */
final class PdfAIdentity {
    private static final Pattern PART = Pattern.compile("pdfaid:part(?:>|=[\"'])\\s*(\\d)");

    private PdfAIdentity() {}

    record FileId(byte[] original, byte[] changing) {}

    static Integer part(PdfFile file) {
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        if (catalog == null || !(catalog.get("Metadata") instanceof PdfReference reference) || !(file.object(reference.objectNumber()) instanceof PdfStreamValue stream)) {
            return null;
        }
        Matcher match = PART.matcher(new String(stream.raw(), StandardCharsets.UTF_8));
        return match.find() ? match.group(1).charAt(0) - '0' : null;
    }

    static PdfAConformance conformance(PdfFile file) {
        Integer part = part(file);
        return part == null ? PdfAConformance.NONE : switch (part) {
            case 2 -> PdfAConformance.PDF_A2B;
            case 3 -> PdfAConformance.PDF_A3B;
            default -> PdfAConformance.NONE;
        };
    }

    static FileId fileId(PdfFile file) {
        return file.trailer().get("ID") instanceof PdfArray id && id.items().size() == 2 && id.items().get(0) instanceof PdfString original
                && id.items().get(1) instanceof PdfString changing ? new FileId(original.bytes(), changing.bytes()) : new FileId(null, null);
    }
}
