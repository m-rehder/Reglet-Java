package com.maganati.reglet.pdf;

import com.maganati.reglet.FontException;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Validating reader of the OpenType layout tables {@code GSUB}, {@code GPOS} and {@code GDEF} (phase P, P01): GSUB 1
 * (single), 4 (ligature) and GPOS 1 (single), 2 (pair) and 4 (mark base), each including extension lookups (GSUB 7,
 * GPOS 9). Damaged tables are reported as {@link FontException}.
 */
final class OpenTypeLayout {
    static final int SCRIPT_LATIN = tag("latn");
    static final int SCRIPT_ARABIC = tag("arab");
    static final int SCRIPT_HEBREW = tag("hebr");
    static final int SCRIPT_DEFAULT = tag("DFLT");

    static final int FEATURE_LIGA = tag("liga");
    static final int FEATURE_RLIG = tag("rlig");
    static final int FEATURE_KERN = tag("kern");
    static final int FEATURE_ISOL = tag("isol");
    static final int FEATURE_INIT = tag("init");
    static final int FEATURE_MEDI = tag("medi");
    static final int FEATURE_FINA = tag("fina");

    /** A tagged record of a script or feature list. */
    private record TagRecord(int tag, int offset) {}

    /** The result of a positioning lookup in font units. */
    record Adjustment(double x, double y) {}

    private final byte[] data;
    private final LayoutTable gsub;
    private final LayoutTable gpos;
    private final int[] glyphClasses;
    private final int glyphClassCount;

    private OpenTypeLayout(byte[] data, LayoutTable gsub, LayoutTable gpos, int[] glyphClasses, int glyphClassCount) {
        this.data = data;
        this.gsub = gsub;
        this.gpos = gpos;
        this.glyphClasses = glyphClasses;
        this.glyphClassCount = glyphClassCount;
    }

    boolean hasGsub() {
        return gsub != null;
    }

    boolean hasGpos() {
        return gpos != null;
    }

    boolean hasGlyphClasses() {
        return glyphClasses != null;
    }

    /** Loads the layout tables of a font; null if none is present; throws {@link FontException} for damaged tables. */
    static OpenTypeLayout tryCreate(TrueTypeFont font) {
        Objects.requireNonNull(font, "font");
        byte[] data = font.data();
        TrueTypeFont.Table gsubTable = font.table("GSUB");
        TrueTypeFont.Table gposTable = font.table("GPOS");
        TrueTypeFont.Table gdefTable = font.table("GDEF");
        LayoutTable gsub = gsubTable != null ? LayoutTable.parse(data, gsubTable.offset(), gsubTable.length(), "GSUB") : null;
        LayoutTable gpos = gposTable != null ? LayoutTable.parse(data, gposTable.offset(), gposTable.length(), "GPOS") : null;
        int[] classCount = {0};
        int[] glyphClasses = gdefTable != null ? parseGlyphClasses(data, gdefTable.offset(), gdefTable.length(), classCount) : null;
        if (gsub == null && gpos == null && glyphClasses == null) {
            return null;
        }
        return new OpenTypeLayout(data, gsub, gpos, glyphClasses, classCount[0]);
    }

    /** GDEF glyph class (1 base, 2 ligature, 3 mark, 4 component; 0 no class). */
    int glyphClass(int glyph) {
        return glyphClasses != null && glyph < glyphClassCount ? glyphClasses[glyph] : 0;
    }

    /** Lookup indices of a feature for a script (in application order). */
    List<Integer> featureLookups(boolean positioning, int scriptTag, int featureTag) {
        LayoutTable table = positioning ? gpos : gsub;
        if (table == null) {
            return List.of();
        }
        List<Integer> lookups = null;
        for (int featureIndex : table.scriptFeatureIndices(data, scriptTag)) {
            if (featureIndex < 0 || featureIndex >= table.features.length) {
                continue;
            }
            TagRecord feature = table.features[featureIndex];
            if (feature.tag() != featureTag) {
                continue;
            }
            int count = u16(feature.offset() + 2, table.limit, "Feature");
            if (lookups == null) {
                lookups = new ArrayList<>(count);
            }
            for (int i = 0; i < count; i++) {
                lookups.add(u16(feature.offset() + 4 + i * 2, table.limit, "Feature-Lookup"));
            }
        }
        return lookups != null ? lookups : List.of();
    }

