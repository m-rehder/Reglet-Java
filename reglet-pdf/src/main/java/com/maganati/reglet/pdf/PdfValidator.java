package com.maganati.reglet.pdf;

import com.maganati.reglet.internal.Cancellation;
import com.maganati.reglet.internal.IssueList;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfInteger;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CancellationException;

/**
 * PDF files for the document validator: the header, the end-of-file marker, the cross-references read as the file states
 * them (no repair), every object offset landing on its object header, and a trailer whose /Root is the catalog and whose
 * /Size covers every object; then the structure ({@link PdfStructure}). An encrypted file gets the first part only (its
 * objects need the password). Internal API for {@code reglet-validation}; use its {@code DocumentValidator}.
 */
public final class PdfValidator {
    private static final String FILE = "[file]";
    private static final byte[] HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] EOF = "%%EOF".getBytes(StandardCharsets.US_ASCII);

    private PdfValidator() {}

    public static boolean looksLikePdf(byte[] data) {
        return indexOf(data, HEADER, 0, Math.min(data.length, 1024)) >= 0;
    }

    /** Whether an exception ends the whole validation instead of becoming a finding. */
    static boolean stops(RuntimeException exception) {
        return exception instanceof IssueList.FullException || exception instanceof CancellationException;
    }

    public static String validate(byte[] data, IssueList issues) {
        issues.setFormat("PDF");
        int header = indexOf(data, HEADER, 0, Math.min(data.length, 1024));
        if (header > 0) {
            issues.warning(FILE, null, "The header %PDF- starts at byte " + header + ", not at the start of the file.");
        }
        if (indexOf(data, EOF, Math.max(0, data.length - 1024), data.length) < 0) {
            issues.error(FILE, null, "There is no %%EOF marker in the last 1024 bytes; the file may be truncated.");
        }
        PdfFile.CrossReferences references;
        try {
            references = PdfFile.readCrossReferencesStrict(data);
        } catch (RuntimeException exception) {
            if (stops(exception)) {
                throw exception;
            }
            issues.error(FILE, null, "The cross-reference data cannot be read (readers have to rebuild it): " + exception.getMessage());
            return "PDF";
        }
        Map<Integer, Integer> offsets = new TreeMap<>(references.offsets());
        PdfDictionary trailer = references.trailer();
        offsets.forEach((number, offset) -> {
            Cancellation.check();
            if (number != 0 && !isObjectHeader(data, offset, number)) {
                issues.error("object " + number, null, "The cross-reference offset " + offset + " does not point to the header '" + number + " … obj'.");
            }
        });
        new TreeMap<>(references.compressed()).forEach((number, location) -> {
            if (!offsets.containsKey(location.container())) {
                issues.error("object " + number, null, "The object stream " + location.container() + " that holds it has no cross-reference entry.");
            }
        });
        Long size = trailer.get("Size") instanceof PdfInteger integer ? integer.value() : null;
        int highest = Math.max(offsets.keySet().stream().mapToInt(Integer::intValue).max().orElse(0),
                references.compressed().keySet().stream().mapToInt(Integer::intValue).max().orElse(0));
        if (size == null) {
            issues.error("trailer", null, "The trailer has no /Size.");
        } else if (size <= highest) {
            issues.error("trailer", null, "The trailer's /Size " + size + " does not cover object " + highest + ".");
        }
        if (trailer.get("Root") == null) {
            issues.error("trailer", null, "The trailer has no /Root (document catalog).");
            return "PDF";
        }
        if (trailer.get("Encrypt") != null) {
            // The catalog of an encrypted file needs the password; its structure was checked above.
            return "PDF";
        }
        try {
            PdfFile file = PdfFile.load(data);
            PdfDictionary catalog = file.dictionary(trailer.get("Root"));
            if (!"Catalog".equals(file.name(catalog != null ? catalog.get("Type") : null))) {
                issues.error("trailer", null, "/Root is not a dictionary of /Type /Catalog.");
                return "PDF";
            }
            PdfStructure.check(data, file, offsets, trailer, issues);
        } catch (RuntimeException exception) {
            if (stops(exception)) {
                throw exception;
            }
            issues.error("trailer", null, "The document catalog cannot be read: " + exception.getMessage());
        }
        return "PDF";
    }

    /** Whether {@code number generation obj} starts at the offset (white space before it allowed). */
    private static boolean isObjectHeader(byte[] data, int offset, int number) {
        int index = offset;
        while (index < data.length && isWhite(data[index])) {
            index++;
        }
        byte[] expected = Integer.toString(number).getBytes(StandardCharsets.US_ASCII);
        if (index + expected.length > data.length || !Arrays.equals(data, index, index + expected.length, expected, 0, expected.length)) {
            return false;
        }
        index += expected.length;
        if (index >= data.length || !isWhite(data[index])) {
            return false;
        }
        while (index < data.length && isWhite(data[index])) {
            index++;
        }
        int digits = index;
        while (index < data.length && data[index] >= '0' && data[index] <= '9') {
            index++;
        }
        if (index == digits) {
            return false;
        }
        while (index < data.length && isWhite(data[index])) {
            index++;
        }
        return index + 3 <= data.length && data[index] == 'o' && data[index + 1] == 'b' && data[index + 2] == 'j';
    }

    static boolean isWhite(byte value) {
        return value == 0 || value == 9 || value == 10 || value == 12 || value == 13 || value == 32;
    }

    private static int indexOf(byte[] data, byte[] pattern, int start, int end) {
        for (int index = start; index + pattern.length <= end; index++) {
            if (Arrays.equals(data, index, index + pattern.length, pattern, 0, pattern.length)) {
                return index;
            }
        }
        return -1;
    }
}
