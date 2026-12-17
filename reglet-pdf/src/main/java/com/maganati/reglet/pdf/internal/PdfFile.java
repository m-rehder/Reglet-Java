package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.internal.ReaderGuard;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A PDF file for reading: cross-reference tables and streams (with incremental updates and hybrid files), object
 * streams, decryption and a reconstruction of the object directory when the cross-reference data is damaged.
 */
public final class PdfFile {
    /** The position of a compressed object: its object stream and index. */
    public record Compressed(int container, int index) {}

    /** The strict cross-reference data of a file. */
    public record CrossReferences(Map<Integer, Integer> offsets, Map<Integer, Compressed> compressed, PdfDictionary trailer) {}

    private final byte[] data;
    private final Map<Integer, Integer> offsets;
    private final Map<Integer, Compressed> compressed;
    private final Map<Integer, PdfValue> cache = new HashMap<>();
    private final Map<Integer, ObjectStreamIndex> objectStreams = new HashMap<>();
    private final PdfDictionary trailer;
    private long objectStreamBytes;
    private Map<Integer, Integer> scannedOffsets;
    private PdfDecryptor decryptor;
    private PdfDictionary encryptDictionary;
    private String password;
    private int encryptObjectNumber = -1;
    public long objectStreamBudget = ReaderGuard.MAX_INPUT_BYTES;

    /** The highest object number of the cross-reference table, 0 without objects. */
    public int highestObjectNumber() {
        return Math.max(offsets.keySet().stream().mapToInt(Integer::intValue).max().orElse(0), compressed.keySet().stream().mapToInt(Integer::intValue).max().orElse(0));
    }

    private PdfFile(byte[] data, Map<Integer, Integer> offsets, Map<Integer, Compressed> compressed, PdfDictionary trailer) {
        this.data = data;
        this.offsets = offsets;
        this.compressed = compressed;
        this.trailer = trailer;
    }

    public PdfDictionary trailer() {
        return trailer;
    }

    public boolean isEncrypted() {
        return trailer.get("Encrypt") != null;
    }

    public static PdfFile load(byte[] data) {
        return load(data, null);
    }

    public static PdfFile load(byte[] data, String password) {
        Objects.requireNonNull(data, "data");
        Map<Integer, Integer> offsets = new HashMap<>();
        Map<Integer, Compressed> compressed = new HashMap<>();
        PdfDictionary trailer;
        try {
            trailer = loadCrossReferences(data, new XrefEntries(offsets, compressed));
        } catch (DocumentValidationException | UnsupportedFeatureException exception) {
            // Damaged or missing cross-reference data is common in real files: rebuild the directory from "N G obj".
            offsets = new HashMap<>();
            trailer = reconstruct(data, offsets);
            compressed.clear();
        }
        PdfFile file = new PdfFile(data, offsets, compressed, trailer);
        PdfValue encryptValue = trailer.get("Encrypt");
        if (encryptValue != null) {
            if (encryptValue instanceof PdfReference reference) {
                file.encryptObjectNumber = reference.objectNumber();
            }
            file.encryptDictionary = file.dictionary(encryptValue);
            if (file.encryptDictionary == null) {
                throw new DocumentValidationException("The PDF /Encrypt dictionary is missing.");
            }
            file.password = password;
        }
        return file;
    }

    public static CrossReferences readCrossReferencesStrict(byte[] data) {
        Map<Integer, Integer> offsets = new HashMap<>();
        Map<Integer, Compressed> compressed = new HashMap<>();
        PdfDictionary trailer = loadCrossReferences(data, new XrefEntries(offsets, compressed));
        return new CrossReferences(offsets, compressed, trailer);
    }

