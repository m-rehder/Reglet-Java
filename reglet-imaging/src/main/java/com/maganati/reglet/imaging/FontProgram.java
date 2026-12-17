package com.maganati.reglet.imaging;

import com.maganati.reglet.internal.Affine;
import java.util.HashMap;
import java.util.Map;

/**
 * An embedded font program as far as the rasterizer draws it: glyph outlines by glyph index, and the ways a PDF font
 * finds a glyph (by name, by built-in code, by CID). Outlines are in glyph units; {@code Matrix} maps them to text
 * space (1 unit = the font size).
 */
abstract class FontProgram {
    /** The most glyphs a font program may hold; the formats count them in 16 bits. */
    static final int MAX_GLYPHS = 65_536;

    /** The points one glyph outline may have, composites and accents included. */
    static final int MAX_GLYPH_POINTS = 65_536;

    /** The most composite components one TrueType glyph may place, nested ones included. */
    static final int MAX_COMPONENTS = 1024;

    private final Map<Integer, RasterPath> outlines = new HashMap<>();

    /** The operators, points and components read so far: the page's work counts them. */
    long effort;

    Affine matrix = new Affine(0.001, 0, 0, 0.001, 0, 0);

    abstract int glyphCount();

    /** The outline of a glyph, read once; null when the glyph is missing or damaged. */
    RasterPath outline(int glyph) {
        if (glyph < 0 || glyph >= glyphCount()) {
            return null;
        }

        if (!outlines.containsKey(glyph)) {
            RasterPath outline = null;
            try {
                outline = read(glyph);
            } catch (RuntimeException exception) {
                // Damaged: the glyph is left out.
            }

            outlines.put(glyph, outline);
        }

        return outlines.get(glyph);
    }

    abstract RasterPath read(int glyph);

    Integer glyphOfName(String name) {
        return null;
    }

    /** The glyph the font's own encoding gives a code (Type 1 and CFF fonts have one). */
    Integer glyphOfCode(int code) {
        return null;
    }

    /** The glyph of a CID in a CID-keyed CFF font; other fonts take the CID as the glyph. */
    int glyphOfCid(int cid) {
        return cid;
    }

    /** The matrix of one glyph (a CID-keyed CFF font may give each font dict its own). */
    Affine matrixOf(int glyph) {
        return matrix;
    }

    /** Loads an sfnt (TrueType or OpenType), a bare CFF or a Type 1 program by its first bytes. */
    static FontProgram open(byte[] data, int length1) {
        if (data.length < 4) {
            return null;
        }

        try {
            var tag = Bytes.u32(data, 0);
            if ((tag == 0x00010000 || tag == 0x74727565 || tag == 0x4F54544F || tag == 0x74746366)) {
                return TrueTypeProgram.load(data);
            }

            if ((data[0] & 0xFF) == 1 && (data[1] & 0xFF) == 0) {
                return CffProgram.load(data, 0, data.length);
            }

            if ((data[0] & 0xFF) == 0x80 || (data[0] & 0xFF) == '%') {
                return Type1Program.load(data, length1);
            }
        } catch (RuntimeException exception) {
            // Not a font the rasterizer can read.
        }

        return null;
    }
}
