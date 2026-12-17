package com.maganati.reglet.doc;

/** Section properties (SEP). */
final class Sep {
    int breakKind = 2;
    int width = 12240;
    int height = 15840;
    int left = 1800;
    int right = 1800;
    int top = 1440;
    int bottom = 1440;
    int header = 720;
    int footer = 720;
    int columns = 1;
    int columnSpace = 720;
    int pageStart = 1;
    int lineModulus;
    int lineDistance;
    int lineStart = 1;
    int lineRestart;
    boolean landscape;
    boolean titlePage;
    boolean restartPages;

    void apply(byte[] grpprl) {
        for (Sprms.Sprm sprm : Sprms.read(grpprl)) {
            int at = sprm.at();
            int operand = grpprl[at] & 0xFF;
            switch (sprm.code()) {
                case 0x3009 -> breakKind = operand;
                case 0xB01F -> width = DocFile.u16(grpprl, at);
                case 0xB020 -> height = DocFile.u16(grpprl, at);
                case 0xB021 -> left = DocFile.u16(grpprl, at);
                case 0xB022 -> right = DocFile.u16(grpprl, at);
                case 0x9023 -> top = Math.abs(Sprms.signed(grpprl, at));
                case 0x9024 -> bottom = Math.abs(Sprms.signed(grpprl, at));
                case 0xB017 -> header = DocFile.u16(grpprl, at);
                case 0xB018 -> footer = DocFile.u16(grpprl, at);
                case 0x301D -> landscape = operand == 2;
                case 0x500B -> columns = Math.min(DocFile.u16(grpprl, at) + 1, 45);
                case 0x900C -> columnSpace = DocFile.u16(grpprl, at);
                case 0x300A -> titlePage = operand != 0;
                case 0x3011 -> restartPages = operand != 0;
                case 0x501C -> pageStart = DocFile.u16(grpprl, at);
                case 0x7044 -> pageStart = DocFile.i32(grpprl, at);
                case 0x5015 -> lineModulus = DocFile.u16(grpprl, at);
                case 0x9016 -> lineDistance = Sprms.signed(grpprl, at);
                case 0x501B -> lineStart = DocFile.u16(grpprl, at) + 1;
                case 0x3013 -> lineRestart = operand;
                default -> { }
            }
        }
    }
}
