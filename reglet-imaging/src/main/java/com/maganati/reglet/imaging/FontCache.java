package com.maganati.reglet.imaging;

import com.maganati.reglet.FontException;
import com.maganati.reglet.fonts.FontCollection;
import com.maganati.reglet.fonts.FontFace;
import com.maganati.reglet.pdf.internal.PdfStreamValue;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Function;

/** The font programs of one page, each read once however many fonts share it, and the installed fonts. */
final class FontCache {
    final FontCollection fonts;
    private final Function<PdfStreamValue, byte[]> decode;
    private final Map<PdfStreamValue, FontProgram> programs = new IdentityHashMap<>();
    private final Map<FontFace, TrueTypeProgram> standIns = new IdentityHashMap<>();

    FontCache(FontCollection fonts, Function<PdfStreamValue, byte[]> decode) {
        this.fonts = fonts;
        this.decode = decode;
    }

    byte[] decode(PdfStreamValue stream) {
        return decode.apply(stream);
    }

    /** An embedded program, null when it cannot be read. */
    FontProgram program(PdfStreamValue stream, int length1) {
        if (!programs.containsKey(stream)) {
            programs.put(stream, FontProgram.open(decode(stream), length1));
        }

        return programs.get(stream);
    }

    /** An installed font's program, null when it cannot be read or is gone: the next font of its class stands in. */
    TrueTypeProgram standIn(FontFace face) {
        if (!standIns.containsKey(face)) {
            TrueTypeProgram found = null;
            try {
                found = TrueTypeProgram.load(face.data()) instanceof TrueTypeProgram program ? program : null;
            } catch (FontException exception) {
                // An installed font removed since the fonts were listed.
            }

            standIns.put(face, found);
        }

        return standIns.get(face);
    }
}
