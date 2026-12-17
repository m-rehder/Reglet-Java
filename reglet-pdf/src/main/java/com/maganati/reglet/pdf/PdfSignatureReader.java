package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.CertificateChain;
import com.maganati.reglet.internal.ReaderGuard;
import com.maganati.reglet.pdf.internal.PdfArray;
import com.maganati.reglet.pdf.internal.PdfDictionary;
import com.maganati.reglet.pdf.internal.PdfFile;
import com.maganati.reglet.pdf.internal.PdfString;
import com.maganati.reglet.pdf.internal.PdfTextString;
import com.maganati.reglet.pdf.internal.PdfValue;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.cert.X509Certificate;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/** Reads and verifies the signatures and document timestamps of a PDF (PAdES). */
public final class PdfSignatureReader {
    private static final int MAX_FIELDS = 10_000;
    private static final String DOCUMENT_TIMESTAMP_FILTER = "ETSI.RFC3161";

    private PdfSignatureReader() {}

    public static List<PdfSignatureInfo> read(InputStream input) throws IOException {
        return read(input, null);
    }

    public static List<PdfSignatureInfo> read(InputStream input, PdfSignatureReadOptions options) throws IOException {
        Objects.requireNonNull(input, "input");
        return readCore(ReaderGuard.readAllBounded(input, "PDF"), options != null ? options : PdfSignatureReadOptions.DEFAULT);
    }

    public static List<PdfSignatureInfo> read(byte[] pdf) throws IOException {
        return read(pdf, null);
    }

    public static List<PdfSignatureInfo> read(byte[] pdf, PdfSignatureReadOptions options) throws IOException {
        Objects.requireNonNull(pdf, "pdf");
        if (pdf.length > ReaderGuard.MAX_INPUT_BYTES) {
            throw new DocumentValidationException("PDF signature: the file exceeds the input size limit.");
        }
        return readCore(pdf, options != null ? options : PdfSignatureReadOptions.DEFAULT);
    }

    private record Pending(PdfValue field, String name) {}

    private static List<PdfSignatureInfo> readCore(byte[] data, PdfSignatureReadOptions options) throws IOException {
        return ReaderGuard.run("PDF", () -> {
            PdfFile file = PdfFile.load(data, options.password());
            List<PdfSignatureInfo> result = new ArrayList<>();
            PdfDictionary catalog = file.dictionary(file.trailer().get("Root"));
            PdfDictionary acroForm = catalog != null ? file.dictionary(catalog.get("AcroForm")) : null;
            PdfArray fields = acroForm != null ? file.array(acroForm.get("Fields")) : null;
            if (fields == null) {
                return result;
            }
            Set<PdfDictionary> visited = Collections.newSetFromMap(new IdentityHashMap<>());
            Deque<Pending> queue = new ArrayDeque<>();
            fields.items().forEach(item -> queue.add(new Pending(item, "")));
            while (!queue.isEmpty() && visited.size() < MAX_FIELDS) {
                Pending next = queue.poll();
                PdfDictionary field = file.dictionary(next.field());
                if (field == null || !visited.add(field)) {
                    continue;
                }
                String parentName = next.name();
                String name = file.resolve(field.get("T")) instanceof PdfString text
                        ? (parentName.isEmpty() ? "" : parentName + ".") + PdfTextString.decode(text.bytes())
                        : parentName;
                PdfArray kids = file.array(field.get("Kids"));
                if (kids != null) {
                    kids.items().forEach(kid -> queue.add(new Pending(kid, name)));
                }
                PdfDictionary value = file.dictionary(field.get("V"));
                if (value != null && value.get("ByteRange") != null) {
                    result.add(verify(file, data, value, name, options));
                }
            }
            return result;
        });
    }

