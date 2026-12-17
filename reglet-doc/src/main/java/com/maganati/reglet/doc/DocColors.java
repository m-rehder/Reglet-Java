package com.maganati.reglet.doc;

/** Word's colours: the 16 indexed ones and COLORREFs, as 0xRRGGBB (null: automatic). */
final class DocColors {
    private static final int[] INDEXED = {
        0x000000, 0x0000FF, 0x00FFFF, 0x00FF00, 0xFF00FF, 0xFF0000, 0xFFFF00, 0xFFFFFF,
        0x000080, 0x008080, 0x008000, 0x800080, 0x800000, 0x808000, 0x808080, 0xC0C0C0,
    };

    private DocColors() {}

    static Integer fromIco(int ico) {
        return ico >= 1 && ico <= 16 ? (Integer) INDEXED[ico - 1] : null;
    }

    /** A COLORREF: red, green, blue and 0xFF for automatic. */
    static Integer fromColorRef(byte[] data, int at) {
        return data.length - at < 4 || data[at + 3] == (byte) 0xFF ? null : (Integer) ((data[at] & 0xFF) << 16 | (data[at + 1] & 0xFF) << 8 | data[at + 2] & 0xFF);
    }

    /** The background colour of a SHD (10 bytes: foreground, background, pattern); null when clear. */
    static Integer fromShd(byte[] data, int at) {
        if (data.length - at < 10) {
            return null;
        }
        int pattern = DocFile.u16(data, at + 8);
        if (pattern == 1) {
            return orBlack(fromColorRef(data, at));
        }
        return pattern == 0xFFFF ? null : fromColorRef(data, at + 4);
    }

    /** The background colour of a SHD80 (2 bytes: foreground and background index, pattern). */
    static Integer fromShd80(int shd) {
        return shd >> 10 == 1 ? orBlack(fromIco(shd & 0x1F)) : fromIco(shd >> 5 & 0x1F);
    }

    private static Integer orBlack(Integer color) {
        return color != null ? color : (Integer) 0;
    }
}
