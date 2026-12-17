package com.maganati.reglet.fonts;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.FontException;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.fonts.internal.TrueTypeFont;
import java.io.IOException;
import java.lang.ref.SoftReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A validated, caller-provided TrueType font (one style, e.g. "Noto Sans Bold"). Supported are glyf-based TrueType
 * fonts, also from a collection ({@code .ttc}), of which only the chosen font is kept and embedded; CFF-based OpenType
 * fonts (OTTO) are rejected. The instance is immutable and can be used in parallel.
 */
public final class FontFace {
    /** What the font says about itself, kept apart from its data. */
    private record Info(String family, String style, String postScript, int weight, boolean bold, boolean italic, int glyphs, int unitsPerEm,
            int ascender, int descender, int lineGap, int embeddingFlags) {
        static Info of(TrueTypeFont font) {
            return new Info(font.familyName(), font.subfamilyName(), font.postScriptName(), font.weightClass(), font.isBold(), font.isItalic(),
                    font.numGlyphs(), font.unitsPerEm(), font.ascender(), font.descender(), font.lineGap(), font.embeddingFlags());
        }
    }

    private final Info info;
    private final FontEmbeddingPermission embedding;

    /** The parsed font, or null for an installed one, which is read from {@link #file} when needed. */
    private final TrueTypeFont font;
    private final Path file;
    private final int start;
    /** An installed font once read; the garbage collector may take it when memory runs short. */
    private volatile SoftReference<TrueTypeFont> read = new SoftReference<>(null);

    private FontFace(Info info, TrueTypeFont font, Path file, int start) {
        this.info = info;
        this.font = font;
        this.file = file;
        this.start = start;
        int usage = info.embeddingFlags() & 0xF;
        if (usage == 0) {
            embedding = FontEmbeddingPermission.INSTALLABLE;
        } else if ((usage & 0x8) != 0) {
            embedding = FontEmbeddingPermission.EDITABLE;
        } else if ((usage & 0x4) != 0) {
            embedding = FontEmbeddingPermission.PREVIEW_AND_PRINT;
        } else if ((usage & 0x2) != 0) {
            embedding = FontEmbeddingPermission.RESTRICTED;
        } else {
            embedding = FontEmbeddingPermission.INSTALLABLE;
        }
    }

    /** Family name per font file (typographic family, otherwise name ID 1). */
    public String familyName() {
        return info.family();
    }

    /** Style name per font file, e.g. "Bold Italic". */
    public String styleName() {
        return info.style();
    }

    /** PostScript name per font file. */
    public String postScriptName() {
        return info.postScript();
    }

    /** Weight (100–900; 400 = normal, 700 = bold). */
    public int weight() {
        return info.weight();
    }

    /** Whether the file contains a bold style. */
    public boolean isBold() {
        return info.bold();
    }

    /** Whether the file contains an italic or oblique style. */
    public boolean isItalic() {
        return info.italic();
    }

    /** Number of glyphs. */
    public int glyphCount() {
        return info.glyphs();
    }

    /** Font design units per em ({@code head.unitsPerEm}). */
    public int unitsPerEm() {
        return info.unitsPerEm();
    }

    /** Ascender above the baseline in font units ({@code hhea.ascender}), as the PDF writer uses it. */
    public int ascent() {
        return info.ascender();
    }

    /** Descender below the baseline in font units, as a positive value ({@code -hhea.descender}). */
    public int descent() {
        return -info.descender();
    }

    /** Extra gap between lines in font units ({@code hhea.lineGap}). */
    public int lineGap() {
        return info.lineGap();
    }

    /** Embedding right per OS/2 {@code fsType}. */
    public FontEmbeddingPermission embedding() {
        return embedding;
    }

    /**
     * Whether the outlines may be embedded: not for a restricted license and not if the font only allows bitmap
     * embedding (fsType bit 9).
     */
    public boolean canEmbed() {
        return embedding != FontEmbeddingPermission.RESTRICTED && (info.embeddingFlags() & 0x200) == 0;
    }

    /** Whether the font may be reduced to the used glyphs when embedding (fsType bit 8 not set). */
    public boolean allowsSubsetting() {
        return (info.embeddingFlags() & 0x100) == 0;
    }

    /** Internal API: the parsed font for the writers. */
    public TrueTypeFont font() {
        if (font != null) {
            return font;
        }

        TrueTypeFont known = read.get();
        if (known == null) {
            known = readFont(readFile(file), start);
            read = new SoftReference<>(known);
        }

        return known;
    }

    /** Internal API: the unchanged bytes of the font file, without a copy; do not modify. */
    public byte[] data() {
        return font().data();
    }

    /**
     * The fonts of a file that can be used, without their data: it is read again when a font is needed. Installed fonts are
     * hundreds of megabytes, of which a document takes a few.
     *
     * @throws FontException the file is corrupted
     */
    static List<FontFace> scan(Path file) throws IOException {
        byte[] data = Files.readAllBytes(file);
        int[] offsets = TrueTypeFont.collectionOffsets(data);
        List<FontFace> faces = new ArrayList<>();
        for (int start : offsets != null ? offsets : new int[] {0}) {
            if (offsets != null) {
                TrueTypeFont.checkMember(data, start);
            }
        }

        for (int start : offsets != null ? offsets : new int[] {0}) {
            try {
                faces.add(new FontFace(Info.of(TrueTypeFont.load(data, start)), null, file, start));
            } catch (FontException | UnsupportedFeatureException | DocumentValidationException exception) {
                // One unusable font of a collection is skipped, the others stay.
            }
        }

        return faces;
    }

