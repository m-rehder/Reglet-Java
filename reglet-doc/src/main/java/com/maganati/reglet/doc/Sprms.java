package com.maganati.reglet.doc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Walks a grpprl: each sprm with the position and length of its operand (MS-DOC 2.2.5). */
final class Sprms {
    record Sprm(int code, int at, int length) {}

    private Sprms() {}

    static List<Sprm> read(byte[] grpprl) {
        List<Sprm> sprms = new ArrayList<>();
        int at = 0;
        while (at + 2 <= grpprl.length) {
            int sprm = DocFile.u16(grpprl, at);
            at += 2;
            int length;
            switch (sprm >> 13) {
                case 0, 1 -> length = 1;
                case 2, 4, 5 -> length = 2;
                case 3 -> length = 4;
                case 7 -> length = 3;
                default -> {
                    if (at >= grpprl.length) {
                        return sprms;
                    }
                    int size = grpprl[at] & 0xFF;
                    if (sprm == 0xD608 || sprm == 0xD606) {
                        // sprmTDefTable: a two-byte count of the bytes after it, plus one.
                        if (at + 2 > grpprl.length) {
                            return sprms;
                        }
                        length = 2 + Math.max(DocFile.u16(grpprl, at) - 1, 0);
                    } else if (sprm == 0xC615 && size == 255 && at + 1 < grpprl.length) {
                        // sprmPChgTabs too long for its count byte: the deleted and the added tabs give its size.
                        int deleted = grpprl[at + 1] & 0xFF;
                        int added = at + 2 + deleted * 4 < grpprl.length ? grpprl[at + 2 + deleted * 4] & 0xFF : 0;
                        length = 3 + deleted * 4 + added * 3;
                    } else {
                        length = 1 + size;
                    }
                }
            }
            if (at + length > grpprl.length) {
                return sprms;
            }
            sprms.add(new Sprm(sprm, at, length));
            at += length;
        }
        return sprms;
    }

    /** The operand of a variable sprm without its count byte. */
    static byte[] variable(byte[] grpprl, Sprm sprm) {
        return Arrays.copyOfRange(grpprl, sprm.at() + 1, sprm.at() + Math.max(sprm.length(), 1));
    }

    static int signed(byte[] grpprl, int offset) {
        return (short) DocFile.u16(grpprl, offset);
    }
}
