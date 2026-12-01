package com.maganati.reglet.ods;

import com.maganati.reglet.internal.CellReference;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates formulas between the model's Excel syntax (A1 references, {@code ,} between arguments, without the
 * leading {@code =}) and OpenFormula as ODF stores it ({@code of:=}, {@code [.A1]}, {@code ;}), ADR-0047 step 2.
 * Strings, numbers, operators and error values are the same in both; references, separators, booleans and the names of
 * the newer Excel functions differ.
 */
final class OdsFormula {
    /** A translated formula, or null and the reason when it uses something not translated. */
    record Result(String formula, String problem) {}

    /**
     * Excel functions ODF stores with the {@code COM.MICROSOFT.} prefix: the names LibreOffice 26.8 writes when it
     * saves an XLSX as ODS (without the prefix they give #NAME?). Older names (ERROR.TYPE, DAYS360) work without and
     * fail with it, so the prefix is not added to every dotted name.
     */
    private static final Set<String> MICROSOFT = ignoringCase(List.of(
        "AGGREGATE", "BETA.DIST", "BETA.INV", "BINOM.DIST", "BINOM.INV", "CEILING", "CEILING.MATH", "CEILING.PRECISE",
        "CHISQ.DIST", "CHISQ.DIST.RT", "CHISQ.INV", "CHISQ.INV.RT", "CHISQ.TEST", "CHOOSECOLS", "CHOOSEROWS",
        "CONCAT", "CONFIDENCE.NORM", "CONFIDENCE.T", "COVARIANCE.P", "COVARIANCE.S", "DROP", "ERF.PRECISE",
        "ERFC.PRECISE", "EXPAND", "EXPON.DIST", "F.DIST.RT", "F.INV.RT", "F.TEST", "FILTER", "FILTERXML", "FLOOR",
        "FLOOR.MATH", "FLOOR.PRECISE", "FORECAST.ETS", "FORECAST.ETS.CONFINT", "FORECAST.ETS.SEASONALITY",
        "FORECAST.ETS.STAT", "FORECAST.LINEAR", "GAMMA.DIST", "GAMMA.INV", "GAMMALN.PRECISE", "HSTACK",
        "HYPGEOM.DIST", "IFS", "ISO.CEILING", "LET", "LOGNORM.DIST", "LOGNORM.INV", "MAXIFS", "MINIFS", "MODE.MULT",
        "MODE.SNGL", "NEGBINOM.DIST", "NETWORKDAYS.INTL", "NORM.DIST", "NORM.INV", "NORM.S.DIST", "NORM.S.INV",
        "PERCENTILE.EXC", "PERCENTILE.INC", "PERCENTRANK.EXC", "PERCENTRANK.INC", "POISSON.DIST", "QUARTILE.EXC",
        "QUARTILE.INC", "RANDARRAY", "RANK.AVG", "RANK.EQ", "SEQUENCE", "SORT", "SORTBY", "STDEV.P", "STDEV.S",
        "SWITCH", "T.DIST", "T.DIST.2T", "T.DIST.RT", "T.INV", "T.INV.2T", "T.TEST", "TAKE", "TEXTAFTER",
        "TEXTBEFORE", "TEXTJOIN", "TEXTSPLIT", "TOCOL", "TOROW", "UNIQUE", "VAR.P", "VAR.S", "VSTACK", "WEBSERVICE",
        "WEIBULL.DIST", "WORKDAY.INTL", "WRAPCOLS", "WRAPROWS", "XLOOKUP", "XMATCH", "Z.TEST"));

    /**
     * Excel functions whose ODF name differs (as LibreOffice 26.8 saves them); the reader maps them back. Excel's old
     * statistics functions are ODF's {@code LEGACY.} ones, and their newer names take the plain ODF names.
     */
    private static final Map<String, String> RENAMED = ignoringCase(Map.ofEntries(
        Map.entry("FORMULATEXT", "FORMULA"), Map.entry("F.DIST", "FDIST"), Map.entry("F.INV", "FINV"), Map.entry("SKEW.P", "SKEWP"),
        Map.entry("FDIST", "LEGACY.FDIST"), Map.entry("FINV", "LEGACY.FINV"), Map.entry("CHIDIST", "LEGACY.CHIDIST"),
        Map.entry("CHIINV", "LEGACY.CHIINV"), Map.entry("CHITEST", "LEGACY.CHITEST"), Map.entry("NORMSDIST", "LEGACY.NORMSDIST"),
        Map.entry("NORMSINV", "LEGACY.NORMSINV"), Map.entry("TDIST", "LEGACY.TDIST")));