    /** This font with its data in memory. */
    FontFace loaded() {
        return font != null ? this : new FontFace(info, font(), null, 0);
    }

    /**
     * Loads and validates a font from bytes; of a collection ({@code .ttc}) its first font. The bytes are copied.
     *
     * @throws FontException the file is corrupted
     * @throws UnsupportedFeatureException CFF or cmap format is not supported
     */
    public static FontFace load(byte[] data) {
        return first(data.clone());
    }

    /**
     * Loads the font of a family from bytes: of a collection ({@code .ttc}) the font whose {@link #familyName()} is
     * {@code familyName} (case-insensitive), such as "Microsoft YaHei" beside "Microsoft YaHei UI".
     *
     * @throws FontException the file is corrupted, or no font of it has the family; the message names those it has
     * @throws UnsupportedFeatureException CFF or cmap format is not supported
     */
    public static FontFace load(byte[] data, String familyName) {
        return pick(data.clone(), familyName, "the data");
    }

    /**
     * All fonts of a collection ({@code .ttc}) in their order there; a single font file gives one.
     *
     * @throws FontException the file is corrupted
     * @throws UnsupportedFeatureException CFF or cmap format of one of the fonts is not supported
     */
    public static List<FontFace> loadCollection(byte[] data) {
        return all(data.clone());
    }

    /**
     * Loads and validates a font from a file ({@code .ttf}; of a {@code .ttc} its first font).
     *
     * @throws FontException the file is corrupted or unreadable
     * @throws UnsupportedFeatureException CFF or cmap format is not supported
     */
    public static FontFace loadFile(Path path) {
        return first(readFile(path));
    }

    /**
     * Loads the font of a family from a file, for example {@code loadFile(Path.of("C:/Windows/Fonts/msyh.ttc"),
     * "Microsoft YaHei")}.
     *
     * @throws FontException the file is corrupted or unreadable, or no font of it has the family
     * @throws UnsupportedFeatureException CFF or cmap format is not supported
     */
    public static FontFace loadFile(Path path, String familyName) {
        return pick(readFile(path), familyName, String.valueOf(path.getFileName()));
    }

    /**
     * All fonts of a collection file ({@code .ttc}); a single font file gives one.
     *
     * @throws FontException the file is corrupted or unreadable
     * @throws UnsupportedFeatureException CFF or cmap format of one of the fonts is not supported
     */
    public static List<FontFace> loadCollectionFile(Path path) {
        return all(readFile(path));
    }

    private static List<FontFace> all(byte[] data) {
        return TrueTypeFont.collectionMembers(data).stream().map(FontFace::of).toList();
    }

    private static FontFace of(byte[] data) {
        TrueTypeFont font = TrueTypeFont.load(data);
        return new FontFace(Info.of(font), font, null, 0);
    }

    private static TrueTypeFont readFont(byte[] data, int start) {
        return TrueTypeFont.load(TrueTypeFont.collectionOffsets(data) != null ? TrueTypeFont.extractMember(data, start) : data);
    }

    /** The font of a file, of a collection its first one (only that one is copied out). */
    private static FontFace first(byte[] data) {
        int[] offsets = TrueTypeFont.collectionOffsets(data);
        return offsets != null ? of(TrueTypeFont.extractMember(data, offsets[0])) : of(data);
    }

    /**
     * The font of a family: the fonts of a collection are read where they are, and only the chosen one is copied out.
     * A font that cannot be read is no candidate.
     */
    private static FontFace pick(byte[] data, String familyName, String source) {
        Objects.requireNonNull(familyName, "familyName");
        if (familyName.isEmpty()) {
            throw new IllegalArgumentException("The value cannot be an empty string. (Parameter 'familyName')");
        }

        List<String> names = new ArrayList<>();
        int[] offsets = TrueTypeFont.collectionOffsets(data);
        for (int start : offsets != null ? offsets : new int[] {0}) {
            String family;
            try {
                family = TrueTypeFont.load(data, start).familyName();
            } catch (FontException | UnsupportedFeatureException exception) {
                continue;
            }

            if (family.equalsIgnoreCase(familyName)) {
                return offsets == null ? of(data) : of(TrueTypeFont.extractMember(data, start));
            }

            if (!names.contains(family)) {
                names.add(family);
            }
        }

        throw new FontException(source + " has no font of the family '" + familyName + "' (it has: " + String.join(", ", names) + ").");
    }

    private static byte[] readFile(Path path) {
        Objects.requireNonNull(path, "path");
        try {
            return Files.readAllBytes(path);
        } catch (IOException | SecurityException exception) {
            throw new FontException("The font file '" + path.getFileName() + "' could not be read.", exception);
        }
    }

    /** Whether the font contains a glyph for the code point. */
    public boolean supports(int codePoint) {
        return font().glyphId(codePoint) != 0;
    }

    /** Whether the font can render all characters of the text. */
    public boolean canRender(String text) {
        return missingCodePoints(text).isEmpty();
    }

    /** The code points of the text without a glyph (deduplicated, in text order). */
    public List<Integer> missingCodePoints(String text) {
        Objects.requireNonNull(text, "text");

        List<Integer> missing = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        // .NET EnumerateRunes yields U+FFFD for a lone surrogate.
        text.codePoints().map(cp -> cp >= 0xD800 && cp <= 0xDFFF ? 0xFFFD : cp).forEach(cp -> {
            if (!supports(cp) && seen.add(cp)) {
                missing.add(cp);
            }
        });

        return List.copyOf(missing);
    }

    @Override
    public String toString() {
        return familyName() + " " + styleName();
    }
}
