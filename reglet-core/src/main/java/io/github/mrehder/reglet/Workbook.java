package io.github.mrehder.reglet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;

/**
 * A spreadsheet workbook (ADR-0043): named worksheets in a fixed order. Unlike the document model it is
 * filled step by step; {@code XlsxWorkbookWriter} (module reglet-xlsx) writes it.
 */
public final class Workbook {
    private final List<Worksheet> worksheets = new ArrayList<>();

    /** Creates an empty workbook. */
    public Workbook() {}

    /** The worksheets in the order they were added. */
    public List<Worksheet> worksheets() {
        return Collections.unmodifiableList(worksheets);
    }

    /**
     * Adds a worksheet at the end.
     *
     * @throws IllegalArgumentException the name is invalid or already used (ignoring case)
     */
    public Worksheet addWorksheet(String name) {
        Objects.requireNonNull(name, "name");
        if (!isValidSheetName(name)) {
            throw new IllegalArgumentException("'" + name
                + "' is not a valid sheet name: 1 to 31 characters, none of [ ] : * ? / \\, not starting or ending with an apostrophe.");
        }
        if (worksheets.stream().anyMatch(sheet -> sheet.name().equalsIgnoreCase(name))) {
            throw new IllegalArgumentException("The workbook already has a sheet named '" + name + "'.");
        }
        Worksheet worksheet = new Worksheet(name, this);
        worksheets.add(worksheet);
        return worksheet;
    }

    /** Internal API: adds a sheet read from a file as it is named there, without the name rules. */
    public Worksheet addReadWorksheet(String name) {
        Worksheet worksheet = new Worksheet(name, this);
        worksheets.add(worksheet);
        return worksheet;
    }

    /**
     * The worksheet with this name, ignoring case.
     *
     * @throws NoSuchElementException there is no such sheet
     */
    public Worksheet worksheet(String name) {
        return worksheets.stream().filter(sheet -> sheet.name().equalsIgnoreCase(name)).findFirst()
            .orElseThrow(() -> new NoSuchElementException("The workbook has no sheet named '" + name + "'."));
    }

    /**
     * Whether Excel accepts the name for a sheet: 1 to 31 characters, none of {@code [ ] : * ? / \}, not
     * starting or ending with an apostrophe, no control characters.
     */
    public static boolean isValidSheetName(String name) {
        if (name == null || name.isEmpty() || name.length() > 31) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if ("[]:*?/\\".indexOf(c) >= 0 || Character.isISOControl(c)) {
                return false;
            }
        }
        return name.charAt(0) != '\'' && name.charAt(name.length() - 1) != '\'';
    }
}
