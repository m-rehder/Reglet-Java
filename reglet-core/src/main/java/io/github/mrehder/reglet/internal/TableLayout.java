package io.github.mrehder.reglet.internal;

import io.github.mrehder.reglet.DocumentValidationException;
import io.github.mrehder.reglet.Length;
import io.github.mrehder.reglet.ParagraphStyle;
import io.github.mrehder.reglet.TableBlock;
import io.github.mrehder.reglet.TableCell;
import io.github.mrehder.reglet.TableRow;
import io.github.mrehder.reglet.TextAlignment;
import io.github.mrehder.reglet.Typography;
import java.util.ArrayList;
import java.util.List;

/**
 * Documented priority rule for column widths: the widths in {@link TableBlock#columnWidths()} apply
 * unchanged; the remaining columns share the remaining available width equally. All returns are in
 * points. Sums are plain loops: {@code DoubleStream.sum()} compensates and would differ from .NET.
 * Internal API.
 */
public final class TableLayout {
    /** The left/right and top/bottom padding of a cell. */
    public record Padding(Length horizontal, Length vertical) {}

    private TableLayout() {}

    /** The columns a table occupies: positions covered by a row span push the cells of a row to the right. */
    public static int logicalColumns(TableBlock table) {
        List<Integer> covered = new ArrayList<>();
        for (TableRow row : table.rows()) {
            int column = 0;
            for (TableCell cell : row.cells()) {
                while (column < covered.size() && covered.get(column) > 0) {
                    column++;
                }
                for (int end = column + Math.max(1, cell.columnSpan()); column < end; column++) {
                    if (column == covered.size()) {
                        covered.add(0);
                    }
                    covered.set(column, cell.rowSpan());
                }
            }
            for (int index = 0; index < covered.size(); index++) {
                covered.set(index, Math.max(0, covered.get(index) - 1));
            }
        }
        return covered.size();
    }

    /** The paragraph style of a paragraph in a cell: a cell alignment other than left overrides the paragraph's. */
    public static ParagraphStyle cellParagraphStyle(ParagraphStyle style, TableCell cell) {
        return cell.alignment() == TextAlignment.LEFT ? style : style.withAlignment(cell.alignment());
    }

    /**
     * The padding of a cell (or, without one, of the table's cells): the cell's own values, then the
     * table's, then its style's, then Word's defaults; a value for one axis wins over the uniform one.
     */
    public static Padding cellPadding(TableBlock table, TableCell cell) {
        Length uniform = table.cellPadding() != null ? table.cellPadding() : table.style() != null ? table.style().cellPadding() : null;
        Length horizontal = first(cell == null ? null : cell.paddingHorizontal(), cell == null ? null : cell.padding(),
            table.cellPaddingHorizontal(), uniform, Typography.TABLE_CELL_PADDING_HORIZONTAL);
        Length vertical = first(cell == null ? null : cell.paddingVertical(), cell == null ? null : cell.padding(),
            table.cellPaddingVertical(), uniform, Typography.TABLE_CELL_PADDING_VERTICAL);
        return new Padding(horizontal, vertical);
    }