    private static PdfDictionary loadCrossReferences(byte[] data, XrefEntries entries) {
        PdfDictionary trailer = null;
        Set<Integer> visited = new HashSet<>();
        int offset = findStartXref(data);
        while (offset >= 0 && offset < data.length && visited.add(offset)) {
            Object[] section = parseXrefSection(data, offset, entries);
            PdfDictionary sectionTrailer = (PdfDictionary) section[0];
            trailer = trailer == null ? sectionTrailer : mergeTrailers(trailer, sectionTrailer);
            offset = (Integer) section[1];
        }
        if (trailer == null) {
            throw new DocumentValidationException("PDF trailer is missing.");
        }
        return trailer;
    }

    private static PdfDictionary reconstruct(byte[] data, Map<Integer, Integer> offsets) {
        offsets.putAll(scanObjectHeaders(data));
        PdfDictionary trailer = null;
        byte[] marker = "trailer".getBytes(StandardCharsets.US_ASCII);
        for (int index = lastIndexOf(data, marker); index >= 0 && trailer == null; index = lastIndexOf(data, marker, index - 1)) {
            try {
                if (new PdfObjectParser(new PdfLexer(data, index + marker.length)).parseValue() instanceof PdfDictionary candidate
                        && candidate.get("Root") instanceof PdfReference) {
                    trailer = candidate;
                }
            } catch (DocumentValidationException exception) {
                // try the previous trailer
            }
        }
        Integer catalog = null;
        List<Map.Entry<Integer, Integer>> byOffset = new ArrayList<>(offsets.entrySet());
        byOffset.sort((left, right) -> Integer.compare(right.getValue(), left.getValue()));
        for (Map.Entry<Integer, Integer> entry : byOffset) {
            if (trailer != null) {
                break;
            }
            try {
                PdfValue value = parseIndirectObjectAt(data, entry.getValue(), entry.getKey(), null);
                if (value instanceof PdfStreamValue stream && "XRef".equals(nameOf(stream.dictionary().get("Type"))) && stream.dictionary().get("Root") instanceof PdfReference) {
                    trailer = stream.dictionary();
                } else if (catalog == null && value instanceof PdfDictionary candidate && "Catalog".equals(nameOf(candidate.get("Type")))) {
                    catalog = entry.getKey();
                }
            } catch (DocumentValidationException exception) {
                // skip damaged objects
            }
        }
        if (trailer == null && catalog != null) {
            Map<String, PdfValue> entries = new LinkedHashMap<>();
            entries.put("Root", new PdfReference(catalog));
            trailer = new PdfDictionary(entries);
        }
        if (trailer == null) {
            throw new DocumentValidationException("PDF contains neither a readable cross-reference table nor a catalog.");
        }
        return trailer;
    }

    private static boolean isDigit(byte value) {
        return value >= '0' && value <= '9';
    }

    private static boolean isScanSpace(byte value) {
        return value == 32 || value == 9 || value == 10 || value == 13 || value == 12 || value == 0;
    }

    private static Map<Integer, Integer> scanObjectHeaders(byte[] data) {
        Map<Integer, Integer> offsets = new HashMap<>();
        for (int index = 0; index + 5 < data.length; index++) {
            if (!isDigit(data[index]) || (index > 0 && !isScanSpace(data[index - 1]))) {
                continue;
            }
            int position = index;
            long number = 0;
            while (position < data.length && isDigit(data[position]) && number <= Integer.MAX_VALUE) {
                number = (number * 10) + (data[position++] - '0');
            }
            int afterNumber = position;
            while (position < data.length && isScanSpace(data[position])) {
                position++;
            }
            if (position == afterNumber || position >= data.length || !isDigit(data[position])) {
                continue;
            }
            while (position < data.length && isDigit(data[position])) {
                position++;
            }
            int afterGeneration = position;
            while (position < data.length && isScanSpace(data[position])) {
                position++;
            }
            if (position > afterGeneration && position < data.length && position + 3 <= data.length && data[position] == 'o' && data[position + 1] == 'b'
                    && data[position + 2] == 'j' && number > 0 && number <= Integer.MAX_VALUE) {
                offsets.put((int) number, index);
                index = position + 2;
            }
        }
        return offsets;
    }

