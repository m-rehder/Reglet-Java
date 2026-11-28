package com.maganati.reglet.pdf;

import com.maganati.reglet.fonts.internal.TrueTypeFont;
import com.maganati.reglet.internal.BidiAlgorithm;
import com.maganati.reglet.internal.BidiData;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Shapes text for embedded TrueType fonts (phase P): splits the text per UAX #9 into runs, applies GSUB ligatures and
 * Arabic contextual forms as well as GPOS kerning and returns a glyph sequence in visual order. The shaper replaces the
 * pure {@code cmap} mapping only if the font has matching layout features or the text must be reordered.
 */
final class TextShaper {
    private final TrueTypeFont font;
    private final OpenTypeLayout layout;
    private final double scale;
    private final boolean kerning;
    private final boolean ligatures;

    private record Run(int start, int end, int level) {}

    TextShaper(TrueTypeFont font, OpenTypeLayout layout) {
        this(font, layout, true, true);
    }

    /** Without kerning no GPOS kerning, without ligatures no standard ligatures (the required Arabic forms stay). */
    TextShaper(TrueTypeFont font, OpenTypeLayout layout, boolean kerning, boolean ligatures) {
        this.font = Objects.requireNonNull(font, "font");
        this.layout = layout;
        this.scale = 1000.0 / font.unitsPerEm();
        this.kerning = kerning;
        this.ligatures = ligatures;
    }

    /** The same shaper without kerning; itself when it does not kern. */
    TextShaper withoutKerning() {
        return kerning ? new TextShaper(font, layout, false, ligatures) : this;
    }

    /** Script of a text (Arabic, Hebrew or Latin). */
    static int detectScript(int[] codePoints, int start, int end) {
        for (int index = start; index < end; index++) {
            int codePoint = codePoints[index];
            if (ArabicJoining.isArabicScript(codePoint)) {
                return OpenTypeLayout.SCRIPT_ARABIC;
            }
            if ((codePoint >= 0x0590 && codePoint <= 0x05FF) || (codePoint >= 0xFB1D && codePoint <= 0xFB4F)) {
                return OpenTypeLayout.SCRIPT_HEBREW;
            }
        }
        return OpenTypeLayout.SCRIPT_LATIN;
    }

    /** The code points of a text, an unpaired surrogate as U+FFFD (C# {@code EnumerateRunes}). */
    static int[] codePoints(String text) {
        int[] result = new int[text.length()];
        int count = 0;
        for (int index = 0; index < text.length();) {
            int codePoint = text.codePointAt(index);
            index += Character.charCount(codePoint);
            result[count++] = codePoint <= 0xFFFF && Character.isSurrogate((char) codePoint) ? 0xFFFD : codePoint;
        }
        return java.util.Arrays.copyOf(result, count);
    }

    List<ShapedGlyph> shape(String text) {
        return shape(text, null);
    }

    /**
     * Shapes a text and arranges it according to UAX #9. {@code levels} are the embedding levels of its code points from
     * the surrounding line; without them the text is resolved on its own. Null when nothing needs shaping.
     */
    List<ShapedGlyph> shape(String text, byte[] levels) {
        Objects.requireNonNull(text, "text");
        if (text.isEmpty()) {
            return null;
        }
        int[] codePoints = codePoints(text);
        return levels != null && levels.length == codePoints.length
                ? shape(codePoints, levels.clone(), false)
                : shape(codePoints, BidiAlgorithm.paragraphLevel(codePoints));
    }

    /** Shapes code points with the given paragraph direction (0 = LTR, 1 = RTL). */
    List<ShapedGlyph> shape(int[] codePoints, int baseLevel) {
        return shape(codePoints, BidiAlgorithm.resolve(codePoints, baseLevel).levels(), (baseLevel & 1) == 1);
    }