    /** Applies a single substitution (GSUB 1); null when the lookup does not cover the glyph. */
    Integer singleSubstitute(int lookupIndex, int glyph) {
        int[] lookup = lookup(gsub, lookupIndex);
        if (lookup == null) {
            return null;
        }
        int count = u16(lookup[0] + 4, gsub.limit, "Lookup");
        for (int i = 0; i < count; i++) {
            int subtable = u16(lookup[0] + 6 + i * 2, gsub.limit, "lookup subtable");
            int[] resolved = resolveSubtable(gsub.limit, lookup[0] + subtable, lookup[1], false);
            int offset = resolved[1];
            int index = resolved[0] == 1 ? coverageIndex(offset + u16(offset + 2, gsub.limit, "SingleSubst"), gsub.limit, glyph) : -1;
            if (index < 0) {
                continue;
            }
            int format = u16(offset, gsub.limit, "SingleSubst");
            return format == 2 ? u16(offset + 6 + index * 2, gsub.limit, "SingleSubst-Glyphe")
                    : (glyph + i16(offset + 4, gsub.limit, "SingleSubst-Delta")) & 0xFFFF;
        }
        return null;
    }

    /** A ligature (GSUB 4) whose components match the glyphs at {@code start}: {ligature, component count}, or null. */
    int[] ligature(List<Integer> glyphs, int start, int lookupIndex) {
        int[] lookup = lookup(gsub, lookupIndex);
        if (lookup == null) {
            return null;
        }
        int limit = gsub.limit;
        int count = u16(lookup[0] + 4, limit, "Lookup");
        for (int i = 0; i < count; i++) {
            int subtable = u16(lookup[0] + 6 + i * 2, limit, "lookup subtable");
            int[] resolved = resolveSubtable(limit, lookup[0] + subtable, lookup[1], false);
            if (resolved[0] != 4) {
                continue;
            }
            int offset = resolved[1];
            int coverageIndex = coverageIndex(offset + u16(offset + 2, limit, "LigatureSubst"), limit, glyphs.get(start));
            if (coverageIndex < 0) {
                continue;
            }
            int setCount = u16(offset + 4, limit, "LigatureSet");
            if (coverageIndex >= setCount) {
                continue;
            }
            int set = offset + u16(offset + 6 + coverageIndex * 2, limit, "LigatureSet");
            int ligatureCount = u16(set, limit, "LigatureSet");
            for (int ligatureIndex = 0; ligatureIndex < ligatureCount; ligatureIndex++) {
                int candidate = set + u16(set + 2 + ligatureIndex * 2, limit, "ligature");
                int glyph = u16(candidate, limit, "ligature");
                int components = u16(candidate + 2, limit, "ligature");
                if (components == 0 || start + components > glyphs.size()) {
                    continue;
                }
                boolean matches = true;
                for (int component = 1; component < components; component++) {
                    if (u16(candidate + 2 + component * 2, limit, "ligature component") != glyphs.get(start + component)) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    return new int[] {glyph, components};
                }
            }
        }
        return null;
    }

    /** A kerning pair adjustment (GPOS 2): {x advance, x placement} in font units, or null. */
    Adjustment kern(int lookupIndex, int first, int second) {
        int[] lookup = lookup(gpos, lookupIndex);
        if (lookup == null) {
            return null;
        }
        int count = u16(lookup[0] + 4, gpos.limit, "Lookup");
        for (int i = 0; i < count; i++) {
            int subtable = u16(lookup[0] + 6 + i * 2, gpos.limit, "lookup subtable");
            int[] resolved = resolveSubtable(gpos.limit, lookup[0] + subtable, lookup[1], true);
            Adjustment adjustment = resolved[0] == 2 ? pairAdjustment(resolved[1], first, second) : null;
            if (adjustment != null) {
                return adjustment;
            }
        }
        return null;
    }