    /** The security handler of an encrypted file (opened with its password), which also encrypts an update. */
    public PdfDecryptor encryptor() {
        return decryptor();
    }

    /** The generation of an object stored at an offset (0 for one in an object stream or unknown). */
    public int generationOf(int number) {
        Integer offset = offsets.get(number);
        if (offset == null || offset < 0 || offset >= data.length) {
            return 0;
        }
        PdfObjectParser parser = new PdfObjectParser(new PdfLexer(data, offset));
        return parser.peek(0).kind() == PdfTokenKind.INTEGER && parser.peek(1).kind() == PdfTokenKind.INTEGER ? (int) parser.peek(1).integer() : 0;
    }

    private PdfDecryptor decryptor() {
        if (decryptor == null && encryptDictionary != null) {
            decryptor = PdfDecryptor.open(encryptDictionary, trailer, password);
        }
        return decryptor;
    }

    public PdfValue resolve(PdfValue value) {
        int guard = 0;
        while (value instanceof PdfReference reference && guard++ < 32) {
            value = object(reference.objectNumber());
        }
        return value != null ? value : PdfValue.NULL;
    }

    public PdfValue object(int number) {
        PdfValue cached = cache.get(number);
        if (cached != null) {
            return cached;
        }
        PdfDecryptor active = number == encryptObjectNumber ? null : decryptor();
        PdfValue value;
        Integer offset = offsets.get(number);
        if (offset != null) {
            if (headerMatches(offset, number)) {
                value = parseIndirectObjectAt(data, offset, number, active);
            } else {
                Integer scanned = scannedOffset(number);
                if (scanned == null) {
                    throw new DocumentValidationException("PDF object " + number + " has no valid object header.");
                }
                value = parseIndirectObjectAt(data, scanned, number, active);
            }
        } else if (compressed.containsKey(number)) {
            value = parseCompressedObject(number);
        } else {
            // ISO 32000-1, 7.3.10: a reference to an undefined object is treated as null.
            value = PdfValue.NULL;
        }
        cache.put(number, value);
        return value;
    }

    private boolean headerMatches(int offset, int number) {
        if (offset < 0 || offset >= data.length) {
            return false;
        }
        PdfLexer lexer = new PdfLexer(data, offset);
        PdfToken first = lexer.next();
        PdfToken second = lexer.next();
        PdfToken keyword = lexer.next();
        return first.kind() == PdfTokenKind.INTEGER && first.integer() == number && second.kind() == PdfTokenKind.INTEGER && keyword.kind() == PdfTokenKind.KEYWORD
                && "obj".equals(keyword.text());
    }

    private Integer scannedOffset(int number) {
        if (scannedOffsets == null) {
            scannedOffsets = scanObjectHeaders(data);
        }
        return scannedOffsets.get(number);
    }

    public PdfStreamValue stream(PdfValue value) {
        return resolve(value) instanceof PdfStreamValue stream ? stream : null;
    }

    public PdfDictionary dictionary(PdfValue value) {
        return resolve(value) instanceof PdfDictionary dictionary ? dictionary : null;
    }

    public PdfArray array(PdfValue value) {
        return resolve(value) instanceof PdfArray array ? array : null;
    }

    public String name(PdfValue value) {
        return resolve(value) instanceof PdfName name ? name.name() : null;
    }

    public Long integer(PdfValue value) {
        PdfValue resolved = resolve(value);
        if (resolved instanceof PdfInteger integer) {
            return integer.value();
        }
        if (resolved instanceof PdfReal real && Math.abs(real.value() % 1) < 1e-9) {
            return (long) real.value();
        }
        return null;
    }

    public Double number(PdfValue value) {
        PdfValue resolved = resolve(value);
        if (resolved instanceof PdfInteger integer) {
            return (double) integer.value();
        }
        if (resolved instanceof PdfReal real) {
            return real.value();
        }
        return null;
    }

    public byte[] decodeStream(PdfStreamValue stream) {
        return decode(stream);
    }