    private static PdfSignatureInfo verify(PdfFile file, byte[] data, PdfDictionary signature, String fieldName, PdfSignatureReadOptions options) {
        String subFilter = file.name(signature.get("SubFilter"));
        boolean isTimestamp = "DocTimeStamp".equals(file.name(signature.get("Type"))) || DOCUMENT_TIMESTAMP_FILTER.equals(subFilter);
        String signerName = text(file, signature, "Name");
        String reason = text(file, signature, "Reason");
        String location = text(file, signature, "Location");
        List<String> problems = new ArrayList<>();
        ByteRange range = readByteRange(file, data, signature, problems);
        if (range == null) {
            return new PdfSignatureInfo(fieldName, subFilter, isTimestamp, null, signerName, reason, location, null, null, false, false, null, List.of(), problems);
        }
        List<String> chainProblems = new ArrayList<>();
        X509Certificate certificate;
        List<X509Certificate> extra;
        OffsetDateTime signingTime = parseDate(text(file, signature, "M"));
        OffsetDateTime timestampTime = null;
        X509Certificate stampAuthority = null;
        List<X509Certificate> stampCertificates = List.of();
        boolean stampSound = false;
        if (isTimestamp) {
            // A document timestamp is a time-stamp token over the byte range.
            PdfCmsVerifier.TimestampResult stamp = PdfCmsVerifier.verifyTimestamp(range.contents(), range.covered().get(), problems);
            certificate = stamp.authority();
            extra = stamp.certificates();
            timestampTime = stamp.time();
            signingTime = timestampTime != null ? timestampTime : signingTime;
        } else {
            PdfCmsVerifier.CmsResult cms = PdfCmsVerifier.verify(range.contents(), hash -> PdfCmsVerifier.hashData(hash, range.covered().get()));
            problems.addAll(cms.problems);
            certificate = cms.signer;
            extra = cms.certificates;
            signingTime = cms.signingTime != null ? cms.signingTime : signingTime;
            if (cms.timestampToken != null) {
                int before = problems.size();
                PdfCmsVerifier.TimestampResult stamp = PdfCmsVerifier.verifyTimestamp(cms.timestampToken, cms.signatureValue, problems);
                timestampTime = stamp.time();
                stampAuthority = stamp.authority();
                stampCertificates = stamp.certificates();
                stampSound = problems.size() == before;
            }
        }
        Boolean trusted = null;
        if (certificate != null && !options.trustedRoots().isEmpty()) {
            // The chain is judged at the verified time-stamp time, or now: a signing time that the signer claims by itself must
            // not decide whether its certificate was valid. A time-stamp counts only when it is sound and its authority chains to
            // a trusted root too; otherwise anyone holding an expired key could stamp a time when the certificate was still valid.
            OffsetDateTime chainTime = timestampTime;
            if (!isTimestamp && timestampTime != null) {
                List<String> authorityProblems = new ArrayList<>();
                if (!stampSound || stampAuthority == null || !checkChain(stampAuthority, stampCertificates, options, timestampTime, authorityProblems)) {
                    chainProblems.add("The time-stamp authority is not trusted; the chain is judged at the current time.");
                    authorityProblems.forEach(problem -> chainProblems.add("Time-stamp authority: " + problem));
                    chainTime = null;
                }
            }
            trusted = checkChain(certificate, extra, options, chainTime, chainProblems);
        }
        return new PdfSignatureInfo(fieldName, subFilter, isTimestamp, certificate, signerName, reason, location, signingTime, timestampTime, range.coversWholeFile(),
                problems.isEmpty(), trusted, chainProblems, problems);
    }

    private record ByteRange(Supplier<byte[]> covered, byte[] contents, boolean coversWholeFile) {}