    private List<ShapedGlyph> shape(int[] codePoints, byte[] levels, boolean rightToLeftBase) {
        List<Run> runs = buildRuns(levels);
        boolean hasWork = rightToLeftBase;
        for (Run run : runs) {
            hasWork |= (run.level() & 1) == 1 || hasFeatures(detectScript(codePoints, run.start(), run.end() + 1));
        }
        if (!hasWork) {
            return null;
        }

        List<List<ShapedGlyph>> shaped = new ArrayList<>(runs.size());
        for (Run run : runs) {
            int[] slice = java.util.Arrays.copyOfRange(codePoints, run.start(), run.end() + 1);
            shaped.add(shapeRun(slice, detectScript(slice, 0, slice.length), (run.level() & 1) == 1, run.start()));
        }

        byte[] runLevels = new byte[runs.size()];
        for (int i = 0; i < runs.size(); i++) {
            runLevels[i] = (byte) runs.get(i).level();
        }
        List<ShapedGlyph> result = new ArrayList<>();
        for (int runIndex : BidiAlgorithm.reorderVisual(runLevels)) {
            result.addAll(shaped.get(runIndex));
        }
        return result;
    }

    /** Total width of a shaped sequence in 1000ths of an em. */
    double measure(List<ShapedGlyph> glyphs) {
        Objects.requireNonNull(glyphs, "glyphs");
        double width = 0.0;
        for (ShapedGlyph glyph : glyphs) {
            width += glyph.advance() + glyph.kern();
        }
        return width;
    }

    private static List<Run> buildRuns(byte[] levels) {
        List<Run> runs = new ArrayList<>();
        int start = 0;
        for (int i = 1; i <= levels.length; i++) {
            if (i == levels.length || levels[i] != levels[start]) {
                runs.add(new Run(start, i - 1, levels[start]));
                start = i;
            }
        }
        return runs;
    }