    /** The raw bytes of the file. */
    public byte[] data() {
        return data;
    }

    private PdfValue parseCompressedObject(int number) {
        Compressed position = compressed.get(number);
        // object streams must not themselves be compressed (ISO 32000-1, 7.5.7); this prevents endless recursion.
        if (!offsets.containsKey(position.container())) {
            throw new DocumentValidationException("PDF object " + number + " does not reference a valid object stream.");
        }
        if (!(object(position.container()) instanceof PdfStreamValue stream) || !"ObjStm".equals(nameOf(stream.dictionary().get("Type")))) {
            throw new DocumentValidationException("PDF object " + number + " does not reference an object stream.");
        }
        ObjectStreamIndex index = objectStreams.get(position.container());
        if (index == null) {
            byte[] decoded = decode(stream);
            objectStreamBytes += decoded.length;
            if (objectStreamBytes > objectStreamBudget) {
                throw new DocumentValidationException("The PDF object streams exceed the limit of " + objectStreamBudget + " bytes when decompressed.");
            }
            index = ObjectStreamIndex.build(decoded, stream.dictionary(), number);
            objectStreams.put(position.container(), index);
        }
        return index.parse(position.index(), number);
    }

    /** The header of an object stream: the offsets of its objects. */
    private record ObjectStreamIndex(byte[] data, long first, long[] offsets) {
        public static ObjectStreamIndex build(byte[] data, PdfDictionary dictionary, int number) {
            Long countValue = integerDirect(dictionary.get("N"));
            Long firstValue = integerDirect(dictionary.get("First"));
            long count = countValue != null ? countValue : 0;
            long first = firstValue != null ? firstValue : 0;
            if (count < 0 || first < 0 || first >= data.length) {
                throw new DocumentValidationException("The PDF object stream for object " + number + " is invalid.");
            }
            // Each header entry is a pair "object number offset"; the count is bounded by the data.
            PdfObjectParser header = new PdfObjectParser(new PdfLexer(data));
            List<Long> offsets = new ArrayList<>();
            for (long item = 0; item < count && item <= data.length; item++) {
                if (!(header.parseValue() instanceof PdfInteger) || !(header.parseValue() instanceof PdfInteger offset)) {
                    throw new DocumentValidationException("The header of the PDF object stream for object " + number + " is invalid.");
                }
                offsets.add(offset.value());
            }
            return new ObjectStreamIndex(data, first, offsets.stream().mapToLong(Long::longValue).toArray());
        }

        public PdfValue parse(int index, int number) {
            if (index < 0 || index >= offsets.length) {
                throw new DocumentValidationException("PDF object " + number + " is outside the object stream.");
            }
            long position = first + offsets[index];
            if (offsets[index] < 0 || position >= data.length) {
                throw new DocumentValidationException("PDF object " + number + " is outside the object stream.");
            }
            return new PdfObjectParser(new PdfLexer(data, (int) position)).parseValue();
        }
    }

    private static PdfValue parseIndirectObjectAt(byte[] data, long offset, int number, PdfDecryptor decryptor) {
        if (offset < 0 || offset >= data.length) {
            throw new DocumentValidationException("PDF object " + number + " is outside the file.");
        }
        PdfObjectParser parser = new PdfObjectParser(new PdfLexer(data, (int) offset));
        if (parser.peek(0).kind() != PdfTokenKind.INTEGER || parser.peek(1).kind() != PdfTokenKind.INTEGER || parser.peek(2).kind() != PdfTokenKind.KEYWORD
                || !"obj".equals(parser.peek(2).text())) {
            throw new DocumentValidationException("PDF object " + number + " has no valid object header.");
        }
        int generation = (int) parser.peek(1).integer();
        parser.advance();
        parser.advance();
        parser.advance();
        PdfValue value = parser.parseValue();
        if (value instanceof PdfDictionary dictionary && parser.peek(0).kind() == PdfTokenKind.KEYWORD && "stream".equals(parser.peek(0).text())) {
            PdfToken streamToken = parser.advance();
            Long size = integerDirect(dictionary.get("Length"));
            int length = size != null && size >= 0 && size <= Integer.MAX_VALUE ? (int) (long) size : -1;
            int start = skipEndOfLine(data, streamToken.end());
            byte[] raw = length >= 0 && (long) start + length <= data.length ? Arrays.copyOfRange(data, start, start + length) : readUntilEndstream(data, start);
            value = new PdfStreamValue(dictionary, raw);
        }
        return decryptor == null || number <= 0 ? value : decryptValue(decryptor, value, number, generation);
    }