    /** Mark positioning over a base glyph (GPOS 4): {dx, dy}, or null. */
    Adjustment markBase(int lookupIndex, int mark, int baseGlyph) {
        int[] lookup = lookup(gpos, lookupIndex);
        if (lookup == null) {
            return null;
        }
        int count = u16(lookup[0] + 4, gpos.limit, "Lookup");
        for (int i = 0; i < count; i++) {
            int subtable = u16(lookup[0] + 6 + i * 2, gpos.limit, "lookup subtable");
            int[] resolved = resolveSubtable(gpos.limit, lookup[0] + subtable, lookup[1], true);
            Adjustment adjustment = resolved[0] == 4 ? markToBase(resolved[1], mark, baseGlyph) : null;
            if (adjustment != null) {
                return adjustment;
            }
        }
        return null;
    }

    private Adjustment pairAdjustment(int subtable, int first, int second) {
        int limit = gpos.limit;
        int format = u16(subtable, limit, "PairPos");
        int coverageIndex = coverageIndex(subtable + u16(subtable + 2, limit, "PairPos"), limit, first);
        if (coverageIndex < 0) {
            return null;
        }
        int valueFormat1 = u16(subtable + 4, limit, "PairPos");
        int valueFormat2 = u16(subtable + 6, limit, "PairPos");

        if (format == 1) {
            int pairSetCount = u16(subtable + 8, limit, "PairPos");
            if (coverageIndex >= pairSetCount) {
                return null;
            }
            int pairSet = subtable + u16(subtable + 10 + coverageIndex * 2, limit, "PairSet");
            int pairValueCount = u16(pairSet, limit, "PairSet");
            int valueSize = valueSize(valueFormat1) + valueSize(valueFormat2);
            int position = pairSet + 2;
            for (int i = 0; i < pairValueCount; i++) {
                if (u16(position, limit, "PairValue") == second) {
                    double[] value = valueRecord(position + 2, limit, valueFormat1);
                    return new Adjustment(value[2], value[0]);
                }
                position += 2 + valueSize;
            }
            return null;
        }
        if (format != 2) {
            return null;
        }

        int classDef1 = subtable + u16(subtable + 8, limit, "PairPos");
        int classDef2 = subtable + u16(subtable + 10, limit, "PairPos");
        int class1Count = u16(subtable + 12, limit, "PairPos");
        int class2Count = u16(subtable + 14, limit, "PairPos");
        int class1 = classOf(classDef1, limit, first);
        int class2 = classOf(classDef2, limit, second);
        if (class1 >= class1Count || class2 >= class2Count) {
            return null;
        }
        int recordSize = valueSize(valueFormat1) + valueSize(valueFormat2);
        double[] value = valueRecord(subtable + 16 + (class1 * class2Count + class2) * recordSize, limit, valueFormat1);
        return new Adjustment(value[2], value[0]);
    }

    private Adjustment markToBase(int subtable, int mark, int baseGlyph) {
        int limit = gpos.limit;
        int markCoverage = subtable + u16(subtable + 2, limit, "MarkBasePos");
        int baseCoverage = subtable + u16(subtable + 4, limit, "MarkBasePos");
        int markClassCount = u16(subtable + 6, limit, "MarkBasePos");
        int markArray = subtable + u16(subtable + 8, limit, "MarkBasePos");
        int baseArray = subtable + u16(subtable + 10, limit, "MarkBasePos");
        int markIndex = coverageIndex(markCoverage, limit, mark);
        int baseIndex = markIndex < 0 ? -1 : coverageIndex(baseCoverage, limit, baseGlyph);
        if (markIndex < 0 || baseIndex < 0) {
            return null;
        }
        int markClass = u16(markArray + 2 + markIndex * 4, limit, "MarkArray");
        int markAnchorOffset = u16(markArray + 2 + markIndex * 4 + 2, limit, "MarkArray");
        int baseAnchorOffset = u16(baseArray + 2 + (baseIndex * markClassCount + markClass) * 2, limit, "BaseArray");
        double[] markAnchor = anchor(markArray + markAnchorOffset, limit);
        double[] baseAnchor = anchor(baseArray + baseAnchorOffset, limit);
        return new Adjustment(baseAnchor[0] - markAnchor[0], baseAnchor[1] - markAnchor[1]);
    }