    private boolean hasFeatures(int script) {
        if (layout == null) {
            return false;
        }
        if (kerning && !layout.featureLookups(true, script, OpenTypeLayout.FEATURE_KERN).isEmpty()) {
            return true;
        }
        if (ligatures && !layout.featureLookups(false, script, OpenTypeLayout.FEATURE_LIGA).isEmpty()) {
            return true;
        }
        if (script != OpenTypeLayout.SCRIPT_ARABIC) {
            return false;
        }
        for (int feature : new int[] {OpenTypeLayout.FEATURE_ISOL, OpenTypeLayout.FEATURE_INIT, OpenTypeLayout.FEATURE_MEDI, OpenTypeLayout.FEATURE_FINA,
            OpenTypeLayout.FEATURE_RLIG}) {
            if (!layout.featureLookups(false, script, feature).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private List<ShapedGlyph> shapeRun(int[] codePoints, int script, boolean rightToLeft, int runStart) {
        List<Integer> glyphs = new ArrayList<>(codePoints.length);
        // The source code point of every glyph (index into the whole text); a ligature keeps the index of its first
        // component.
        List<Integer> sources = new ArrayList<>(codePoints.length);
        for (int index = 0; index < codePoints.length; index++) {
            // L4: right to left a mirrored character ("(", "<", "«") takes its mirror glyph.
            int codePoint = codePoints[index];
            int glyph = rightToLeft && BidiData.hasMirror(codePoint) ? font.glyphId(BidiData.mirror(codePoint)) : 0;
            glyphs.add(glyph != 0 ? glyph : font.glyphId(codePoint));
            sources.add(runStart + index);
        }

        Map<ArabicJoining.ContextForm, List<Integer>> formLookups = script == OpenTypeLayout.SCRIPT_ARABIC && layout != null ? resolveFormLookups() : null;
        if (formLookups != null && !formLookups.isEmpty()) {
            applyForms(codePoints, glyphs, formLookups);
        }

        if (layout != null) {
            for (int lookup : resolveLigatureLookups(script)) {
                applyLigature(glyphs, sources, lookup);
            }
        }

        double[] kern = computeKerning(glyphs, kerning && layout != null ? layout.featureLookups(true, script, OpenTypeLayout.FEATURE_KERN) : List.of());
        return buildResult(glyphs, sources, kern, rightToLeft);
    }

    private Map<ArabicJoining.ContextForm, List<Integer>> resolveFormLookups() {
        Map<ArabicJoining.ContextForm, Integer> features = new EnumMap<>(ArabicJoining.ContextForm.class);
        features.put(ArabicJoining.ContextForm.ISOLATED, OpenTypeLayout.FEATURE_ISOL);
        features.put(ArabicJoining.ContextForm.INITIAL, OpenTypeLayout.FEATURE_INIT);
        features.put(ArabicJoining.ContextForm.MEDIAL, OpenTypeLayout.FEATURE_MEDI);
        features.put(ArabicJoining.ContextForm.FINAL, OpenTypeLayout.FEATURE_FINA);
        Map<ArabicJoining.ContextForm, List<Integer>> result = new EnumMap<>(ArabicJoining.ContextForm.class);
        features.forEach((form, feature) -> {
            List<Integer> lookups = layout.featureLookups(false, OpenTypeLayout.SCRIPT_ARABIC, feature);
            if (!lookups.isEmpty()) {
                result.put(form, lookups);
            }
        });
        return result;
    }

    private List<Integer> resolveLigatureLookups(int script) {
        List<Integer> result = new ArrayList<>();
        if (script == OpenTypeLayout.SCRIPT_ARABIC) {
            result.addAll(layout.featureLookups(false, script, OpenTypeLayout.FEATURE_RLIG));
        }
        if (ligatures) {
            result.addAll(layout.featureLookups(false, script, OpenTypeLayout.FEATURE_LIGA));
        }
        return result;
    }

    private void applyForms(int[] codePoints, List<Integer> glyphs, Map<ArabicJoining.ContextForm, List<Integer>> formLookups) {
        ArabicJoining.ContextForm[] forms = ArabicJoining.resolveForms(codePoints);
        for (int i = 0; i < glyphs.size(); i++) {
            List<Integer> lookups = forms[i] == ArabicJoining.ContextForm.NONE ? null : formLookups.get(forms[i]);
            if (lookups == null) {
                continue;
            }
            for (int lookup : lookups) {
                Integer substitute = layout.singleSubstitute(lookup, glyphs.get(i));
                if (substitute != null) {
                    glyphs.set(i, substitute);
                }
            }
        }
    }

    private void applyLigature(List<Integer> glyphs, List<Integer> sources, int lookup) {
        int index = 0;
        while (index < glyphs.size()) {
            int[] ligature = layout.ligature(glyphs, index, lookup);
            if (ligature != null && ligature[1] >= 2) {
                glyphs.set(index, ligature[0]);
                glyphs.subList(index + 1, index + ligature[1]).clear();
                sources.subList(index + 1, index + ligature[1]).clear();
            }
            index++;
        }
    }

    private double[] computeKerning(List<Integer> glyphs, List<Integer> kernLookups) {
        double[] kern = new double[glyphs.size()];
        if (kernLookups.isEmpty()) {
            return kern;
        }
        for (int i = 0; i + 1 < glyphs.size(); i++) {
            for (int lookup : kernLookups) {
                OpenTypeLayout.Adjustment adjustment = layout.kern(lookup, glyphs.get(i), glyphs.get(i + 1));
                if (adjustment != null) {
                    kern[i] += adjustment.x();
                }
            }
        }
        return kern;
    }

    private List<ShapedGlyph> buildResult(List<Integer> glyphs, List<Integer> sources, double[] kern, boolean rightToLeft) {
        List<ShapedGlyph> result = new ArrayList<>(glyphs.size());
        for (int i = 0; i < glyphs.size(); i++) {
            double advance = font.advanceWidth(glyphs.get(i)) * scale;
            // kern[i] spaces the pair (i, i+1). Right to left, glyph i is followed visually by glyph i-1, so after
            // reversal glyph i must carry the value of the pair (i-1, i).
            int pair = rightToLeft ? i - 1 : i;
            double kernAfter = pair >= 0 && pair < kern.length ? kern[pair] * scale : 0;
            result.add(new ShapedGlyph(glyphs.get(i), advance, kernAfter, 0, 0, sources.get(i)));
        }
        if (rightToLeft) {
            Collections.reverse(result);
        }
        return result;
    }
}