    private static PdfValue decryptValue(PdfDecryptor decryptor, PdfValue value, int objectNumber, int generation) {
        ReaderGuard.ensureStack();
        if (value instanceof PdfString text) {
            return new PdfString(decryptor.decryptString(text.bytes(), objectNumber, generation));
        }
        if (value instanceof PdfArray array) {
            List<PdfValue> items = new ArrayList<>(array.items().size());
            for (PdfValue item : array.items()) {
                items.add(decryptValue(decryptor, item, objectNumber, generation));
            }
            return new PdfArray(items);
        }
        if (value instanceof PdfDictionary dictionary) {
            Map<String, PdfValue> entries = new LinkedHashMap<>();
            dictionary.entries().forEach((key, item) -> entries.put(key, decryptValue(decryptor, item, objectNumber, generation)));
            return new PdfDictionary(entries);
        }
        if (value instanceof PdfStreamValue stream) {
            PdfDictionary dictionary = (PdfDictionary) decryptValue(decryptor, stream.dictionary(), objectNumber, generation);
            return new PdfStreamValue(dictionary, decryptor.decryptStream(dictionary, stream.raw(), objectNumber, generation));
        }
        return value;
    }

    /** {trailer, previous offset}. */
    private static Object[] parseXrefSection(byte[] data, int offset, XrefEntries entries) {
        PdfObjectParser parser = new PdfObjectParser(new PdfLexer(data, offset));
        if (parser.peek(0).kind() == PdfTokenKind.KEYWORD && "xref".equals(parser.peek(0).text())) {
            parser.advance();
            parseClassicXref(parser, entries);
            parser.advance(); // 'trailer'
            if (!(parser.parseValue() instanceof PdfDictionary sectionTrailer)) {
                throw new DocumentValidationException("PDF trailer is missing.");
            }
            // Hybrid reference: classic table plus XRef stream for compressed objects.
            Long hybrid = integerDirect(sectionTrailer.get("XRefStm"));
            if (hybrid != null && parseIndirectObjectAt(data, hybrid, -1, null) instanceof PdfStreamValue hybridStream) {
                parseXrefStreamEntries(hybridStream, entries);
            }
            return new Object[] {sectionTrailer, previousOffset(sectionTrailer)};
        }
        if (!(parseIndirectObjectAt(data, offset, -1, null) instanceof PdfStreamValue stream) || !"XRef".equals(nameOf(stream.dictionary().get("Type")))) {
            throw new UnsupportedFeatureException("The PDF xref directory is neither a table nor a stream.");
        }
        parseXrefStreamEntries(stream, entries);
        return new Object[] {stream.dictionary(), previousOffset(stream.dictionary())};
    }

    private static int previousOffset(PdfDictionary trailer) {
        Long previous = integerDirect(trailer.get("Prev"));
        return previous != null && previous >= 0 && previous <= Integer.MAX_VALUE ? (int) (long) previous : -1;
    }

