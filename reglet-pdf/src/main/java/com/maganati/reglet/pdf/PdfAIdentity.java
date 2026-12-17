package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfReference;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import com.maganati.reglet.pdf.internal.PdfString;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The PDF/A part a file claims in its XMP metadata, and its file identifier. */
final class PdfAIdentity {
    private static final Pattern PART = Pattern.compile("pdfaid:part(?:>|=[\"'])\\s*(\\d)");

    private static final Pattern UA_PART = Pattern.compile("pdfuaid:part(?:>|=[\"'])\\s*1\\b");
    private static final Pattern UA_CLAIM = Pattern.compile("<pdfuaid:part>\\s*1\\s*</pdfuaid:part>\\s*|\\s+pdfuaid:part=[\"']\\s*1\\s*[\"']");

    private PdfAIdentity() {}

    record FileId(byte[] original, byte[] changing) {}

    /** The claimed PDF/A part. */
    static Integer part(PdfFile file) {
        String xmp = xmp(file);
        Matcher match = xmp != null ? PART.matcher(xmp) : null;
        return match != null && match.find() ? match.group(1).charAt(0) - '0' : null;
    }

    /** Whether the file claims PDF/UA-1, so a metadata edit keeps the claim. */
    static boolean claimsPdfUA(PdfFile file) {
        String xmp = xmp(file);
        return xmp != null && UA_PART.matcher(xmp).find();
    }

    /** A decoded XMP package without its PDF/UA claim. */
    // shortcut: only the element and attribute forms of the pattern (no spaces around '=', no other prefix); read the XMP as XML when others turn up.
    static byte[] withoutPdfUA(byte[] xmp) {
        return UA_CLAIM.matcher(new String(xmp, StandardCharsets.UTF_8)).replaceAll("").getBytes(StandardCharsets.UTF_8);
    }

    private static String xmp(PdfFile file) {
        PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
        return catalog != null && catalog.get("Metadata") instanceof PdfReference reference && file.object(reference.objectNumber()) instanceof PdfStreamValue stream
                ? new String(file.decodeStream(stream), StandardCharsets.UTF_8) : null;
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
