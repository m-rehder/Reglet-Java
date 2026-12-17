package com.maganati.reglet.markdown;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.ResourceLimits;
import java.util.ArrayList;
import java.util.List;

/** Rows and cells of a GFM table (the tables extension of the GitHub Flavored Markdown spec). */
final class MarkdownTable {
    private MarkdownTable() {}

    /** The cells of a row: split at pipes that are not escaped, without the outer pipes; {@code \|} stays escaped. */
    static List<String> splitCells(String row) {
        String text = MarkdownSyntax.trim(row, " \t\n");
        if (text.startsWith("|")) {
            text = text.substring(1);
        }
        if (text.endsWith("|") && !text.endsWith("\\|")) {
            text = text.substring(0, text.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                cell.append(c).append(text.charAt(++i));
            } else if (c == '|') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    /**
     * Turns the collected lines of a table into rows and cells; a row has as many cells as the header.
     *
     * @param cells the cells of all tables of the document so far
     * @return the cells with this table's added
     */
    static long build(MarkdownNode table, long cells) {
        // The delimiter row leaves an empty line behind; a blank line would have ended the table.
        List<String> lines = table.content.toString().lines().filter(line -> !MarkdownSyntax.trim(line, " \t").isEmpty()).toList();
        int columns = table.alignments.size();

        // Short rows are filled up to the header: a wide header times many rows must stay within the cell limit.
        // Counted over the document: many tables of the allowed size would take as much memory as one far past it.
        long total = cells + (long) columns * lines.size();
        if (total > ResourceLimits.DEFAULT.maxTableCells()) {
            throw new DocumentValidationException("The Markdown tables have too many cells.", "input");
        }
        for (int index = 0; index < lines.size(); index++) {
            MarkdownNode row = new MarkdownNode(MarkdownNode.Kind.TABLE_ROW);
            row.header = index == 0;
            List<String> texts = splitCells(lines.get(index));
            for (int column = 0; column < columns; column++) {
                MarkdownNode cell = new MarkdownNode(MarkdownNode.Kind.TABLE_CELL);
                cell.header = index == 0;
                cell.alignment = table.alignments.get(column);
                if (column < texts.size()) {
                    // An escaped pipe is a pipe in the cell, also inside code (GFM example 200).
                    cell.content.append(MarkdownSyntax.trim(texts.get(column), " \t").replace("\\|", "|"));
                }
                row.appendChild(cell);
            }
            table.appendChild(row);
        }
        table.content.setLength(0);
        return total;
    }
}