    private static void parseClassicXref(PdfObjectParser parser, XrefEntries entries) {
        while (!(parser.peek(0).kind() == PdfTokenKind.KEYWORD && "trailer".equals(parser.peek(0).text()))) {
            if (!(parser.parseValue() instanceof PdfInteger start) || !(parser.parseValue() instanceof PdfInteger count)) {
                throw new DocumentValidationException("xref section is invalid.");
            }
            for (long index = 0; index < count.value(); index++) {
                PdfToken offsetToken = parser.advance();
                parser.advance(); // Generation
                PdfToken typeToken = parser.advance();
                if (offsetToken.kind() != PdfTokenKind.INTEGER || typeToken.kind() != PdfTokenKind.KEYWORD) {
                    throw new DocumentValidationException("xref entry is invalid.");
                }
                if ("n".equals(typeToken.text())) {
                    entries.addOffset(start.value() + index, offsetToken.integer());
                }
            }
        }
    }

    private static void parseXrefStreamEntries(PdfStreamValue stream, XrefEntries entries) {
        PdfDictionary dictionary = stream.dictionary();
        if (!(dictionary.get("W") instanceof PdfArray widths) || widths.items().size() < 2) {
            throw new DocumentValidationException("PDF xref stream without a /W field.");
        }
        long w0 = orZero(integerDirect(widths.items().get(0)));
        long w1 = orZero(integerDirect(widths.items().get(1)));
        long w2 = widths.items().size() > 2 ? orZero(integerDirect(widths.items().get(2))) : 0;
        if (w0 < 0 || w0 > 8 || w1 < 0 || w1 > 8 || w2 < 0 || w2 > 8 || w0 + w1 + w2 == 0) {
            throw new DocumentValidationException("PDF xref stream has an invalid entry width.");
        }
        int width0 = (int) w0;
        int width1 = (int) w1;
        int width2 = (int) w2;
        int entrySize = width0 + width1 + width2;
        long size = orZero(integerDirect(dictionary.get("Size")));
        long[] index;
        if (dictionary.get("Index") instanceof PdfArray indexArray) {
            index = indexArray.items().stream().mapToLong(item -> orZero(integerDirect(item))).toArray();
        } else {
            index = new long[] {0, size};
        }
        byte[] decoded = decode(stream);
        int position = 0;
        for (int pair = 0; pair + 1 < index.length; pair += 2) {
            long start = index[pair];
            long count = index[pair + 1];
            for (long item = 0; item < count && position + entrySize <= decoded.length; item++, position += entrySize) {
                long type = width0 == 0 ? 1 : readBigEndian(decoded, position, width0);
                long field2 = readBigEndian(decoded, position + width0, width1);
                long field3 = readBigEndian(decoded, position + width0 + width1, width2);
                long number = start + item;
                if (type == 1) {
                    entries.addOffset(number, field2);
                } else if (type == 2) {
                    entries.addCompressed(number, field2, field3);
                }
            }
        }
    }

    private static long orZero(Long value) {
        return value != null ? value : 0;
    }

    private static long readBigEndian(byte[] data, int offset, int width) {
        long value = 0;
        for (int index = 0; index < width; index++) {
            value = (value << 8) | (data[offset + index] & 0xFF);
        }
        return value;
    }

    private static PdfDictionary mergeTrailers(PdfDictionary newest, PdfDictionary older) {
        Map<String, PdfValue> entries = new LinkedHashMap<>(newest.entries());
        older.entries().forEach(entries::putIfAbsent);
        return new PdfDictionary(entries);
    }

    private static byte[] decode(PdfStreamValue stream) {
        Objects.requireNonNull(stream, "stream");
        return PdfStreamFilters.decode(stream.raw(), buildFilters(stream.dictionary()));
    }

    public static List<PdfFilter> buildFilters(PdfDictionary dictionary) {
        List<String> names = new ArrayList<>();
        PdfValue filter = dictionary.get("Filter");
        if (filter instanceof PdfName name) {
            names.add(name.name());
        } else if (filter instanceof PdfArray array) {
            for (PdfValue item : array.items()) {
                if (item instanceof PdfName name) {
                    names.add(name.name());
                }
            }
        }
        List<PdfDictionary> parameters = new ArrayList<>();
        PdfValue decodeParms = dictionary.get("DecodeParms");
        if (decodeParms instanceof PdfDictionary single) {
            parameters.add(single);
        } else if (decodeParms instanceof PdfArray array) {
            for (PdfValue item : array.items()) {
                parameters.add(item instanceof PdfDictionary parameter ? parameter : null);
            }
        }
        List<PdfFilter> filters = new ArrayList<>(names.size());
        for (int index = 0; index < names.size(); index++) {
            filters.add(new PdfFilter(names.get(index), index < parameters.size() ? parameters.get(index) : null));
        }
        return filters;
    }