    private static Length first(Length... values) {
        for (Length value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    public static double[] resolveColumnWidths(TableBlock table, int columnCount, double availablePoints) {
        if (columnCount < 0) {
            throw new IllegalArgumentException("columnCount must not be negative.");
        }
        double[] widths = new double[columnCount];
        if (columnCount == 0) {
            return widths;
        }
        if (!Double.isFinite(availablePoints) || availablePoints <= 0) {
            throw new DocumentValidationException("The available table width must be positive.", "availablePoints");
        }
        List<Length> custom = table.columnWidths();
        if (custom != null && !custom.isEmpty() && custom.size() > columnCount) {
            throw new DocumentValidationException("More column widths than table columns are specified.", "table");
        }
        int explicitCount = Math.min(custom == null ? 0 : custom.size(), columnCount);
        double explicitTotal = 0;
        for (int column = 0; column < explicitCount; column++) {
            widths[column] = custom.get(column).points();
            explicitTotal += widths[column];
        }
        // A full set wider than the text area is scaled down; fixed widths are kept.
        if (explicitCount == columnCount && table.fixedColumnWidths()) {
            return widths;
        }
        // A negative indent moves the table into the left margin; that room is free for a full set of widths.
        double room = availablePoints - Math.min(0, table.leftIndent() != null ? table.leftIndent().points() : 0);
        if (explicitCount == columnCount && explicitTotal > availablePoints) {
            double factor = Math.min(1, room / explicitTotal);
            for (int column = 0; column < columnCount; column++) {
                widths[column] *= factor;
            }
            return widths;
        }
        if (explicitTotal > availablePoints || (explicitTotal == availablePoints && explicitCount < columnCount)) {
            throw new DocumentValidationException("Explicit column widths leave no room for the table.", "table");
        }
        int remainingColumns = columnCount - explicitCount;
        if (remainingColumns > 0) {
            double equal = (availablePoints - explicitTotal) / remainingColumns;
            for (int column = explicitCount; column < columnCount; column++) {
                widths[column] = equal;
            }
        }
        return widths;
    }

    /** Whether the columns of the table are distributed by their content. */
    public static boolean usesAutoFit(TableBlock table) {
        return table.autoFit() && table.columnWidths() == null && table.columnWidthPercents() == null;
    }

    /**
     * Content-based column widths (the automatic table layout of CSS, close to Word's AutoFit): every column
     * gets its minimum; room beyond that goes to the columns in proportion to what they still want up to
     * their maximum. With {@code fill} the table always takes the available width.
     */
    public static double[] autoFitWidths(double[] minimum, double[] maximum, double available, boolean fill) {
        int columns = minimum.length;
        double low = sum(minimum);
        double high = sum(maximum);
        double[] result = new double[columns];
        if (columns == 0 || high <= 0) {
            java.util.Arrays.fill(result, columns == 0 ? 0 : available / columns);
            return result;
        }
        for (int column = 0; column < columns; column++) {
            if (low >= available) {
                result[column] = minimum[column] * available / low;
            } else if (high <= available) {
                result[column] = fill ? maximum[column] * available / high : maximum[column];
            } else {
                double share = (available - low) / (high - low);
                result[column] = minimum[column] + ((maximum[column] - minimum[column]) * share);
            }
        }
        return result;
    }

    /**
     * Word's automatic layout for set column widths: a column narrower than its longest word widens to it,
     * and every other column gives up an equal share of the room. The table keeps its width; when the other
     * columns cannot give enough, the widths stay as they are.
     */
    public static double[] widenToMinimums(double[] widths, double[] minimum) {
        double deficit = 0;
        double slack = 0;
        for (int column = 0; column < widths.length; column++) {
            deficit += Math.max(0, minimum[column] - widths[column]);
        }
        for (int column = 0; column < widths.length; column++) {
            slack += Math.max(0, widths[column] - minimum[column]);
        }
        // shortcut: when the minimums do not fit, words still break inside; Word would widen the table instead.
        if (deficit <= 1e-6 || slack < deficit) {
            return widths;
        }
        double[] result = new double[widths.length];
        List<Integer> donors = new ArrayList<>();
        for (int column = 0; column < widths.length; column++) {
            result[column] = Math.max(widths[column], minimum[column]);
            if (widths[column] > minimum[column]) {
                donors.add(column);
            }
        }
        while (deficit > 1e-9 && !donors.isEmpty()) {
            double share = deficit / donors.size();
            for (int column : donors) {
                double given = Math.min(share, result[column] - minimum[column]);
                result[column] -= given;
                deficit -= given;
            }
            donors.removeIf(column -> result[column] - minimum[column] <= 1e-9);
        }
        return result;
    }

    /**
     * The column widths with {@link TableBlock#widthPercent()} applied: explicit widths keep their absolute
     * size, the remaining columns share the rest of the percent target. Explicit widths that exceed the
     * target are scaled down when they cover every column; a partial set that leaves no room is rejected.
     */
    public static double[] resolveColumnWidthsWithPercent(TableBlock table, int columnCount, double availablePoints) {
        if (columnCount < 0) {
            throw new IllegalArgumentException("columnCount must not be negative.");
        }
        if (!Double.isFinite(availablePoints) || availablePoints <= 0) {
            throw new DocumentValidationException("The available table width must be positive.", "availablePoints");
        }
        if (table.columnWidthPercents() != null) {
            return resolvePercentWidths(table.columnWidthPercents(), columnCount,
                availablePoints * (table.widthPercent() != null ? table.widthPercent() : 100) / 100.0);
        }
        if (table.widthPercent() == null) {
            return resolveColumnWidths(table, columnCount, availablePoints);
        }
        double target = availablePoints * table.widthPercent() / 100.0;
        List<Length> custom = table.columnWidths();
        int explicitCount = Math.min(custom == null ? 0 : custom.size(), columnCount);
        if (custom != null && !custom.isEmpty() && custom.size() > columnCount) {
            throw new DocumentValidationException("More column widths than table columns are specified.", "table");
        }
        if (explicitCount == 0) {
            return resolveColumnWidths(table, columnCount, target);
        }
        double explicitTotal = 0;
        for (int column = 0; column < explicitCount; column++) {
            explicitTotal += custom.get(column).points();
        }
        if (explicitCount == columnCount) {
            double[] result = new double[columnCount];
            boolean scale = explicitTotal > target && explicitTotal > 0 && !table.fixedColumnWidths();
            double factor = scale ? target / explicitTotal : 1;
            for (int column = 0; column < columnCount; column++) {
                result[column] = scale ? custom.get(column).points() * factor : custom.get(column).points();
            }
            return result;
        }
        if (explicitTotal >= target) {
            throw new DocumentValidationException("Explicit column widths leave no room for the table.", "table");
        }
        double[] widths = new double[columnCount];
        for (int column = 0; column < explicitCount; column++) {
            widths[column] = custom.get(column).points();
        }
        double equal = (target - explicitTotal) / (columnCount - explicitCount);
        for (int column = explicitCount; column < columnCount; column++) {
            widths[column] = equal;
        }
        return widths;
    }

    /**
     * The column percents as points of the table width: listed columns take their share, the others split
     * the rest of 100 percent equally, and the result is stretched to fill the table.
     */
    public static double[] resolvePercentWidths(List<Double> percents, int columnCount, double tableWidth) {
        if (percents.size() > columnCount) {
            throw new DocumentValidationException("More column percents than table columns are specified.", "table");
        }
        double[] shares = new double[columnCount];
        double listed = 0;
        for (double percent : percents) {
            listed += percent;
        }
        double rest = columnCount > percents.size() ? (100 - listed) / (columnCount - percents.size()) : 0;
        if (columnCount > percents.size() && rest <= 0) {
            throw new DocumentValidationException("Column percents of 100 leave no room for the remaining columns.", "table");
        }
        for (int column = 0; column < columnCount; column++) {
            shares[column] = column < percents.size() ? percents.get(column) : rest;
        }
        double total = sum(shares);
        double[] result = new double[columnCount];
        for (int column = 0; column < columnCount; column++) {
            result[column] = tableWidth * shares[column] / total;
        }
        return result;
    }

    private static double sum(double[] values) {
        double total = 0;
        for (double value : values) {
            total += value;
        }
        return total;
    }
}
