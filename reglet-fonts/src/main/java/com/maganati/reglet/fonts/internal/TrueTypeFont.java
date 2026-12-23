package com.maganati.reglet.fonts.internal;

import com.maganati.reglet.FontException;
import com.maganati.reglet.UnsupportedFeatureException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Minimal TrueType parser (glyf-based). Reads offset table, table directory, the metrics from head, hhea, maxp and
 * hmtx, the names from name as well as style and embedding rights from OS/2 and head. CFF/OTTO is rejected; a font of
 * a collection (TTC) is first cut out of it ({@link #collectionMembers}).
 */
public final class TrueTypeFont {
    private static final long SFNT_TRUE_TYPE = 0x00010000L;
    private static final long SFNT_APPLE_TRUE = 0x74727565L;
    private static final long SFNT_CFF = 0x4F54544FL;        // 'OTTO'
    private static final long SFNT_COLLECTION = 0x74746366L; // 'ttcf'

    /** The fonts a collection holds at most; real ones hold a few dozen. */
    public static final int MAX_COLLECTION_FONTS = 1024;

    /** A table of the directory. */
    public record Table(int offset, int length) {
    }

    /** Receives the (code point, glyph) pairs of the cmap; returns {@code false} to stop. */
    @FunctionalInterface
    public interface MappingVisitor {
        /** Visits one mapping; {@code false} stops the enumeration. */
        boolean visit(int codePoint, int glyphId);
    }

    private final byte[] data;
    private final Map<String, Table> tables;
    private final int hmtxOffset;
    private final int numberOfHMetrics;
    private final int cmapOffset;
    private final int cmapFormat;
    private final int cmapEnd;

    private final int unitsPerEm;
    private final int numGlyphs;
    private final int ascender;
    private final int descender;
    private final int lineGap;
    private final short xMin;
    private final short yMin;
    private final short xMax;
    private final short yMax;
    private final String postScriptName;
    private final String familyName;
    private final String subfamilyName;
    private final int weightClass;
    private final boolean bold;
    private final boolean italic;
    private final int embeddingFlags;
    private final int winAscent;
    private final int winDescent;
    private final boolean eastAsian;

    private TrueTypeFont(byte[] data, Map<String, Table> tables) {
        this.data = data;
        this.tables = tables;

        Table head = require(tables, "head");
        Table hhea = require(tables, "hhea");
        Table maxp = require(tables, "maxp");
        Table hmtx = require(tables, "hmtx");
        requireLength(head, "head", 54);
        requireLength(hhea, "hhea", 36);
        requireLength(maxp, "maxp", 6);
        if (hmtx.length() < readU16(data, hhea.offset() + 34) * 4) {
            throw new FontException("Table 'hmtx' is too short for the horizontal metrics.");
        }

        unitsPerEm = readU16(data, head.offset() + 18);
        if (unitsPerEm < 16 || unitsPerEm > 16384) {
            throw new FontException("unitsPerEm " + unitsPerEm + " is outside the valid range 16-16384.");
        }

        xMin = readI16(data, head.offset() + 36);
        yMin = readI16(data, head.offset() + 38);
        xMax = readI16(data, head.offset() + 40);
        yMax = readI16(data, head.offset() + 42);

        ascender = readI16(data, hhea.offset() + 4);
        descender = readI16(data, hhea.offset() + 6);
        lineGap = readI16(data, hhea.offset() + 8);
        numberOfHMetrics = readU16(data, hhea.offset() + 34);

        numGlyphs = readU16(data, maxp.offset() + 4);
        hmtxOffset = hmtx.offset();

        Table name = tables.get("name");
        Map<Integer, String> names = name != null ? readNames(data, name) : Map.of();
        postScriptName = names.getOrDefault(6, "EmbeddedFont");
        familyName = names.getOrDefault(16, names.getOrDefault(1, postScriptName));
        subfamilyName = names.getOrDefault(17, names.getOrDefault(2, "Regular"));

        int macStyle = readU16(data, head.offset() + 44);
        int fsSelection = 0;
        int weight = (macStyle & 0x1) != 0 ? 700 : 400;
        int flags = 0;
        int ascent = 0;
        int descent = 0;
        boolean asian = false;
        Table os2 = tables.get("OS/2");
        if (os2 != null) {
            // Version 0 is 78 bytes long; it is read up to fsSelection (offset 62).
            requireLength(os2, "OS/2", 64);
            weight = readU16(data, os2.offset() + 4);
            flags = readU16(data, os2.offset() + 8);
            fsSelection = readU16(data, os2.offset() + 62);
            if (os2.length() >= 78) {
                ascent = readU16(data, os2.offset() + 74);
                descent = readU16(data, os2.offset() + 76);
            }

            // Version 1 adds the code page ranges.
            if (os2.length() >= 86 && readU16(data, os2.offset()) >= 1) {
                asian = (readU32(data, os2.offset() + 78) & 0x003E0000L) != 0;
            }
        }

        weightClass = weight;
        embeddingFlags = flags;
        winAscent = ascent;
        winDescent = descent;
        eastAsian = asian;
        bold = (fsSelection & 0x20) != 0 || (macStyle & 0x1) != 0 || weightClass >= 600;
        italic = (fsSelection & 0x201) != 0 || (macStyle & 0x2) != 0;

        Table cmap = require(tables, "cmap");
        int[] selected = selectCmap(data, cmap);
        cmapOffset = selected[0];
        cmapFormat = selected[1];
        cmapEnd = cmap.offset() + cmap.length();
    }

    /** Font design units per em. */
    public int unitsPerEm() {
        return unitsPerEm;
    }

    /** Number of glyphs (maxp). */
    public int numGlyphs() {
        return numGlyphs;
    }

    /** hhea.ascender. */
    public int ascender() {
        return ascender;
    }

    /** hhea.descender (negative below the baseline). */
    public int descender() {
        return descender;
    }

    /** hhea.lineGap. */
    public int lineGap() {
        return lineGap;
    }

    /** head.xMin. */
    public short xMin() {
        return xMin;
    }

    /** head.yMin. */
    public short yMin() {
        return yMin;
    }

    /** head.xMax. */
    public short xMax() {
        return xMax;
    }

    /** head.yMax. */
    public short yMax() {
        return yMax;
    }

    /** PostScript name (name ID 6, "EmbeddedFont" as fallback). */
    public String postScriptName() {
        return postScriptName;
    }

    /** Family name (name ID 16, otherwise 1; failing that the PostScript name). */
    public String familyName() {
        return familyName;
    }

    /** The style name, e.g. "Bold Italic" (name ID 17, else 2; "Regular" as fallback). */
    public String subfamilyName() {
        return subfamilyName;
    }

    /** Weight per OS/2 {@code usWeightClass} (400 = normal, 700 = bold). */
    public int weightClass() {
        return weightClass;
    }

    /** Bold style (OS/2 fsSelection BOLD, head.macStyle or weight ≥ 600). */
    public boolean isBold() {
        return bold;
    }

    /** Italic or oblique style (OS/2 fsSelection ITALIC/OBLIQUE or head.macStyle). */
    public boolean isItalic() {
        return italic;
    }

    /** Embedding rights per OS/2 {@code fsType} (0 if the table is missing: installable). */
    public int embeddingFlags() {
        return embeddingFlags;
    }

    /** OS/2 {@code usWinAscent} (positive), or 0 when the table lacks it. */
    public int winAscent() {
        return winAscent;
    }

    /** OS/2 {@code usWinDescent} (positive), or 0 when the table lacks it. */
    public int winDescent() {
        return winDescent;
    }

    /**
     * Whether the font is for East Asian text: its OS/2 {@code ulCodePageRange1} names a Japanese, Chinese or Korean
     * code page (bits 17 to 21).
     */
    public boolean isEastAsian() {
        return eastAsian;
    }

    /** The tags of the table directory. */
    public Set<String> tableTags() {
        return Collections.unmodifiableSet(tables.keySet());
    }

    /** Raw data of the font file (for OpenType layout evaluation); do not modify. */
    public byte[] data() {
        return data;
    }

    /** The table with the tag, or {@code null}. */
    public Table table(String tag) {
        Objects.requireNonNull(tag, "tag");
        return tables.get(tag);
    }

    /** Maps a Unicode code point to a glyph ID via the cmap. */
    public int glyphId(int codePoint) {
        if (cmapFormat == 12) {
            return lookupFormat12(codePoint);
        }

        return glyphInSegment(codePoint, firstSegment(codePoint));
    }

    /** Enumerates all (code point, glyph) pairs of the cmap until the visitor returns {@code false}. */
    public void forEachMapping(MappingVisitor visitor) {
        Objects.requireNonNull(visitor, "visitor");
        if (cmapFormat == 12) {
            int groupCount = (int) readU32(data, cmapOffset + 12);
            for (int groupIndex = 0; groupIndex < groupCount; groupIndex++) {
                int group = cmapOffset + 16 + groupIndex * 12;
                int start = (int) readU32(data, group);
                int end = (int) readU32(data, group + 4);
                int startGlyph = (int) readU32(data, group + 8);
                for (int codePoint = start; codePoint <= end; codePoint++) {
                    if (!visitor.visit(codePoint, (startGlyph + (codePoint - start)) & 0xFFFF)) {
                        return;
                    }
                }
            }
            return;
        }

        int segCount = readU16(data, cmapOffset + 6) / 2;
        int segment = 0; // the segment of a code point never lies before that of the previous one
        for (int codePoint = 0; codePoint <= 0xFFFF; codePoint++) {
            while (segment < segCount && readU16(data, cmapOffset + 14 + segment * 2) < codePoint) {
                segment++;
            }

            int glyph = glyphInSegment(codePoint, segment);
            if (glyph != 0 && !visitor.visit(codePoint, glyph)) {
                return;
            }
        }
    }

    /** Returns the advance width of a glyph in font units. */
    public int advanceWidth(int glyphId) {
        if (numberOfHMetrics == 0) {
            return 0;
        }

        int index = glyphId < numberOfHMetrics ? glyphId : numberOfHMetrics - 1;
        return readU16(data, hmtxOffset + index * 4);
    }

    /** Parses a font file. */
    public static TrueTypeFont load(byte[] data) {
        return load(data, 0);
    }

    /**
     * Parses the font whose offset table starts at {@code start}: 0 for a font file, the offset of a font in a
     * collection (its table offsets count from the start of the collection) to read it there without a copy.
     */
    public static TrueTypeFont load(byte[] data, int start) {
        Objects.requireNonNull(data, "data");

        if (start < 0 || data.length - 12L < start) {
            throw new FontException("File is too short for an sfnt structure.");
        }

        long version = readU32(data, start);
        if (version == SFNT_CFF) {
            throw new UnsupportedFeatureException("CFF-based OpenType fonts (OTTO) are not supported in version 1.");
        }
        if (version == SFNT_COLLECTION) {
            throw new UnsupportedFeatureException("A TrueType collection (ttcf) holds several fonts: load one of them by its family name or from the list of the collection.");
        }
        if (version != SFNT_TRUE_TYPE && version != SFNT_APPLE_TRUE) {
            throw new FontException(String.format("Unknown sfnt version 0x%08X.", version));
        }

        int numTables = readU16(data, start + 4);
        long directoryEnd = (long) start + 12 + (numTables * 16L);
        if (directoryEnd > data.length) {
            throw new FontException("Table directory extends beyond the end of the file.");
        }

        Map<String, Table> tables = new LinkedHashMap<>();
        for (int i = 0; i < numTables; i++) {
            int record = start + 12 + (i * 16);
            String tag = new String(data, record, 4, StandardCharsets.US_ASCII);
            int offset = (int) readU32(data, record + 8);
            int length = (int) readU32(data, record + 12);

            if (offset < 0 || length < 0 || (long) offset + length > data.length) {
                throw new FontException("Table '" + tag + "' is outside the file.");
            }

            tables.put(tag, new Table(offset, length));
        }

        try {
            return new TrueTypeFont(data, tables);
        } catch (IndexOutOfBoundsException exception) {
            throw new FontException("A font table contains invalid offsets or lengths.", exception);
        }
    }

    /** The start of each font of a TrueType collection ({@code ttcf}), or {@code null} for a file that is not one. */
    public static int[] collectionOffsets(byte[] data) {
        Objects.requireNonNull(data, "data");
        if (data.length < 12 || readU32(data, 0) != SFNT_COLLECTION) {
            return null;
        }

        long count = readU32(data, 8);
        if (count == 0 || count > MAX_COLLECTION_FONTS || 12L + (count * 4L) > data.length) {
            throw new FontException("The collection header lists " + count + " fonts; a collection holds 1 to " + MAX_COLLECTION_FONTS + " within its file.");
        }

        int[] offsets = new int[(int) count];
        for (int index = 0; index < count; index++) {
            long start = readU32(data, 12 + (index * 4));
            if (start > data.length - 12L) {
                throw new FontException("A font of the collection lies outside the file.");
            }
            offsets[index] = (int) start;
        }

        return offsets;
    }

    /**
     * The fonts of a file as standalone sfnt files: a TrueType collection gives one per font, each with only its own
     * tables, so that only the chosen font is embedded; any other file is its only font.
     */
    public static List<byte[]> collectionMembers(byte[] data) {
        int[] offsets = collectionOffsets(data);
        if (offsets == null) {
            return List.of(data);
        }
        List<byte[]> members = new ArrayList<>(offsets.length);
        for (int start : offsets) {
            members.add(extractMember(data, start));
        }
        return members;
    }

    /**
     * Copies one font of a collection, whose table offsets count from the start of the collection, into a file of its
     * own. Its tables together cannot be larger than the file: a font whose records all point at one large table would
     * otherwise take that many copies of it.
     */
    public static byte[] extractMember(byte[] data, int offset) {
        int[][] records = memberRecords(data, offset);
        int directory = 12 + (records.length * 16);
        int size = directory;
        for (int[] record : records) {
            size += (record[2] + 3) & ~3;
        }

        byte[] result = new byte[size];
        System.arraycopy(data, offset, result, 0, 12);
        int position = directory;
        for (int table = 0; table < records.length; table++) {
            int record = records[table][0];
            int tableOffset = records[table][1];
            int length = records[table][2];
            int target = 12 + (table * 16);
            System.arraycopy(data, record, result, target, 8);
            writeU32(result, target + 8, position);
            writeU32(result, target + 12, length);
            System.arraycopy(data, tableOffset, result, position, length);
            position += (length + 3) & ~3;
        }

        return result;
    }

    /** Fails as {@link #extractMember} would, without the copy. */
    public static void checkMember(byte[] data, int offset) {
        memberRecords(data, offset);
    }

    /** The tables of one font of a collection: where the record, the table and its length are. */
    private static int[][] memberRecords(byte[] data, int offset) {
        int numTables = readU16(data, offset + 4);
        int directory = 12 + (numTables * 16);
        if (offset + (long) directory > data.length) {
            throw new FontException("The table directory of a font of the collection lies outside the file.");
        }

        int[][] records = new int[numTables][];
        long size = directory;
        for (int table = 0; table < numTables; table++) {
            int record = offset + 12 + (table * 16);
            long tableOffset = readU32(data, record + 8);
            long length = readU32(data, record + 12);
            if (tableOffset + length > data.length) {
                throw new FontException("Table '" + new String(data, record, 4, StandardCharsets.US_ASCII) + "' of a font of the collection lies outside the file.");
            }

            records[table] = new int[] {record, (int) tableOffset, (int) length};
            size += (length + 3) & ~3L;
            if (size > data.length + (long) directory) {
                throw new FontException("The tables of a font of the collection are larger than the file.");
            }
        }

        return records;
    }

    private static Table require(Map<String, Table> tables, String tag) {
        Table table = tables.get(tag);
        if (table == null) {
            throw new FontException("Required table '" + tag + "' is missing.");
        }
        return table;
    }

    private static void requireLength(Table table, String tag, int minimum) {
        if (table.length() < minimum) {
            throw new FontException("Table '" + tag + "' is too short.");
        }
    }

    /**
     * Reads the name entries of the name table. Windows Unicode entries are preferred (platform 3) in US English, then
     * arbitrary Unicode entries, then Mac Roman.
     */
    private static Map<Integer, String> readNames(byte[] data, Table name) {
        requireLength(name, "name", 6);
        int baseOffset = name.offset();
        int count = readU16(data, baseOffset + 2);
        int storageOffset = readU16(data, baseOffset + 4);
        if (6L + count * 12L > name.length() || storageOffset > name.length()) {
            throw new FontException("Table 'name' contains invalid offsets.");
        }

        int storage = baseOffset + storageOffset;
        Map<Integer, Integer> ranks = new HashMap<>();
        Map<Integer, String> best = new HashMap<>();

        for (int i = 0; i < count; i++) {
            int record = baseOffset + 6 + i * 12;
            int platformId = readU16(data, record);
            int languageId = readU16(data, record + 4);
            int nameId = readU16(data, record + 6);
            if (nameId != 1 && nameId != 2 && nameId != 6 && nameId != 16 && nameId != 17) {
                continue;
            }

            int length = readU16(data, record + 8);
            int offset = readU16(data, record + 10);
            int start = storage + offset;
            if ((long) storageOffset + offset + length > name.length()) {
                throw new FontException("A name extends beyond the 'name' table.");
            }

            int rank = switch (platformId) {
                case 3 -> languageId == 0x409 ? 0 : 1;
                case 0 -> 1;
                case 1 -> 2;
                default -> -1;
            };
            Integer existing = ranks.get(nameId);
            if (rank < 0 || (existing != null && existing <= rank)) {
                continue;
            }

            if (platformId != 1 && length % 2 != 0) {
                throw new FontException("A UTF-16 name has an odd byte count.");
            }

            String value = new String(data, start, length,
                    platformId == 1 ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_16BE);
            if (!value.isEmpty()) {
                ranks.put(nameId, rank);
                best.put(nameId, value);
            }
        }

        return best;
    }

    /** The offset and format (4 or 12) of the cmap subtable used. */
    private static int[] selectCmap(byte[] data, Table cmap) {
        requireLength(cmap, "cmap", 4);
        int baseOffset = cmap.offset();
        int count = readU16(data, baseOffset + 2);
        if (4L + count * 8L > cmap.length()) {
            throw new FontException("The cmap directory extends beyond the table.");
        }

        int format4 = -1;
        int format12 = -1;

        for (int i = 0; i < count; i++) {
            int record = baseOffset + 4 + i * 8;
            int platformId = readU16(data, record);
            long relativeOffset = readU32(data, record + 4);
            if (relativeOffset > cmap.length() - 2L) {
                throw new FontException("A cmap subtable is outside the table.");
            }

            int subtable = baseOffset + (int) relativeOffset;
            int format = readU16(data, subtable);

            if (format == 12) {
                if (relativeOffset > cmap.length() - 16L) {
                    throw new FontException("cmap format 12 subtable is too short.");
                }

                long subtableLength = readU32(data, subtable + 4);
                long groupCount = readU32(data, subtable + 12);
                if (subtableLength > cmap.length() - relativeOffset || 16L + groupCount * 12 > subtableLength) {
                    throw new FontException("cmap format 12 subtable is invalid.");
                }

                for (int groupIndex = 0; groupIndex < groupCount; groupIndex++) {
                    int group = subtable + 16 + groupIndex * 12;
                    long start = readU32(data, group);
                    long end = readU32(data, group + 4);
                    long startGlyph = readU32(data, group + 8);
                    if (start > end || end > 0x10FFFF || startGlyph + end - start > 0xFFFF) {
                        throw new FontException("cmap format 12 group contains invalid code points or glyphs.");
                    }
                }

                if (format12 < 0) {
                    format12 = subtable;
                }
            } else if (format == 4 && (platformId == 0 || platformId == 3)) {
                if (relativeOffset > cmap.length() - 16L) {
                    throw new FontException("cmap format 4 subtable is too short.");
                }

                int subtableLength = readU16(data, subtable + 2);
                int segmentBytes = readU16(data, subtable + 6);
                if (subtableLength > cmap.length() - relativeOffset
                        || subtableLength < 16
                        || segmentBytes == 0
                        || segmentBytes % 2 != 0
                        || 16L + segmentBytes / 2 * 8L > subtableLength) {
                    throw new FontException("cmap format 4 subtable is invalid.");
                }

                if (format4 < 0) {
                    format4 = subtable;
                }
            }
        }

        if (format12 >= 0) {
            return new int[] {format12, 12};
        }

        if (format4 >= 0) {
            return new int[] {format4, 4};
        }

        throw new UnsupportedFeatureException("No cmap subtable in format 4 or 12 found.");
    }

    /** The first segment that does not end before the code point; the segments are sorted by their end. */
    private int firstSegment(int codePoint) {
        int low = 0;
        int high = readU16(data, cmapOffset + 6) / 2;
        while (low < high) {
            int middle = (low + high) / 2;
            if (readU16(data, cmapOffset + 14 + middle * 2) < codePoint) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }

        return low;
    }

    /** The glyph of the code point in the format 4 segment {@code i}, the first that does not end before it. */
    private int glyphInSegment(int codePoint, int i) {
        int segCount = readU16(data, cmapOffset + 6) / 2;
        int endBase = cmapOffset + 14;
        int startBase = endBase + segCount * 2 + 2;
        int deltaBase = startBase + segCount * 2;
        int rangeBase = deltaBase + segCount * 2;

        if (codePoint < 0 || i >= segCount) {
            return 0;
        }

        int start = readU16(data, startBase + i * 2);
        if (codePoint < start) {
            return 0;
        }

        int delta = readI16(data, deltaBase + i * 2);
        int rangeOffset = readU16(data, rangeBase + i * 2);
        if (rangeOffset == 0) {
            return (codePoint + delta) & 0xFFFF;
        }

        // idRangeOffset is relative to its own field (not to the start of glyphIdArray).
        int glyphAddress = rangeBase + i * 2 + rangeOffset + (codePoint - start) * 2;
        if (glyphAddress + 2 > cmapEnd) {
            return 0;
        }

        int glyph = readU16(data, glyphAddress);
        return glyph == 0 ? 0 : (glyph + delta) & 0xFFFF;
    }

    private int lookupFormat12(int codePoint) {
        int groupCount = (int) readU32(data, cmapOffset + 12);
        int groupsBase = cmapOffset + 16;

        int low = 0;
        int high = groupCount - 1;
        while (low <= high) {
            int mid = (low + high) / 2;
            int group = groupsBase + mid * 12;
            int start = (int) readU32(data, group);
            int end = (int) readU32(data, group + 4);

            if (codePoint < start) {
                high = mid - 1;
            } else if (codePoint > end) {
                low = mid + 1;
            } else {
                int startGlyph = (int) readU32(data, group + 8);
                return (startGlyph + (codePoint - start)) & 0xFFFF;
            }
        }

        return 0;
    }

    private static int readU16(byte[] data, int offset) {
        Objects.checkFromIndexSize(offset, 2, data.length);
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private static short readI16(byte[] data, int offset) {
        return (short) readU16(data, offset);
    }

    private static long readU32(byte[] data, int offset) {
        Objects.checkFromIndexSize(offset, 4, data.length);
        return ((long) readU16(data, offset) << 16) | readU16(data, offset + 2);
    }

    private static void writeU32(byte[] data, int offset, int value) {
        data[offset] = (byte) (value >>> 24);
        data[offset + 1] = (byte) (value >>> 16);
        data[offset + 2] = (byte) (value >>> 8);
        data[offset + 3] = (byte) value;
    }
}