    private static ByteRange readByteRange(PdfFile file, byte[] data, PdfDictionary signature, List<String> problems) {
        PdfArray array = file.array(signature.get("ByteRange"));
        List<Long> range = array != null ? array.items().stream().map(file::integer).toList() : null;
        if (range == null || range.size() != 4 || range.stream().anyMatch(value -> value == null || value < 0)) {
            problems.add("PDF signature: the byte range is missing or malformed.");
            return null;
        }
        long start = range.get(0);
        long firstLength = range.get(1);
        long secondStart = range.get(2);
        long secondLength = range.get(3);
        if (start != 0 || firstLength > secondStart || secondStart + secondLength > data.length) {
            problems.add("PDF signature: the byte range does not fit the file.");
            return null;
        }
        // The gap is the contents string <hex…>; the signature must not hide behind another gap.
        int gapStart = (int) firstLength;
        int gapEnd = (int) secondStart;
        if (gapEnd - gapStart < 2 || data[gapStart] != '<' || data[gapEnd - 1] != '>') {
            problems.add("PDF signature: the byte range leaves out more than the signature contents.");
            return null;
        }
        ByteArrayOutputStream hex = new ByteArrayOutputStream((gapEnd - gapStart) / 2);
        int high = -1;
        for (int index = gapStart + 1; index < gapEnd - 1; index++) {
            int character = data[index] & 0xFF;
            int digit = character >= '0' && character <= '9' ? character - '0'
                    : character >= 'a' && character <= 'f' ? character - 'a' + 10 : character >= 'A' && character <= 'F' ? character - 'A' + 10 : -1;
            if (digit < 0) {
                if (character == ' ' || character == '\n' || character == '\r' || character == '\t') {
                    continue;
                }
                problems.add("PDF signature: the contents are not a hexadecimal string.");
                return null;
            }
            if (high < 0) {
                high = digit;
            } else {
                hex.write((high << 4) | digit);
                high = -1;
            }
        }
        boolean coversWholeFile = true;
        for (int index = (int) (secondStart + secondLength); index < data.length; index++) {
            int b = data[index];
            if (b != ' ' && b != '\n' && b != '\r' && b != '\t' && b != 0) {
                coversWholeFile = false;
                break;
            }
        }
        Supplier<byte[]> covered = () -> {
            byte[] joined = new byte[(int) (firstLength + secondLength)];
            System.arraycopy(data, 0, joined, 0, (int) firstLength);
            System.arraycopy(data, (int) secondStart, joined, (int) firstLength, (int) secondLength);
            return joined;
        };
        return new ByteRange(covered, hex.toByteArray(), coversWholeFile);
    }

    private static String text(PdfFile file, PdfDictionary dictionary, String key) {
        return file.resolve(dictionary.get(key)) instanceof PdfString text ? PdfTextString.decode(text.bytes()) : null;
    }

    private static int part(String value, int index, int length, int fallback) {
        if (value.length() < index + length) {
            return fallback;
        }
        int number = 0;
        for (int i = index; i < index + length; i++) {
            char ch = value.charAt(i);
            if (ch < '0' || ch > '9') {
                return fallback; // int.TryParse with NumberStyles.None: digits only
            }
            number = (number * 10) + (ch - '0');
        }
        return number;
    }

    static OffsetDateTime parseDate(String text) {
        if (text == null) {
            return null;
        }
        String value = text.startsWith("D:") ? text.substring(2) : text;
        if (value.length() < 4 || !value.substring(0, 4).chars().allMatch(ch -> ch >= '0' && ch <= '9')) {
            return null;
        }
        int minutes = 0;
        if (value.length() > 14 && (value.charAt(14) == '+' || value.charAt(14) == '-')) {
            minutes = (part(value, 15, 2, 0) * 60) + part(value, 18, 2, 0);
            if (value.charAt(14) == '-') {
                minutes = -minutes;
            }
        }
        int year = part(value, 0, 4, 1);
        // .NET DateTimeOffset: year 1..9999, offset within ±14 hours.
        if (year < 1 || Math.abs(minutes) > 14 * 60) {
            return null;
        }
        try {
            return OffsetDateTime.of(year, part(value, 4, 2, 1), part(value, 6, 2, 1), part(value, 8, 2, 0), part(value, 10, 2, 0), part(value, 12, 2, 0), 0,
                    ZoneOffset.ofTotalSeconds(minutes * 60));
        } catch (DateTimeException exception) {
            return null;
        }
    }

    private static boolean checkChain(X509Certificate certificate, List<X509Certificate> embedded, PdfSignatureReadOptions options, OffsetDateTime verifiedTime,
            List<String> problems) {
        return CertificateChain.check(certificate, embedded, options.trustedRoots(), options.checkRevocation(), verifiedTime, problems);
    }
}
