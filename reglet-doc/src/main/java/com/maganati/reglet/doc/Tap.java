package com.maganati.reglet.doc;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * A table row's properties (TAP), read from the grpprl of the row's end mark: the cell edges, merges, alignment,
 * borders and shading, and the row's header flag and height. {@link #writeRtf} gives them as a Word RTF row definition.
 */
final class Tap {
    private static final int MAX_CELLS = 63;
    private static final String[] SIDES = {"\\clbrdrt", "\\clbrdrl", "\\clbrdrb", "\\clbrdrr"};

    private static final class Cell {
        int horizontalMerge;
        int verticalMerge;
        int verticalAlignment;
        Integer background;
        final DocBorder[] borders = new DocBorder[4];
    }

    private final List<Cell> cells = new ArrayList<>();
    private final DocBorder[] table = new DocBorder[6];
    private int[] edges = new int[0];
    private int gap;
    private int left;
    private int height;
    private int alignment;
    private boolean header;
    private boolean cantSplit;

    Tap(byte[] grpprl) {
        for (Sprms.Sprm sprm : Sprms.read(grpprl)) {
            apply(grpprl, sprm);
        }
    }

    private void apply(byte[] grpprl, Sprms.Sprm sprm) {
        int at = sprm.at();
        switch (sprm.code()) {
            case 0xD608 -> defineCells(grpprl, at + 2, sprm.length() - 2);
            case 0x3404 -> header = grpprl[at] != 0;
            case 0x3403, 0x3466 -> cantSplit = grpprl[at] != 0;
            case 0x9407 -> height = Sprms.signed(grpprl, at);
            case 0x5400, 0x548A -> alignment = DocFile.u16(grpprl, at);
            case 0x9601 -> left = Sprms.signed(grpprl, at);
            case 0x9602 -> gap = Sprms.signed(grpprl, at);
            case 0xD613 -> {
                byte[] borders = Sprms.variable(grpprl, sprm);
                for (int side = 0; side < 6 && (side + 1) * 8 <= borders.length; side++) {
                    table[side] = DocBorder.from(borders, side * 8);
                }
            }
            case 0xD605 -> {
                byte[] borders = Sprms.variable(grpprl, sprm);
                for (int side = 0; side < 6 && (side + 1) * 4 <= borders.length; side++) {
                    table[side] = table[side] != null ? table[side] : DocBorder.from80(borders, side * 4);
                }
            }
            case 0xD612, 0xD670 -> shade(Sprms.variable(grpprl, sprm), 0, 10);
            case 0xD616, 0xD671 -> shade(Sprms.variable(grpprl, sprm), 22, 10);
            case 0xD60C, 0xD672 -> shade(Sprms.variable(grpprl, sprm), 44, 10);
            case 0xD609 -> shade(Sprms.variable(grpprl, sprm), 0, 2);
            case 0xD62B -> {
                byte[] merge = Sprms.variable(grpprl, sprm);
                if (merge.length >= 2 && (merge[0] & 0xFF) < cells.size()) {
                    cells.get(merge[0] & 0xFF).verticalMerge = merge[1] & 0xFF;
                }
            }
            case 0xD62F, 0xD620 -> setBorders(Sprms.variable(grpprl, sprm), sprm.code() == 0xD62F);
            case 0x5624 -> {
                int first = grpprl[at] & 0xFF;
                for (int cell = first; cell < (grpprl[at + 1] & 0xFF) && cell < cells.size(); cell++) {
                    cells.get(cell).horizontalMerge = cell == first ? 1 : 2;
                }
            }
            default -> { }
        }
    }