    /** {lookup offset, lookup type}, or null. */
    private int[] lookup(LayoutTable table, int lookupIndex) {
        if (table == null || lookupIndex < 0 || lookupIndex >= table.lookups.length) {
            return null;
        }
        int offset = table.lookups[lookupIndex];
        return new int[] {offset, u16(offset, table.limit, "Lookup")};
    }

    /** {type, offset} of a subtable, through an extension lookup. */
    private int[] resolveSubtable(int limit, int subtable, int lookupType, boolean positioning) {
        int extensionType = positioning ? 9 : 7;
        if (lookupType != extensionType) {
            return new int[] {lookupType, subtable};
        }
        int type = u16(subtable + 2, limit, "Extension-Lookup");
        int offset = (int) u32(subtable + 4, limit, "Extension-Lookup");
        return new int[] {type, subtable + offset};
    }

    /** The coverage index of a glyph, or -1. */
    private int coverageIndex(int coverage, int limit, int glyph) {
        if (coverage == 0) {
            return -1;
        }
        int format = u16(coverage, limit, "Coverage");
        if (format == 1) {
            int count = u16(coverage + 2, limit, "Coverage");
            for (int i = 0; i < count; i++) {
                if (u16(coverage + 4 + i * 2, limit, "Coverage-Glyphe") == glyph) {
                    return i;
                }
            }
            return -1;
        }
        if (format != 2) {
            throw new FontException("Coverage format " + format + " is not supported.");
        }
        int rangeCount = u16(coverage + 2, limit, "Coverage");
        for (int i = 0; i < rangeCount; i++) {
            int range = coverage + 4 + i * 6;
            int start = u16(range, limit, "Coverage-Bereich");
            int end = u16(range + 2, limit, "Coverage-Bereich");
            if (glyph >= start && glyph <= end) {
                return u16(range + 4, limit, "Coverage-Bereich") + (glyph - start);
            }
        }
        return -1;
    }

    private int classOf(int classDef, int limit, int glyph) {
        if (classDef == 0) {
            return 0;
        }
        int format = u16(classDef, limit, "ClassDef");
        if (format == 1) {
            int start = u16(classDef + 2, limit, "ClassDef");
            int count = u16(classDef + 4, limit, "ClassDef");
            return glyph >= start && glyph < start + count ? u16(classDef + 6 + (glyph - start) * 2, limit, "ClassDef") : 0;
        }
        if (format != 2) {
            throw new FontException("ClassDef format " + format + " is not supported.");
        }
        int rangeCount = u16(classDef + 2, limit, "ClassDef");
        for (int i = 0; i < rangeCount; i++) {
            int range = classDef + 4 + i * 6;
            int start = u16(range, limit, "ClassDef-Bereich");
            int end = u16(range + 2, limit, "ClassDef-Bereich");
            if (glyph >= start && glyph <= end) {
                return u16(range + 4, limit, "ClassDef-Bereich");
            }
        }
        return 0;
    }

    private double[] anchor(int anchor, int limit) {
        int format = u16(anchor, limit, "Anchor");
        if (format < 1 || format > 3) {
            throw new FontException("Anchor format " + format + " is not supported.");
        }
        return new double[] {i16(anchor + 2, limit, "Anchor"), i16(anchor + 4, limit, "Anchor")};
    }

    /** {x placement, y placement, x advance, y advance}. */
    private double[] valueRecord(int offset, int limit, int format) {
        double[] values = new double[4];
        int position = offset;
        for (int index = 0; index < 4; index++) {
            if ((format & (1 << index)) != 0) {
                values[index] = i16(position, limit, "ValueRecord");
                position += 2;
            }
        }
        // device offsets (0x10..0x80) are not evaluated but occupy 2 bytes each.
        return values;
    }

