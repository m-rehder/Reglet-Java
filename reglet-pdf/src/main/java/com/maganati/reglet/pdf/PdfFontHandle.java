package com.maganati.reglet.pdf;

import com.maganati.reglet.pdf.internal.FontMeasure;
import com.maganati.reglet.UnsupportedFeatureException;
import com.maganati.reglet.pdf.internal.PdfFontMetrics;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** A resolved font: resource name, metrics and encoding. */
final class PdfFontHandle implements FontMeasure {
    private static final String MISSING_GLYPH_MESSAGE =
            "PDF/A and PDF/UA: the embedded font has no glyph for a character of the text, and PDF/A and PDF/UA forbid drawing the replacement glyph; embed a font that contains it.";

    private final Supplier<String> resourceNameFactory;
    private final PdfFontMetrics metrics;
    private final boolean embedded;
    private final Function<String, byte[]> encode;
    private final Predicate<String> canEncode;
    private final boolean syntheticBold;
    private final boolean syntheticItalic;
    private final TextShaper shaper;
    private final BiConsumer<String, List<ShapedGlyph>> recordShaped;
    private final boolean requireGlyphs;
    private String resourceName;
    private PdfFontHandle withoutKerning;

    /** {@code resourceName} registers the font resource on first use, so a font that is only measured is not written. */
    PdfFontHandle(Supplier<String> resourceName, PdfFontMetrics metrics, boolean embedded, Function<String, byte[]> encode, Predicate<String> canEncode,
            boolean syntheticBold, boolean syntheticItalic, TextShaper shaper, BiConsumer<String, List<ShapedGlyph>> recordShaped, boolean requireGlyphs) {
        this.resourceNameFactory = resourceName;
        this.metrics = metrics;
        this.embedded = embedded;
        this.encode = encode;
        this.canEncode = Objects.requireNonNull(canEncode, "canEncode");
        this.syntheticBold = syntheticBold;
        this.syntheticItalic = syntheticItalic;
        this.shaper = shaper;
        this.recordShaped = recordShaped;
        this.requireGlyphs = requireGlyphs;
    }

    PdfFontHandle(Supplier<String> resourceName, PdfFontMetrics metrics, boolean embedded, Function<String, byte[]> encode, Predicate<String> canEncode) {
        this(resourceName, metrics, embedded, encode, canEncode, false, false, null, null, false);
    }

    /** The same font drawn and measured without kerning; itself when it does not kern. */
    PdfFontHandle withoutKerning() {
        TextShaper plain = shaper != null ? shaper.withoutKerning() : null;
        if (shaper == null || plain == shaper) {
            return this;
        }
        if (withoutKerning == null) {
            withoutKerning = new PdfFontHandle(this::resourceName, metrics, embedded, encode, canEncode, syntheticBold, syntheticItalic, plain, recordShaped,
                    requireGlyphs);
        }
        return withoutKerning;
    }

    String resourceName() {
        if (resourceName == null) {
            resourceName = resourceNameFactory.get();
        }
        return resourceName;
    }

    @Override
    public PdfFontMetrics metrics() {
        return metrics;
    }

    /** True for embedded fonts (glyph IDs), false for WinAnsi default fonts. */
    @Override
    public boolean isEmbedded() {
        return embedded;
    }

    /** Bold is produced synthetically (render mode 2) because no variant file is present. */
    boolean syntheticBold() {
        return syntheticBold;
    }

    /** Italic is produced synthetically (slanting) because no variant file is present. */
    boolean syntheticItalic() {
        return syntheticItalic;
    }

    byte[] encode(String text) {
        String visible = visible(text);
        if (requireGlyphs && !canEncode.test(visible)) {
            throw new UnsupportedFeatureException(MISSING_GLYPH_MESSAGE);
        }
        return encode.apply(visible);
    }

    boolean canEncode(String text) {
        return canEncode.test(visible(text));
    }

    /** Characters that show nothing: a font without a glyph for them would draw its replacement box. */
    private static boolean isInvisible(int c) {
        return c < 0x20 || (c >= 0x7F && c <= 0x9F) || c == 0xAD || c == 0x34F || c == 0x61C || c == 0x180E
                || (c >= 0x200B && c <= 0x200F) || (c >= 0x2028 && c <= 0x202E) || (c >= 0x2060 && c <= 0x206F)
                || (c >= 0xFE00 && c <= 0xFE0F) || c == 0xFEFF || (c >= 0xE0000 && c <= 0xE0FFF);
    }

    private boolean isDropped(int codePoint) {
        return isInvisible(codePoint) && !canEncode.test(new String(Character.toChars(codePoint)));
    }

    /** The text without invisible characters the font cannot draw; a font's own glyphs (joiners) stay. */
    private String visible(String text) {
        int[] codePoints = TextShaper.codePoints(text);
        boolean dropped = false;
        for (int codePoint : codePoints) {
            if (isDropped(codePoint)) {
                dropped = true;
                break;
            }
        }
        if (!dropped) {
            return text;
        }
        StringBuilder builder = new StringBuilder(text.length());
        for (int codePoint : codePoints) {
            if (!isDropped(codePoint)) {
                builder.appendCodePoint(codePoint);
            }
        }
        return builder.toString();
    }

    /** True if the font can shape text (phase P). */
    boolean hasShaping() {
        return shaper != null;
    }

    /** Shapes text into a glyph sequence in visual order (UAX #9); levels per code point of the text, or null. */
    List<ShapedGlyph> shape(String text, byte[] levels) {
        if (shaper == null) {
            return null;
        }
        if (levels == null) {
            return shaper.shape(visible(text), null);
        }
        int[] codePoints = TextShaper.codePoints(text);
        byte[] kept = new byte[Math.min(codePoints.length, levels.length)];
        int count = 0;
        for (int index = 0; index < kept.length; index++) {
            if (!isDropped(codePoints[index])) {
                kept[count++] = levels[index];
            }
        }
        return shaper.shape(visible(text), java.util.Arrays.copyOf(kept, count));
    }

    /** Records shaped glyphs that are written into a content stream (subset, ToUnicode). */
    void recordShaped(String text, List<ShapedGlyph> glyphs) {
        if (requireGlyphs && glyphs.stream().anyMatch(glyph -> glyph.glyphId() == 0)) {
            throw new UnsupportedFeatureException(MISSING_GLYPH_MESSAGE);
        }
        if (recordShaped != null) {
            recordShaped.accept(visible(text), glyphs);
        }
    }

    /** Measures a text in points; with a shaper, ligatures and kerning count so that wrap and output agree. */
    @Override
    public double measure(String text, double fontSize) {
        String visible = visible(text);
        if (shaper == null) {
            return PdfTextMeasurer.measure(metrics, visible, fontSize);
        }
        List<ShapedGlyph> glyphs = shaper.shape(visible, null);
        return glyphs == null ? PdfTextMeasurer.measure(metrics, visible, fontSize) : shaper.measure(glyphs) * fontSize / 1000.0;
    }
}
