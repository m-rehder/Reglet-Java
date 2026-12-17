package com.maganati.reglet.doc;

import java.util.function.IntFunction;

/** Character properties (CHP), as far as the reader writes them. */
final class Chp implements Cloneable {
    boolean bold;
    boolean italic;
    boolean strike;
    boolean doubleStrike;
    boolean outline;
    boolean shadow;
    boolean smallCaps;
    boolean caps;
    boolean hidden;
    boolean emboss;
    boolean imprint;
    boolean special;
    boolean fieldData;
    boolean inserted;
    boolean deleted;
    int underline;
    int halfPoints = 20;
    int position;
    int superscript;
    int spacing;
    int scale = 100;
    int font;
    int highlight;
    int pictureFc = -1;
    int insertAuthor;
    int deleteAuthor;
    int insertDate;
    int deleteDate;
    Integer color;
    Integer background;

    /** The font of a symbol (Insert &gt; Symbol) and its character; no symbol when the font is negative. */
    int symbolFont = -1;
    char symbol;

    Chp copy() {
        try {
            return (Chp) clone();
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }

    private static boolean toggle(int operand, boolean value) {
        return switch (operand) {
            case 0 -> false;
            case 0x80 -> value;
            case 0x81 -> !value;
            default -> true;
        };
    }

    /** Applies the character sprms of a grpprl; toggles take their "as the style" values from {@code style}. */
    void apply(byte[] grpprl, Chp style, IntFunction<Chp> characterStyle) {
        Chp reference = style;
        for (Sprms.Sprm sprm : Sprms.read(grpprl)) {
            if ((sprm.code() >> 10 & 7) != 2) {
                continue;
            }
            int at = sprm.at();
            int operand = grpprl[at] & 0xFF;
            switch (sprm.code()) {
                case 0x0835 -> bold = toggle(operand, reference.bold);
                case 0x0836 -> italic = toggle(operand, reference.italic);
                case 0x0837 -> strike = toggle(operand, reference.strike);
                case 0x2A53 -> doubleStrike = operand != 0;
                case 0x0838 -> outline = toggle(operand, reference.outline);
                case 0x0839 -> shadow = toggle(operand, reference.shadow);
                case 0x083A -> smallCaps = toggle(operand, reference.smallCaps);
                case 0x083B -> caps = toggle(operand, reference.caps);
                case 0x083C -> hidden = toggle(operand, reference.hidden);
                case 0x0858 -> emboss = toggle(operand, reference.emboss);
                case 0x0854 -> imprint = toggle(operand, reference.imprint);
                case 0x2A3E -> underline = operand;
                case 0x4A43 -> halfPoints = Math.clamp(Sprms.signed(grpprl, at), 2, 3276);
                case 0x4845 -> position = Sprms.signed(grpprl, at);
                case 0x2A48 -> superscript = operand;
                case 0x8840 -> spacing = Sprms.signed(grpprl, at);
                case 0x4852 -> scale = Math.clamp(Sprms.signed(grpprl, at), 1, 600);
                case 0x2A42 -> color = DocColors.fromIco(operand);
                case 0x6870 -> color = DocColors.fromColorRef(grpprl, at);
                case 0x2A0C -> highlight = operand;
                case 0x4866 -> background = DocColors.fromShd80(DocFile.u16(grpprl, at));
                case 0xCA71 -> background = DocColors.fromShd(Sprms.variable(grpprl, sprm), 0);
                case 0x4A4F -> font = DocFile.u16(grpprl, at);
                case 0x0855 -> special = operand != 0;
                case 0x0806 -> fieldData = operand != 0;
                case 0x6A03 -> pictureFc = DocFile.i32(grpprl, at);
                case 0x6A09 -> {
                    symbolFont = DocFile.u16(grpprl, at);
                    symbol = (char) DocFile.u16(grpprl, at + 2);
                }
                case 0x0801 -> inserted = operand != 0;
                case 0x4804 -> insertAuthor = DocFile.u16(grpprl, at);
                case 0x6805 -> insertDate = DocFile.i32(grpprl, at);
                case 0x0800 -> deleted = operand != 0;
                case 0x4863 -> deleteAuthor = DocFile.u16(grpprl, at);
                case 0x6864 -> deleteDate = DocFile.i32(grpprl, at);
                case 0x4A30 -> {
                    // A character style: its properties under the direct ones that follow.
                    Chp applied = characterStyle.apply(DocFile.u16(grpprl, at));
                    if (applied != null) {
                        copyFormatting(applied);
                        reference = applied;
                    }
                }
                case 0x2A33 -> copyFormatting(reference);
                default -> { }
            }
        }
    }

    /** Takes over the formatting of another CHP, not the special marks of a run. */
    private void copyFormatting(Chp other) {
        bold = other.bold;
        italic = other.italic;
        strike = other.strike;
        doubleStrike = other.doubleStrike;
        outline = other.outline;
        shadow = other.shadow;
        smallCaps = other.smallCaps;
        caps = other.caps;
        hidden = other.hidden;
        emboss = other.emboss;
        imprint = other.imprint;
        underline = other.underline;
        halfPoints = other.halfPoints;
        position = other.position;
        superscript = other.superscript;
        spacing = other.spacing;
        scale = other.scale;
        font = other.font;
        highlight = other.highlight;
        color = other.color;
        background = other.background;
    }
}