    /** sprmTDefTable: the cell count, the edges and a TC80 per cell (flags, width, four BRC80). */
    private void defineCells(byte[] data, int from, int length) {
        if (length < 1) {
            return;
        }
        int count = Math.min(data[from] & 0xFF, MAX_CELLS);
        if (length < 1 + (count + 1) * 2) {
            return;
        }
        edges = new int[count + 1];
        for (int index = 0; index <= count; index++) {
            edges[index] = Sprms.signed(data, from + 1 + index * 2);
        }
        cells.clear();
        int at = 1 + (count + 1) * 2;
        for (int index = 0; index < count; index++, at += 20) {
            Cell cell = new Cell();
            if (at + 20 <= length) {
                int flags = DocFile.u16(data, from + at);
                cell.horizontalMerge = flags & 0x03;
                cell.verticalMerge = flags >> 5 & 0x03;
                cell.verticalAlignment = flags >> 7 & 0x03;
                for (int side = 0; side < 4; side++) {
                    cell.borders[side] = DocBorder.from80(data, from + at + 4 + side * 4);
                }
            }
            cells.add(cell);
        }
    }

    private void shade(byte[] operand, int first, int size) {
        for (int index = 0; (index + 1) * size <= operand.length && first + index < cells.size(); index++) {
            cells.get(first + index).background = size == 10 ? DocColors.fromShd(operand, index * size) : DocColors.fromShd80(DocFile.u16(operand, index * size));
        }
    }

    /** sprmTSetBrc(80): a border for some sides of a range of cells. */
    private void setBorders(byte[] operand, boolean wide) {
        if (operand.length < (wide ? 11 : 7)) {
            return;
        }
        DocBorder border = wide ? DocBorder.from(operand, 3) : DocBorder.from80(operand, 3);
        for (int cell = operand[0] & 0xFF; cell < (operand[1] & 0xFF) && cell < cells.size(); cell++) {
            for (int side = 0; side < 4; side++) {
                if ((operand[2] & 1 << side) != 0) {
                    cells.get(cell).borders[side] = border;
                }
            }
        }
    }

    /** The row definition in Word's RTF: \trowd and its properties, then each cell's and its right edge. */
    String writeRtf(boolean firstRow, boolean lastRow, ToIntFunction<Integer> color) {
        StringBuilder rtf = new StringBuilder("\\trowd\\trgaph").append(gap).append("\\trleft").append(edges.length > 0 ? edges[0] : left);
        if (header) {
            rtf.append("\\trhdr");
        }
        if (cantSplit) {
            rtf.append("\\trkeep");
        }
        if (height != 0) {
            rtf.append("\\trrh").append(height);
        }
        rtf.append(alignment == 1 ? "\\trqc" : alignment == 2 ? "\\trqr" : "");
        for (int index = 0; index < cells.size(); index++) {
            Cell cell = cells.get(index);
            rtf.append(switch (cell.verticalMerge) {
                case 3 -> "\\clvmgf";
                case 1, 2 -> "\\clvmrg";
                default -> "";
            });
            rtf.append(cell.horizontalMerge == 1 ? "\\clmgf" : cell.horizontalMerge == 2 ? "\\clmrg" : "");
            rtf.append(cell.verticalAlignment == 1 ? "\\clvertalc" : cell.verticalAlignment == 2 ? "\\clvertalb" : "\\clvertalt");

            // A cell without a border of its own takes the table's: the outer edge, or the inside one between cells.
            DocBorder[] fallback = {firstRow ? table[0] : table[4], index == 0 ? table[1] : table[5], lastRow || table[4] == null ? table[2] : table[4],
                index == cells.size() - 1 ? table[3] : table[5]};
            for (int side = 0; side < 4; side++) {
                DocBorder own = cell.borders[side];
                DocBorder border = own != null && own.type() != 0 ? own : fallback[side];
                if (DocBorder.isVisible(border)) {
                    rtf.append(SIDES[side]).append(DocRtf.border(border, color));
                }
            }
            if (cell.background != null) {
                rtf.append("\\clcbpat").append(color.applyAsInt(cell.background));
            }
            rtf.append("\\cellx").append(index + 1 < edges.length ? edges[index + 1] : (index + 1) * 1440);
        }
        return rtf.toString();
    }
}