    private static int skipEndOfLine(byte[] data, int position) {
        if (position < data.length && data[position] == 13 && position + 1 < data.length && data[position + 1] == 10) {
            return position + 2;
        }
        if (position < data.length && (data[position] == 13 || data[position] == 10)) {
            return position + 1;
        }
        return position;
    }

    private static byte[] readUntilEndstream(byte[] data, int start) {
        int end = indexOf(data, "endstream".getBytes(StandardCharsets.US_ASCII), start);
        if (end < 0) {
            end = data.length;
        }
        // The line ending before "endstream" (LF, CR or CRLF) does not belong to the data.
        int length = end - start;
        if (length > 0 && data[start + length - 1] == 10) {
            length--;
        }
        if (length > 0 && data[start + length - 1] == 13) {
            length--;
        }
        return Arrays.copyOfRange(data, start, start + Math.max(0, length));
    }

    private static int findStartXref(byte[] data) {
        byte[] marker = "startxref".getBytes(StandardCharsets.US_ASCII);
        int index = lastIndexOf(data, marker);
        if (index < 0) {
            throw new DocumentValidationException("PDF contains no 'startxref'.");
        }
        PdfObjectParser parser = new PdfObjectParser(new PdfLexer(data, index + marker.length));
        if (parser.parseValue() instanceof PdfInteger integer) {
            return (int) integer.value();
        }
        throw new DocumentValidationException("'startxref' does not point to a valid position.");
    }

    public static String nameOf(PdfValue value) {
        return value instanceof PdfName name ? name.name() : null;
    }

    public static Long integerDirect(PdfValue value) {
        if (value instanceof PdfInteger integer) {
            return integer.value();
        }
        if (value instanceof PdfReal real && Math.abs(real.value() % 1) < 1e-9) {
            return (long) real.value();
        }
        return null;
    }

    public static int lastIndexOf(byte[] data, byte[] pattern) {
        return lastIndexOf(data, pattern, data.length - pattern.length);
    }

    public static int lastIndexOf(byte[] data, byte[] pattern, int start) {
        for (int index = Math.min(start, data.length - pattern.length); index >= 0; index--) {
            if (Arrays.equals(data, index, index + pattern.length, pattern, 0, pattern.length)) {
                return index;
            }
        }
        return -1;
    }

    public static int indexOf(byte[] data, byte[] pattern, int start) {
        for (int index = Math.max(0, start); index <= data.length - pattern.length; index++) {
            if (Arrays.equals(data, index, index + pattern.length, pattern, 0, pattern.length)) {
                return index;
            }
        }
        return -1;
    }

    /** Collects the cross-reference entries; the first entry of an object (newest section) wins. */
    private record XrefEntries(Map<Integer, Integer> offsets, Map<Integer, Compressed> compressed) {
        public void addOffset(long number, long offset) {
            if (isValidNumber(number) && offset >= 0 && offset <= Integer.MAX_VALUE && !compressed.containsKey((int) number)) {
                offsets.putIfAbsent((int) number, (int) offset);
            }
        }

        public void addCompressed(long number, long container, long index) {
            if (isValidNumber(number) && isValidNumber(container) && index >= 0 && index <= Integer.MAX_VALUE && !offsets.containsKey((int) number)) {
                compressed.putIfAbsent((int) number, new Compressed((int) container, (int) index));
            }
        }

        private static boolean isValidNumber(long number) {
            return number > 0 && number <= Integer.MAX_VALUE;
        }
    }

}