    private static int valueSize(int format) {
        return Integer.bitCount(format & 0xFF) * 2;
    }

    private static int[] parseGlyphClasses(byte[] data, int offset, int length, int[] classCount) {
        classCount[0] = 0;
        if (length < 12) {
            throw new FontException("GDEF is too short.");
        }
        int limit = offset + length;
        int classDefOffset = readU16(data, offset + 4, limit, "GDEF");
        if (classDefOffset == 0) {
            return null;
        }
        int classDef = offset + classDefOffset;
        int format = readU16(data, classDef, limit, "GDEF-GlyphClassDef");
        Map<Integer, Integer> classes = new HashMap<>();
        int maxGlyph = -1;
        if (format == 1) {
            int start = readU16(data, classDef + 2, limit, "GDEF-GlyphClassDef");
            int count = readU16(data, classDef + 4, limit, "GDEF-GlyphClassDef");
            for (int i = 0; i < count; i++) {
                int glyph = start + i;
                classes.put(glyph, readU16(data, classDef + 6 + i * 2, limit, "GDEF-GlyphClassDef"));
                maxGlyph = Math.max(maxGlyph, glyph);
            }
        } else if (format == 2) {
            int rangeCount = readU16(data, classDef + 2, limit, "GDEF-GlyphClassDef");
            for (int i = 0; i < rangeCount; i++) {
                int range = classDef + 4 + i * 6;
                int start = readU16(data, range, limit, "GDEF-GlyphClassDef");
                int end = readU16(data, range + 2, limit, "GDEF-GlyphClassDef");
                int value = readU16(data, range + 4, limit, "GDEF-GlyphClassDef");
                for (int glyph = start; glyph <= end; glyph++) {
                    classes.put(glyph, value);
                }
                maxGlyph = Math.max(maxGlyph, end);
            }
        } else {
            throw new FontException("GDEF GlyphClassDef format " + format + " is not supported.");
        }
        classCount[0] = maxGlyph + 1;
        int[] result = new int[classCount[0]];
        classes.forEach((glyph, value) -> result[glyph] = value);
        return result;
    }

    static int tag(String value) {
        return (value.charAt(0) << 24) | (value.charAt(1) << 16) | (value.charAt(2) << 8) | value.charAt(3);
    }

    static String tagToString(int tag) {
        return new String(new char[] {(char) (tag >>> 24), (char) ((tag >> 16) & 0xFF), (char) ((tag >> 8) & 0xFF), (char) (tag & 0xFF)});
    }

    private static FontException malformed(String what) {
        return new FontException("OpenType layout is invalid: " + what + " outside the table.");
    }

    private int u16(int offset, int limit, String what) {
        return readU16(data, offset, limit, what);
    }

    private static int readU16(byte[] data, int offset, int limit, String what) {
        if (offset < 0 || limit < offset + 2) {
            throw malformed(what);
        }
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }

    private int i16(int offset, int limit, String what) {
        return (short) readU16(data, offset, limit, what);
    }

    private long u32(int offset, int limit, String what) {
        return readU32(data, offset, limit, what);
    }

    private static long readU32(byte[] data, int offset, int limit, String what) {
        if (offset < 0 || limit < offset + 4) {
            throw malformed(what);
        }
        return ((long) readU16(data, offset, limit, what) << 16) | readU16(data, offset + 2, limit, what);
    }

    /** Script, feature and lookup directory of a GSUB/GPOS table. */
    private static final class LayoutTable {
        final TagRecord[] scripts;
        final TagRecord[] features;
        final int[] lookups;
        final int limit;

        private LayoutTable(TagRecord[] scripts, TagRecord[] features, int[] lookups, int limit) {
            this.scripts = scripts;
            this.features = features;
            this.lookups = lookups;
            this.limit = limit;
        }

