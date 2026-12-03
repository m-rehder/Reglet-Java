package com.maganati.reglet.odt;

import com.maganati.reglet.Block;
import com.maganati.reglet.ListBlock;
import com.maganati.reglet.ListItem;
import com.maganati.reglet.PageOrientation;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.Typography;
import com.maganati.reglet.internal.DiagramLayout;
import com.maganati.reglet.internal.PlacedShape;
import com.maganati.reglet.internal.ShapeGroup;
import com.maganati.reglet.internal.TableLayout;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * ADR-0030: the shapes a diagram is written with in ODT. A diagram wider than its place (the text area, a table cell)
 * is shrunk with its text ({@link DiagramLayout#scale}); the style collectors and the content writer ask here so that
 * they see the same runs and paragraphs.
 */
final class OdtDiagrams {
    // C# AsyncLocal: the writer is synchronous, so the thread carries the write.
    private static final ThreadLocal<Map<ShapeGroup, List<PlacedShape>>> CURRENT = new ThreadLocal<>();

    private OdtDiagrams() {}

    /** The shapes to write for a diagram: shrunk to its place while a write is running, else its own. */
    static List<PlacedShape> shapes(ShapeGroup diagram) {
        Map<ShapeGroup, List<PlacedShape>> map = CURRENT.get();
        List<PlacedShape> shapes = map != null ? map.get(diagram) : null;
        return shapes != null ? shapes : diagram.shapes();
    }

    /** The text blocks of the shapes of a diagram, in drawing order. */
    static List<Block> content(ShapeGroup diagram) {
        List<Block> blocks = new ArrayList<>();
        for (PlacedShape placed : shapes(diagram)) {
            if (placed.shape().content() != null) {
                blocks.addAll(placed.shape().content());
            }
        }
        return blocks;
    }

    /** Ends the time of one write (try-with-resources). */
    interface Scope extends AutoCloseable {
        @Override
        void close();
    }

    /** Works out the place of every diagram of the document for the time of one write. */
    static Scope use(PortableDocument document) {
        Map<ShapeGroup, List<PlacedShape>> map = new IdentityHashMap<>();
        for (Section section : document.sections()) {
            boolean landscape = section.orientation() == PageOrientation.LANDSCAPE;
            double width = (landscape ? section.pageSize().height().points() : section.pageSize().width().points())
                    - section.margins().left().points() - section.margins().right().points();
            collect(section.blocks(), width, map, 0);
        }

        Map<ShapeGroup, List<PlacedShape>> previous = CURRENT.get();
        CURRENT.set(map);
        return () -> CURRENT.set(previous);
    }

    private static void collect(List<Block> blocks, double available, Map<ShapeGroup, List<PlacedShape>> map, int depth) {
        if (depth > 32) {
            return;
        }

        for (Block block : blocks) {
            if (block instanceof ShapeGroup diagram) {
                if (!map.containsKey(diagram)) {
                    map.put(diagram, DiagramLayout.scale(diagram.shapes(), Math.min(1, Math.max(1, available) / diagram.width().points())));
                }
            } else if (block instanceof ListBlock list) {
                for (ListItem item : list.items()) {
                    collect(item.blocks(), available, map, depth + 1);
                }
            } else if (block instanceof TableBlock table) {
                int columns = 0;
                for (TableRow row : table.rows()) {
                    int sum = 0;
                    for (TableCell cell : row.cells()) {
                        sum += Math.max(1, cell.columnSpan());
                    }
                    columns = Math.max(columns, sum);
                }
                if (columns == 0) {
                    continue;
                }

                double[] widths = TableLayout.resolveColumnWidthsWithPercent(table, columns, Math.max(1, available));
                for (TableRow row : table.rows()) {
                    int column = 0;
                    for (TableCell cell : row.cells()) {
                        double cellWidth = 0;
                        for (int i = column; i < Math.min(widths.length, column + Math.max(1, cell.columnSpan())); i++) {
                            cellWidth += widths[i];
                        }
                        double padding = cell.padding() != null ? cell.padding().points() : Typography.TABLE_CELL_PADDING_HORIZONTAL.points();
                        collect(cell.blocks(), cellWidth - 2 * padding, map, depth + 1);
                        column += Math.max(1, cell.columnSpan());
                    }
                }
            }
        }
    }
}
