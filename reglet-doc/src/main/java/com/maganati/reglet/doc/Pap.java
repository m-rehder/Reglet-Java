package com.maganati.reglet.doc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Paragraph properties (PAP), with the row of a table row's end mark. */
final class Pap implements Cloneable {
    private static final int MAX_TABS = 64;

    record Tab(int position, int kind, int leader) {}

    int style;
    int alignment;
    int left;
    int right;
    int firstLine;
    int before;
    int after;
    int line = 240;
    int outline = 9;
    int list;
    int level;
    int depth;
    boolean multipleLines = true;
    boolean keep;
    boolean keepNext;
    boolean pageBreakBefore;
    boolean widowControl = true;
    boolean rightToLeft;
    boolean inTable;
    boolean rowEnd;
    boolean innerCell;
    boolean innerRowEnd;
    DocBorder top;
    DocBorder leftBorder;
    DocBorder bottom;
    DocBorder rightBorder;
    Integer background;
    List<Tab> tabs = new ArrayList<>();

    Pap copy() {
        try {
            Pap copy = (Pap) clone();
            copy.tabs = new ArrayList<>(tabs);
            return copy;
        } catch (CloneNotSupportedException exception) {
            throw new AssertionError(exception);
        }
    }

    /** Applies the paragraph sprms of a grpprl. */
    void apply(byte[] grpprl) {
        for (Sprms.Sprm sprm : Sprms.read(grpprl)) {
            int at = sprm.at();
            int operand = grpprl[at] & 0xFF;
            boolean on = operand != 0;
            switch (sprm.code()) {
                case 0x4600 -> style = DocFile.u16(grpprl, at);
                case 0x2403, 0x2461 -> alignment = operand;
                case 0x2405 -> keep = on;
                case 0x2406 -> keepNext = on;
                case 0x2407 -> pageBreakBefore = on;
                case 0x2431 -> widowControl = on;
                case 0x260A -> level = Math.min(operand, 8);
                case 0x460B -> list = Sprms.signed(grpprl, at);
                case 0x840E, 0x845D -> right = Sprms.signed(grpprl, at);
                case 0x840F, 0x845E -> left = Sprms.signed(grpprl, at);
                case 0x8411, 0x8460 -> firstLine = Sprms.signed(grpprl, at);
                case 0x6412 -> {
                    line = Sprms.signed(grpprl, at);
                    multipleLines = Sprms.signed(grpprl, at + 2) != 0;
                }
                case 0xA413 -> before = DocFile.u16(grpprl, at);
                case 0xA414 -> after = DocFile.u16(grpprl, at);
                case 0x2416 -> inTable = on;
                case 0x2417 -> rowEnd = on;
                case 0x6649 -> depth = Math.clamp(DocFile.i32(grpprl, at), 0, 64);
                case 0x664A -> depth = Math.clamp(depth + DocFile.i32(grpprl, at), 0, 64);
                case 0x244B -> innerCell = on;
                case 0x244C -> innerRowEnd = on;
                case 0x2640 -> outline = operand;
                case 0x2441 -> rightToLeft = on;
                case 0x6424 -> top = DocBorder.from80(grpprl, at);
                case 0x6425 -> leftBorder = DocBorder.from80(grpprl, at);
                case 0x6426 -> bottom = DocBorder.from80(grpprl, at);
                case 0x6427 -> rightBorder = DocBorder.from80(grpprl, at);
                case 0xC64E -> top = DocBorder.from(Sprms.variable(grpprl, sprm), 0);
                case 0xC64F -> leftBorder = DocBorder.from(Sprms.variable(grpprl, sprm), 0);
                case 0xC650 -> bottom = DocBorder.from(Sprms.variable(grpprl, sprm), 0);
                case 0xC651 -> rightBorder = DocBorder.from(Sprms.variable(grpprl, sprm), 0);
                case 0x442D -> background = DocColors.fromShd80(DocFile.u16(grpprl, at));
                case 0xC64D -> background = DocColors.fromShd(Sprms.variable(grpprl, sprm), 0);
                case 0xC60D, 0xC615 -> changeTabs(Sprms.variable(grpprl, sprm), sprm.code() == 0xC615);
                default -> { }
            }
        }
    }

    /** sprmPChgTabsPapx and sprmPChgTabs: tab stops deleted, then added (in the second, each deletion with a reach). */
    private void changeTabs(byte[] operand, boolean withReach) {
        if (operand.length < 1) {
            return;
        }
        int deleted = operand[0] & 0xFF;
        Set<Integer> removed = new HashSet<>();
        for (int index = 0; index < deleted && 1 + index * 2 + 2 <= operand.length; index++) {
            removed.add(Sprms.signed(operand, 1 + index * 2));
        }
        tabs.removeIf(tab -> removed.contains(tab.position()));
        int at = 1 + deleted * (withReach ? 4 : 2);
        if (at >= operand.length) {
            return;
        }
        int added = operand[at++] & 0xFF;
        for (int index = 0; index < added && at + added * 2 + index < operand.length; index++) {
            int position = Sprms.signed(operand, at + index * 2);
            int descriptor = operand[at + added * 2 + index] & 0xFF;
            tabs.removeIf(tab -> tab.position() == position);
            if (tabs.size() >= MAX_TABS) {
                break; // Word's own limit; more would only slow the reader down
            }
            tabs.add(new Tab(position, descriptor & 0x07, descriptor >> 3 & 0x07));
        }
        tabs.sort(Comparator.comparingInt(Tab::position));
    }
}