        static LayoutTable parse(byte[] data, int offset, int length, String tag) {
            if (length < 10) {
                throw new FontException("Table '" + tag + "' is too short.");
            }
            int limit = offset + length;
            int major = readU16(data, offset, limit, tag);
            if (major != 1) {
                throw new FontException("Table '" + tag + "' has unknown version " + major + ".");
            }
            int scriptList = offset + readU16(data, offset + 4, limit, tag);
            int featureList = offset + readU16(data, offset + 6, limit, tag);
            int lookupList = offset + readU16(data, offset + 8, limit, tag);
            LayoutTable result = new LayoutTable(records(data, scriptList, limit, tag, "ScriptList"), records(data, featureList, limit, tag, "FeatureList"),
                    offsets(data, lookupList, limit, tag, "LookupList"), limit);
            result.validate(data, tag);
            return result;
        }

        /** Feature indices of a script's default LangSys (with DFLT fallback). */
        List<Integer> scriptFeatureIndices(byte[] data, int scriptTag) {
            TagRecord script = findScript(scriptTag);
            if (script == null) {
                return List.of();
            }
            int scriptOffset = script.offset();
            int defaultLangSys = readU16(data, scriptOffset, limit, "Script");
            int langSysCount = readU16(data, scriptOffset + 2, limit, "Script");
            int langSys = defaultLangSys != 0 ? scriptOffset + defaultLangSys
                    : langSysCount > 0 ? scriptOffset + readU16(data, scriptOffset + 8, limit, "LangSys") : 0;
            if (langSys == 0) {
                return List.of();
            }
            int required = readU16(data, langSys + 2, limit, "LangSys");
            int count = readU16(data, langSys + 4, limit, "LangSys");
            List<Integer> indices = new ArrayList<>(count + 1);
            if (required != 0xFFFF) {
                indices.add(required);
            }
            for (int i = 0; i < count; i++) {
                indices.add(readU16(data, langSys + 6 + i * 2, limit, "LangSys"));
            }
            return indices;
        }

        private TagRecord findScript(int scriptTag) {
            TagRecord first = null;
            TagRecord fallback = null;
            for (TagRecord script : scripts) {
                if (first == null) {
                    first = script;
                }
                if (script.tag() == scriptTag) {
                    return script;
                }
                if (script.tag() == SCRIPT_DEFAULT) {
                    fallback = script;
                }
            }
            return fallback != null ? fallback : first;
        }

        private void validate(byte[] data, String tag) {
            for (TagRecord feature : features) {
                readU16(data, feature.offset() + 2, limit, tag + " Feature");
            }
            for (int lookup : lookups) {
                int type = readU16(data, lookup, limit, tag + " Lookup");
                int subtableCount = readU16(data, lookup + 4, limit, tag + " Lookup");
                for (int i = 0; i < subtableCount; i++) {
                    int subtable = lookup + readU16(data, lookup + 6 + i * 2, limit, tag + " Lookup");
                    // check only the header structure; the content evaluation happens on apply.
                    readU16(data, subtable, limit, tag + " Subtable");
                    if ((tag.equals("GSUB") && type == 7) || (tag.equals("GPOS") && type == 9)) {
                        int extensionOffset = (int) readU32(data, subtable + 4, limit, tag + " Extension");
                        readU16(data, subtable + extensionOffset, limit, tag + " Extension");
                    }
                }
            }
        }

        private static TagRecord[] records(byte[] data, int list, int limit, String tag, String what) {
            int count = readU16(data, list, limit, tag + " " + what);
            TagRecord[] records = new TagRecord[count];
            for (int i = 0; i < count; i++) {
                int record = list + 2 + i * 6;
                int recordTag = (readU16(data, record, limit, tag) << 16) | readU16(data, record + 2, limit, tag);
                records[i] = new TagRecord(recordTag, list + readU16(data, record + 4, limit, tag));
            }
            return records;
        }

        private static int[] offsets(byte[] data, int list, int limit, String tag, String what) {
            int count = readU16(data, list, limit, tag + " " + what);
            int[] offsets = new int[count];
            for (int i = 0; i < count; i++) {
                offsets[i] = list + readU16(data, list + 2 + i * 2, limit, tag + " " + what);
            }
            return offsets;
        }
    }
}
