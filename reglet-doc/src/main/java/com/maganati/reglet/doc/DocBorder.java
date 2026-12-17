package com.maganati.reglet.doc;

/** A border (BRC or BRC80): its line, width in eighths of a point and colour (null: automatic). */
record DocBorder(int type, int eighths, Integer color) {
    static boolean isVisible(DocBorder border) {
        return border != null && border.type != 0 && border.type != 255 && border.eighths != 255;
    }

    /** A BRC80 (4 bytes): width, type, colour index, flags. */
    static DocBorder from80(byte[] data, int at) {
        return data.length - at < 4 || DocFile.i32(data, at) == -1 ? null : new DocBorder(data[at + 1] & 0xFF, data[at] & 0xFF, DocColors.fromIco(data[at + 2] & 0xFF));
    }

    /** A BRC (8 bytes): colour, width, type, flags. */
    static DocBorder from(byte[] data, int at) {
        return data.length - at < 8 || DocFile.u16(data, at + 4) == 0xFFFF ? null : new DocBorder(data[at + 5] & 0xFF, data[at + 4] & 0xFF, DocColors.fromColorRef(data, at));
    }
}