    /** ODF functions without the prefix that are not Excel's function of the same name. */
    private static final Map<String, String> ODF_ONLY = ignoringCase(Map.of("CEILING", "CEILING.MATH", "FLOOR", "FLOOR.MATH"));

    private static final Map<String, String> RENAMED_BACK = renamedBack();

    private static final String MICROSOFT_PREFIX = "COM.MICROSOFT.";

    private static final String NAME_START = "A-Za-z_\\u00C0-\\x{10FFFF}";
    private static final String NAME_PART = "\\w.\\u00C0-\\x{10FFFF}";

    /** A sheet prefix ({@code 'My sheet'!} or {@code Data!}) and a cell, area, column or row reference. */
    private static final Pattern EXCEL_REFERENCE = Pattern.compile(
        "(?:(?<sheet>'(?:[^']|'')+'|[" + NAME_START + "][" + NAME_PART + "]*)!)?"
            + "(?<ref>\\$?[A-Za-z]{1,3}\\$?[0-9]{1,7}(?::\\$?[A-Za-z]{1,3}\\$?[0-9]{1,7})?|\\$?[A-Za-z]{1,3}:\\$?[A-Za-z]{1,3}|\\$?[0-9]{1,7}:\\$?[0-9]{1,7})"
            + "(?![" + NAME_PART + "(!])",
        Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern NAME = Pattern.compile("[" + NAME_START + "][" + NAME_PART + "]*", Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern R1C1 = Pattern.compile("(?:[Rr][0-9]*[Cc]?[0-9]*|[Cc][0-9]*)");

    private static final Pattern NUMBER_TOKEN = Pattern.compile("(?:[0-9]+\\.?[0-9]*|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?");

    private static final Pattern ERROR_TOKEN = Pattern.compile("#(?:N/A|DIV/0!|VALUE!|REF!|NAME\\?|NUM!|NULL!|GETTING_DATA)");

    private OdsFormula() {}

    private static Set<String> ignoringCase(List<String> names) {
        Set<String> set = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(names);
        return set;
    }

    private static Map<String, String> ignoringCase(Map<String, String> entries) {
        Map<String, String> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        map.putAll(entries);
        return map;
    }

    private static Map<String, String> renamedBack() {
        Map<String, String> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        RENAMED.forEach((excel, odf) -> map.put(odf, excel));
        return map;
    }

    /** The pattern matched at {@code index} (C# {@code \G}), or null. */
    private static Matcher at(Pattern pattern, String text, int index) {
        Matcher matcher = pattern.matcher(text);
        matcher.region(index, text.length());
        matcher.useTransparentBounds(true);
        return matcher.lookingAt() ? matcher : null;
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    /** Whether a cell, area, column or row reference (with or without {@code $}) lies inside the sheet: columns up to XFD, rows up to 1 048 576. */
    private static boolean inSheet(String reference) {
        for (String part : reference.replace("$", "").split(":", -1)) {
            boolean ok;
            if (part.chars().allMatch(c -> isAsciiDigit((char) c))) {
                ok = !part.isEmpty() && part.length() <= 9 && Integer.parseInt(part) >= 1 && Integer.parseInt(part) <= CellReference.MAX_ROW;
            } else if (part.chars().allMatch(c -> isAsciiLetter((char) c))) {
                ok = CellReference.tryParse(part + "1") != null;
            } else {
                ok = CellReference.tryParse(part) != null;
            }
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** Excel's formula as OpenFormula ({@code of:=…}); null and the reason when it uses something not translated. */
    static Result toOpenFormula(String excel) {
        if (excel == null || excel.isBlank()) {
            return new Result(null, "an empty formula");
        }

        StringBuilder output = new StringBuilder("of:=");
        Deque<Boolean> groups = new ArrayDeque<>(); // true: the parentheses of a function call
        int index = 0;
        while (index < excel.length()) {
            char c = excel.charAt(index);
            Matcher match;
            if (c == '"') {
                int end = stringEnd(excel, index);
                if (end < 0) {
                    return new Result(null, "an unterminated string");
                }

                output.append(excel, index, end);
                index = end;
            } else if (c == '#' && (match = at(ERROR_TOKEN, excel, index)) != null) {
                output.append(match.group());
                index = match.end();
            } else if (c == '#') {
                return new Result(null, "the spill operator (#) or an unknown error value");
            } else if ((match = at(EXCEL_REFERENCE, excel, index)) != null) {
                // Beyond XFD or row 1 048 576 it is a name in Excel (XFE1), not a cell.
                String reference = match.group("ref");
                if (!inSheet(reference)) {
                    return new Result(null, "the name '" + reference + "' (defined names are not translated)");
                }

                String sheet = match.group("sheet");
                output.append(openReference(sheet == null ? "" : sheet, reference));
                index = match.end();
            } else if (isAsciiDigit(c) || (c == '.' && index + 1 < excel.length() && isAsciiDigit(excel.charAt(index + 1)))) {
                match = at(NUMBER_TOKEN, excel, index);
                output.append(match.group());
                index = match.end();
            } else if ((match = at(NAME, excel, index)) != null) {
                String name = match.group();
                index = match.end();
                boolean isCall = index < excel.length() && excel.charAt(index) == '(';
                String upper = name.toUpperCase(Locale.ROOT);
                if (isCall) {
                    String function = stripExcelPrefix(name);
                    String renamed = RENAMED.get(function);
                    output.append(renamed != null ? renamed
                        : MICROSOFT.contains(function) ? MICROSOFT_PREFIX + function.toUpperCase(Locale.ROOT) : function);
                } else if (upper.equals("TRUE") || upper.equals("FALSE")) {
                    output.append(upper).append("()");
                } else {
                    return new Result(null, "the name '" + name + "' (defined names are not translated)");
                }
            } else {
                switch (c) {
                    case '(' ->
                        // A call's parenthesis follows its name directly; anything else groups an expression.
                        groups.push(index > 0 && output.length() > 0 && at(NAME, lastWord(output), 0) != null);
                    case ')' -> {
                        if (groups.isEmpty()) {
                            return new Result(null, "an unbalanced parenthesis");
                        }
                        groups.pop();
                    }
                    case ',' -> {
                        if (groups.isEmpty() || !groups.peek()) {
                            return new Result(null, "the union operator (a comma outside a function call)");
                        }
                    }
                    case '{', '}' -> {
                        return new Result(null, "an array constant");
                    }
                    case '[' -> {
                        return new Result(null, "a structured table reference");
                    }
                    case '!', '\'' -> {
                        return new Result(null, "a reference to another workbook or an invalid sheet reference");
                    }
                    case ';' -> {
                        return new Result(null, "a semicolon (Excel separates arguments with commas)");
                    }
                    default -> {
                        // shortcut: a space between two references (Excel's intersection) is copied as a space; translate
                        // it to OpenFormula's '!' when a workbook needs it.
                    }
                }

                output.append(c == ',' ? ';' : c);
                index++;
            }
        }

        return groups.isEmpty() ? new Result(output.toString(), null) : new Result(null, "an unbalanced parenthesis");
    }

    /** OpenFormula as Excel's syntax (for the reader); null and the reason when it cannot be translated. */
    static Result toExcel(String openFormula) {
        String body = openFormula.startsWith("of:") ? openFormula.substring(3) : openFormula;
        if (body.startsWith("=")) {
            body = body.substring(1);
        }

        StringBuilder output = new StringBuilder();
        Deque<Boolean> groups = new ArrayDeque<>();
        int index = 0;
        while (index < body.length()) {
            char c = body.charAt(index);
            Matcher match;
            if (c == '"') {
                int end = stringEnd(body, index);
                if (end < 0) {
                    return new Result(null, "an unterminated string");
                }

                output.append(body, index, end);
                index = end;
            } else if (c == '[') {
                int end = referenceEnd(body, index);
                String reference = end < 0 ? null : excelReferenceOf(body.substring(index + 1, end - 1));
                if (reference == null) {
                    return new Result(null, "a reference that is not a cell, area, column or row of this workbook");
                }

                output.append(reference);
                index = end;
            } else if (c == '#' && (match = at(ERROR_TOKEN, body, index)) != null) {
                output.append(match.group());
                index = match.end();
            } else if (isAsciiDigit(c) || (c == '.' && index + 1 < body.length() && isAsciiDigit(body.charAt(index + 1)))) {
                match = at(NUMBER_TOKEN, body, index);
                output.append(match.group());
                index = match.end();
            } else if ((match = at(NAME, body, index)) != null) {
                String name = match.group();
                index = match.end();
                boolean isMicrosoft = name.regionMatches(true, 0, MICROSOFT_PREFIX, 0, MICROSOFT_PREFIX.length());
                String function = isMicrosoft ? name.substring(MICROSOFT_PREFIX.length()) : name;
                String upper = function.toUpperCase(Locale.ROOT);
                if ((upper.equals("TRUE") || upper.equals("FALSE")) && body.startsWith("()", index)) {
                    output.append(upper);
                    index += 2;
                } else if (index < body.length() && body.charAt(index) == '(') {
                    // LibreOffice keeps a function it does not know with Excel's prefix, in lower case (_xlfn.regextest).
                    String unknown = stripExcelPrefix(function);
                    // ODF's own CEILING and FLOOR round as Excel's CEILING.MATH and FLOOR.MATH (as LibreOffice saves them).
                    String math = isMicrosoft ? null : ODF_ONLY.get(function);
                    String excel = RENAMED_BACK.get(function);
                    output.append(math != null ? math
                        : excel != null ? excel
                        : unknown.length() != function.length() ? unknown.toUpperCase(Locale.ROOT) : function);
                } else {
                    return new Result(null, "the name '" + name + "' (named ranges are not translated)");
                }
            } else {
                switch (c) {
                    case '(' -> groups.push(at(NAME, lastWord(output), 0) != null);
                    case ')' -> {
                        if (groups.isEmpty()) {
                            return new Result(null, "an unbalanced parenthesis");
                        }
                        groups.pop();
                    }
                    case ';' -> {
                        if (groups.isEmpty() || !groups.peek()) {
                            return new Result(null, "a separator outside a function call");
                        }
                    }
                    case '{', '}', '!', '~' -> {
                        return new Result(null, "an array constant or a reference operator");
                    }
                    default -> {
                    }
                }

                output.append(c == ';' ? ',' : c);
                index++;
            }
        }

        return groups.isEmpty() ? new Result(output.toString(), null) : new Result(null, "an unbalanced parenthesis");
    }

    /** The index after the closing quote of a string literal ({@code ""} inside is an escaped quote); -1 if none. */
    private static int stringEnd(String text, int start) {
        for (int index = start + 1; index < text.length(); index++) {
            if (text.charAt(index) != '"') {
                continue;
            }

            if (index + 1 < text.length() && text.charAt(index + 1) == '"') {
                index++;
                continue;
            }

            return index + 1;
        }

        return -1;
    }

    /** The index after the {@code ]} of an OpenFormula reference, skipping quoted sheet names; -1 if none. */
    private static int referenceEnd(String text, int start) {
        boolean quoted = false;
        for (int index = start + 1; index < text.length(); index++) {
            if (text.charAt(index) == '\'') {
                quoted = !quoted;
            } else if (text.charAt(index) == ']' && !quoted) {
                return index + 1;
            }
        }

        return -1;
    }

    /** The word that ends the output so far (a function name before its parenthesis). */
    private static String lastWord(StringBuilder output) {
        int end = output.length();
        int start = end;
        while (start > 0 && (Character.isLetterOrDigit(output.charAt(start - 1)) || output.charAt(start - 1) == '_' || output.charAt(start - 1) == '.')) {
            start--;
        }

        return output.substring(start, end);
    }

    private static String stripExcelPrefix(String name) {
        int start = 0;
        while (name.regionMatches(true, start, "_xlfn.", 0, 6) || name.regionMatches(true, start, "_xlws.", 0, 6)) {
            start += 6;
        }

        return name.substring(start);
    }

    /** {@code 'Sheet 2'}/{@code Data} and {@code A1:B2} as {@code ['Sheet 2'.A1:.B2]}; a sheet name is always quoted. */
    private static String openReference(String sheet, String reference) {
        String prefix = sheet.isEmpty() ? "" : sheet.charAt(0) == '\'' ? sheet : "'" + sheet + "'";
        String[] parts = reference.split(":", -1);
        return parts.length == 1 ? "[" + prefix + "." + parts[0] + "]" : "[" + prefix + "." + parts[0] + ":." + parts[1] + "]";
    }

    /** The inside of an OpenFormula reference ({@code .A1}, {@code $'Sheet 2'.A1:.B2}) in Excel's syntax; null if it is no local reference. */
    private static String excelReferenceOf(String inside) {
        String sheet = null;
        StringBuilder cells = new StringBuilder();
        boolean first = true;
        for (String part : splitArea(inside)) {
            int dot = lastDotOutsideQuotes(part);
            if (dot < 0) {
                return null;
            }

            String partSheet = part.substring(0, dot).replaceFirst("^\\$+", "");
            // 'file:///x.ods'#$Sheet1 (another file) and #REF! (a deleted sheet): a '#' outside quotes is no sheet of this workbook.
            if (hasHashOutsideQuotes(partSheet)) {
                return null;
            }

            if (!partSheet.isEmpty()) {
                // An area's second part may repeat the sheet; another sheet (a 3-D reference), or a sheet only on the
                // second part ([.A1:$Sheet1.B2], whose first part is on the formula's own sheet), is not translated.
                if ((sheet != null && !partSheet.equals(sheet)) || (sheet == null && !first)) {
                    return null;
                }

                sheet = partSheet;
            }

            if (!first) {
                cells.append(':');
            }
            first = false;
            cells.append(part, dot + 1, part.length());
        }

        String reference = cells.toString();
        Matcher match = at(EXCEL_REFERENCE, reference, 0);
        if (match == null || match.end() != reference.length() || !inSheet(reference)) {
            return null;
        }

        return sheet == null ? reference : excelSheet(sheet) + "!" + reference;
    }

    private static boolean hasHashOutsideQuotes(String text) {
        boolean quoted = false;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            if (c == '\'') {
                quoted = !quoted;
            } else if (c == '#' && !quoted) {
                return true;
            }
        }

        return false;
    }

    private static List<String> splitArea(String inside) {
        boolean quoted = false;
        for (int index = 0; index < inside.length(); index++) {
            if (inside.charAt(index) == '\'') {
                quoted = !quoted;
            } else if (inside.charAt(index) == ':' && !quoted) {
                return List.of(inside.substring(0, index), inside.substring(index + 1));
            }
        }

        return List.of(inside);
    }

    private static int lastDotOutsideQuotes(String part) {
        boolean quoted = false;
        int last = -1;
        for (int index = 0; index < part.length(); index++) {
            if (part.charAt(index) == '\'') {
                quoted = !quoted;
            } else if (part.charAt(index) == '.' && !quoted) {
                last = index;
            }
        }

        return last;
    }

    /** A sheet name as Excel writes it: bare when it is a plain word that is no cell reference, quoted otherwise. */
    private static String excelSheet(String sheet) {
        String name = sheet.length() >= 2 && sheet.charAt(0) == '\'' && sheet.charAt(sheet.length() - 1) == '\''
            ? sheet.substring(1, sheet.length() - 1).replace("''", "'")
            : sheet;
        // A name Excel would read as a cell (A1, R1C1, R, C) or a boolean is quoted.
        boolean plain = !name.isEmpty() && (isAsciiLetter(name.charAt(0)) || name.charAt(0) == '_')
            && name.chars().allMatch(c -> isAsciiLetter((char) c) || isAsciiDigit((char) c) || c == '_')
            && at(EXCEL_REFERENCE, name, 0) == null && !R1C1.matcher(name).matches()
            && !name.equalsIgnoreCase("TRUE") && !name.equalsIgnoreCase("FALSE");
        return plain ? name : "'" + name.replace("'", "''") + "'";
    }
}
