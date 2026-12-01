package com.maganati.reglet.ods;

import com.maganati.reglet.internal.CellFormatter;
import com.maganati.reglet.internal.CellFormatter.Kind;
import com.maganati.reglet.internal.CellFormatter.Token;
import com.maganati.reglet.internal.NetFormat;
import com.maganati.reglet.internal.NetMath;
import com.maganati.reglet.internal.xml.XAttribute;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XName;
import com.maganati.reglet.internal.xml.XNamespace;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates Excel number format codes to ODF data styles and back (ADR-0047 step 3). A code's sections become one
 * style each; the last section is the main style and the others are applied through {@code style:map} conditions, as
 * LibreOffice writes them: positive;negative becomes a negative main style with {@code value()>=0}, positive;
 * negative;zero a zero main style with {@code value()>0} and {@code value()<0}, explicit conditions such as
 * {@code [>=100]} stay conditions.
 */
final class OdsNumberFormat {
    static final String NUMBER_NAMESPACE = "urn:oasis:names:tc:opendocument:xmlns:datastyle:1.0";
    static final String STYLE_NAMESPACE = "urn:oasis:names:tc:opendocument:xmlns:style:1.0";
    static final String FO_NAMESPACE = "urn:oasis:names:tc:opendocument:xmlns:xsl-fo-compatible:1.0";

    private static final XNamespace N = XNamespace.get(NUMBER_NAMESPACE);
    private static final XNamespace S = XNamespace.get(STYLE_NAMESPACE);
    private static final XNamespace FO = XNamespace.get(FO_NAMESPACE);

    /** Excel's eight colour names (the others, {@code [Color12]}, have no fixed value), in this order for the reader. */
    private static final Map<String, String> COLORS = colors();

    private static final Pattern COLOR_TOKEN = Pattern.compile("\\[(?<color>Black|Blue|Cyan|Green|Magenta|Red|White|Yellow|Color[0-9]+)\\]", Pattern.CASE_INSENSITIVE);

    private static final Pattern CURRENCY_TOKEN = Pattern.compile("\\[\\$(?<symbol>[^\\]\\-]*)(?:-[0-9A-Fa-f]+)?\\]");

    /** The most digits a format code is read with: Excel's limit of decimal places. */
    private static final int MAX_DIGITS = 30;

    /** Data styles, or null and the reason when the code uses something ODF cannot show. */
    record Result(List<XElement> styles, String problem) {}

    private record Section(String kind, String problem) {}

    private OdsNumberFormat() {}

    private static Map<String, String> colors() {
        Map<String, String> colors = new LinkedHashMap<>();
        colors.put("Black", "#000000");
        colors.put("Blue", "#0000ff");
        colors.put("Cyan", "#00ffff");
        colors.put("Green", "#00ff00");
        colors.put("Magenta", "#ff00ff");
        colors.put("Red", "#ff0000");
        colors.put("White", "#ffffff");
        colors.put("Yellow", "#ffff00");
        return colors;
    }

    private static String colorHex(String name) {
        for (Map.Entry<String, String> entry : COLORS.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /**
     * The data styles of a format code: the main style last, named {@code name}, the others before it named
     * {@code {name}P0}, {@code {name}P1}. Null and the reason when the code uses something ODF cannot show.
     */
    static Result toDataStyles(String code, String name) {
        List<String> sections = new ArrayList<>(CellFormatter.sections(code));
        String problem = null;
        String lastSection = sections.get(sections.size() - 1);
        if (sections.size() == 4 || (sections.size() > 1 && lastSection.contains("@") && !lastSection.contains("\""))) {
            // The text section of "pos;neg;zero;text" has no ODF form beside number sections; the number sections stay.
            sections.remove(sections.size() - 1);
            problem = "a text section";
        }

        List<List<Token>> parsed = new ArrayList<>();
        List<String> conditions = new ArrayList<>();
        for (String section : sections) {
            List<Token> tokens = CellFormatter.tokens(section);
            parsed.add(tokens);
            conditions.add(tokens.stream().filter(token -> token.kind() == Kind.CONDITION).map(Token::value).findFirst().orElse(null));
        }

        List<String> maps = new ArrayList<>();
        if (conditions.stream().anyMatch(condition -> condition != null)) {
            for (String condition : conditions.subList(0, parsed.size() - 1)) {
                maps.add(condition == null ? "value()>=0" : "value()" + condition.replace("<>", "!="));
            }
        } else if (parsed.size() == 2) {
            maps.add("value()>=0");
        } else if (parsed.size() == 3) {
            maps.add("value()>0");
            maps.add("value()<0");
        }

        List<XElement> styles = new ArrayList<>();
        for (int index = 0; index < parsed.size(); index++) {
            boolean isMain = index == parsed.size() - 1;
            String styleName = isMain ? name : name + "P" + index;
            XElement[] style = new XElement[1];
            String sectionProblem = section(sections.get(index), parsed.get(index), styleName, style);
            if (style[0] == null) {
                return new Result(null, sectionProblem);
            }

            if (problem == null) {
                problem = sectionProblem;
            }
            if (!isMain) {
                style[0].setAttributeValue(S.name("volatile"), "true");
            } else {
                for (int map = 0; map < maps.size(); map++) {
                    style[0].add(new XElement(S.name("map"),
                        new XAttribute(S.name("condition"), maps.get(map)),
                        new XAttribute(S.name("apply-style-name"), name + "P" + map)));
                }
            }

            styles.add(style[0]);
        }

        return new Result(styles, problem);
    }

    /** Excel's short date (with a time when the value has one) in the order and separators of the reader's language. */
    static XElement defaultDate(String name, boolean withTime) {
        XElement style = new XElement(N.name("date-style"), new XAttribute(S.name("name"), name), new XAttribute(N.name("automatic-order"), "true"),
            part("month", false), text("/"), part("day", false), text("/"), part("year", true));
        if (withTime) {
            style.add(text(" "), part("hours", false), text(":"), part("minutes", true));
        }

        return style;
    }

    private static XElement part(String name, boolean isLong) {
        return isLong ? new XElement(N.name(name), new XAttribute(N.name("style"), "long")) : new XElement(N.name(name));
    }

    private static XElement text(String text) {
        return new XElement(N.name("text"), text);
    }

    /** One section as a style in {@code result[0]} (null when ODF cannot show it); returns the problem, if any. */
    private static String section(String raw, List<Token> tokens, String name, XElement[] result) {
        // A locale tag without a symbol ([$-409]) leaves an empty literal; it shows nothing.
        tokens = tokens.stream().filter(token -> token.kind() != Kind.LITERAL || !token.value().isEmpty()).toList();
        String problem = null;
        List<XElement> content = new ArrayList<>();
        // A colour or currency tag counts outside quotes only ("[Red]"0 is text).
        raw = unquoted(raw);
        Matcher color = COLOR_TOKEN.matcher(raw);
        if (color.find()) {
            String hex = colorHex(color.group("color"));
            if (hex != null) {
                content.add(new XElement(S.name("text-properties"), new XAttribute(FO.name("color"), hex)));
            } else {
                problem = "an indexed colour ([ColorN])";
            }
        }

        Section section;
        XAttribute[] overflow = new XAttribute[1];
        if (tokens.stream().anyMatch(token -> token.kind() == Kind.DATE || token.kind() == Kind.AM_PM)) {
            section = dateParts(tokens, content, overflow);
        } else if (tokens.stream().anyMatch(token -> token.kind() == Kind.TEXT)) {
            section = new Section("text-style", null);
            for (Token token : tokens) {
                if (token.kind() != Kind.CONDITION) {
                    content.add(token.kind() == Kind.TEXT ? new XElement(N.name("text-content")) : text(token.value()));
                }
            }
        } else {
            // Only a tag with a symbol is a currency; [$-409] alone is a locale.
            Matcher match = CURRENCY_TOKEN.matcher(raw);
            String currency = match.find() && !match.group("symbol").isEmpty() ? match.group("symbol") : null;
            section = numberParts(tokens, content, currency);
        }

        if (section.kind().isEmpty()) {
            return section.problem();
        }

        // Adjacent texts are one element, as ODF readers expect.
        List<XElement> merged = new ArrayList<>();
        XName textName = N.name("text");
        for (XElement element : content) {
            XElement last = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (element.name() == textName && last != null && last.name() == textName) {
                last.setValue(last.value() + element.value());
            } else {
                merged.add(element);
            }
        }

        result[0] = new XElement(N.name(section.kind()), new XAttribute(S.name("name"), name), overflow[0], merged);
        return problem != null ? problem : section.problem();
    }

    private static int indexOf(List<Token> tokens, int from, java.util.function.Predicate<Token> test) {
        for (int index = Math.max(0, from); index < tokens.size(); index++) {
            if (test.test(tokens.get(index))) {
                return index;
            }
        }
        return -1;
    }

    private static Section numberParts(List<Token> tokens, List<XElement> content, String currency) {
        String kind = currency != null ? "currency-style" : tokens.stream().anyMatch(token -> token.kind() == Kind.PERCENT) ? "percentage-style" : "number-style";
        tokens = tokens.stream().filter(token -> token.kind() != Kind.CONDITION).toList();
        if (tokens.stream().anyMatch(token -> token.kind() == Kind.GENERAL)) {
            for (Token token : tokens) {
                content.add(token.kind() == Kind.GENERAL ? new XElement(N.name("number"), new XAttribute(N.name("min-integer-digits"), "1")) : literal(token, currency));
            }

            return new Section(kind, null);
        }

        int first = indexOf(tokens, 0, token -> token.kind() == Kind.DIGITS);
        if (first < 0) {
            // Only text: an ODF number style shows it as it is.
            for (Token token : tokens) {
                content.add(literal(token, currency));
            }
            return new Section(kind, null);
        }

        int exponent = indexOf(tokens, 0, token -> token.kind() == Kind.EXPONENT);
        int slash = indexOf(tokens, first, token -> token.kind() == Kind.LITERAL && token.value().equals("/") && !token.quoted());
        int last;
        XElement number;
        String problem = null;
        if (exponent > first) {
            String mantissa = tokens.get(first).value();
            String exponentDigits = exponent + 1 < tokens.size() && tokens.get(exponent + 1).kind() == Kind.DIGITS ? tokens.get(exponent + 1).value() : "0";
            String[] split = split(mantissa);
            String integer = split[0];
            String decimals = split[1];
            if (placeholders(integer) > 1 && integer.contains("#")) {
                return new Section("", "engineering notation (##0.0E+0)");
            }

            number = new XElement(N.name("scientific-number"),
                new XAttribute(N.name("decimal-places"), Integer.toString(placeholders(decimals))),
                new XAttribute(N.name("min-decimal-places"), Integer.toString(count(decimals, '0'))),
                new XAttribute(N.name("min-integer-digits"), Integer.toString(count(integer, '0'))),
                new XAttribute(N.name("min-exponent-digits"), Integer.toString(count(exponentDigits, '0'))));
            if (tokens.get(exponent).value().charAt(1) == '-') {
                number.setAttributeValue(N.name("forced-exponent-sign"), "false");
            }

            last = exponent + 1 < tokens.size() && tokens.get(exponent + 1).kind() == Kind.DIGITS ? exponent + 1 : exponent;
        } else if (slash > first && slash + 1 < tokens.size()) {
            // "# ?/?", "?/?", "# ?/8": the whole part is the Digits token before a space, if any.
            int numerator = tokens.get(slash - 1).kind() == Kind.DIGITS ? slash - 1 : -1;
            if (numerator < 0) {
                return new Section("", "a fraction without a numerator");
            }

            String whole = numerator > first ? tokens.get(first).value() : null;
            Token denominator = tokens.get(slash + 1);
            if (tokens.get(numerator).value().contains("0") || (denominator.kind() == Kind.DIGITS && denominator.value().contains("0"))) {
                // ODF has no way to pad a numerator or denominator with zeros (0/0); ? and # are the same there.
                return new Section("", "a fraction padded with zeros");
            }

            number = new XElement(N.name("fraction"),
                new XAttribute(N.name("min-integer-digits"), whole == null ? "0" : Integer.toString(count(whole, '0'))),
                new XAttribute(N.name("min-numerator-digits"), Integer.toString(placeholders(tokens.get(numerator).value()))));
            int fixedDenominator = parseDigits(denominator.value());
            if (denominator.kind() == Kind.DIGITS) {
                number.setAttributeValue(N.name("min-denominator-digits"), Integer.toString(placeholders(denominator.value())));
            } else if (fixedDenominator > 0) {
                number.setAttributeValue(N.name("min-denominator-digits"), Integer.toString(denominator.value().length()));
                number.setAttributeValue(N.name("denominator-value"), Integer.toString(fixedDenominator));
            } else {
                return new Section("", "a fraction with this denominator");
            }

            if (whole == null) {
                // Without a whole part every value is a fraction (7/4, not 1 3/4).
                number.setAttributeValue(N.name("min-integer-digits"), null);
            }

            last = slash + 1;
        } else {
            // Literals between digit runs ("000-00-0000") are embedded texts counted from the right of the integer part.
            last = -1;
            for (int index = tokens.size() - 1; index >= 0 && last < 0; index--) {
                if (tokens.get(index).kind() == Kind.DIGITS) {
                    last = index;
                }
            }
            StringBuilder pattern = new StringBuilder();
            List<Object[]> embedded = new ArrayList<>();
            for (int index = first; index <= last; index++) {
                Token token = tokens.get(index);
                if (token.kind() == Kind.DIGITS) {
                    pattern.append(token.value());
                } else if (token.kind() == Kind.LITERAL) {
                    embedded.add(new Object[] {placeholders(pattern.toString()), token.value()});
                } else {
                    problem = "a percent sign between digits";
                }
            }

            String digits = pattern.toString();
            String trimmed = digits.replaceFirst(",+$", "");
            int scale = digits.length() - trimmed.length();
            digits = trimmed;
            String[] split = split(digits);
            String integer = split[0];
            String decimals = split[1];
            if (decimals.contains(".")) {
                return new Section("", "a second decimal point");
            }

            // "0." shows the reader's decimal separator without decimals, which ODF cannot (a text "." would stay a dot).
            if (digits.endsWith(".")) {
                return new Section("", "a decimal point without decimals");
            }
            int integerPlaces = placeholders(integer);
            number = new XElement(N.name("number"),
                new XAttribute(N.name("decimal-places"), Integer.toString(placeholders(decimals))),
                new XAttribute(N.name("min-decimal-places"), Integer.toString(count(decimals, '0'))),
                new XAttribute(N.name("min-integer-digits"), Integer.toString(count(integer, '0'))));
            if (integer.contains(",")) {
                number.setAttributeValue(N.name("grouping"), "true");
            }

            if (scale > 0) {
                number.setAttributeValue(N.name("display-factor"), NetFormat.roundTrip(Math.pow(1000, scale)));
            }

            for (Object[] text : embedded) {
                int after = (Integer) text[0];
                if (after >= integerPlaces || after == 0) {
                    return new Section("", "text between decimal digits");
                }

                number.add(new XElement(N.name("embedded-text"), new XAttribute(N.name("position"), Integer.toString(integerPlaces - after)), text[1]));
            }
        }

        for (int index = 0; index < first; index++) {
            content.add(literal(tokens.get(index), currency));
        }
        content.add(number);
        for (int index = last + 1; index < tokens.size(); index++) {
            content.add(literal(tokens.get(index), currency));
        }
        return new Section(kind, problem);
    }

    /** Digits only (C# int.TryParse with NumberStyles.None); -1 when it is none or overflows. */
    private static int parseDigits(String text) {
        if (text.isEmpty() || text.length() > 9 || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return -1;
        }
        return Integer.parseInt(text);
    }

    /** The section without quoted texts and escaped characters. */
    private static String unquoted(String section) {
        StringBuilder bare = new StringBuilder(section.length());
        for (int index = 0; index < section.length(); index++) {
            if (section.charAt(index) == '"') {
                int close = section.indexOf('"', index + 1);
                index = close < 0 ? section.length() : close;
            } else if (section.charAt(index) == '\\') {
                index++;
            } else {
                bare.append(section.charAt(index));
            }
        }

        return bare.toString();
    }

    private static XElement literal(Token token, String currency) {
        return token.kind() == Kind.LITERAL && currency != null && token.value().equals(currency)
            ? new XElement(N.name("currency-symbol"), token.value())
            : text(token.kind() == Kind.PERCENT ? "%" : token.value());
    }

    private static String[] split(String digits) {
        int dot = digits.indexOf('.');
        return dot < 0 ? new String[] {digits, ""} : new String[] {digits.substring(0, dot), digits.substring(dot + 1)};
    }

    private static boolean isPlaceholder(int c) {
        return c == '0' || c == '#' || c == '?';
    }

    private static int placeholders(String text) {
        return (int) text.chars().filter(OdsNumberFormat::isPlaceholder).count();
    }

    private static int count(String text, char c) {
        return (int) text.chars().filter(x -> x == c).count();
    }

    private static Section dateParts(List<Token> tokens, List<XElement> content, XAttribute[] overflow) {
        String problem = null;
        boolean isDate = false;
        for (int index = 0; index < tokens.size(); index++) {
            Token token = tokens.get(index);
            switch (token.kind()) {
                case DATE -> {
                    String value = token.value();
                    boolean elapsed = value.charAt(0) == '[';
                    if (elapsed) {
                        value = value.substring(1, value.length() - 1);
                        overflow[0] = new XAttribute(N.name("truncate-on-overflow"), "false");
                    }

                    char letter = Character.toLowerCase(value.charAt(0));
                    boolean isLong = value.length() > 1;
                    if (letter == 'y') {
                        isDate = true;
                        content.add(part("year", value.length() > 2));
                    } else if (letter == 'd' && value.length() > 2) {
                        isDate = true;
                        content.add(part("day-of-week", value.length() > 3));
                    } else if (letter == 'd') {
                        isDate = true;
                        content.add(part("day", isLong));
                    } else if (letter == 'm' && (elapsed || CellFormatter.isMinute(tokens, index))) {
                        content.add(part("minutes", isLong));
                    } else if (letter == 'm') {
                        isDate = true;
                        XElement month = part("month", value.length() == 2 || value.length() == 4);
                        if (value.length() >= 3) {
                            month.add(new XAttribute(N.name("textual"), "true"));
                            if (value.length() == 5) {
                                problem = "the first letter of the month (mmmmm)";
                            }
                        }

                        content.add(month);
                    } else if (letter == 'h') {
                        content.add(part("hours", isLong));
                    } else if (letter == 's') {
                        XElement seconds = part("seconds", isLong);
                        if (index + 1 < tokens.size() && tokens.get(index + 1).kind() == Kind.DIGITS && tokens.get(index + 1).value().startsWith(".")
                                && placeholders(tokens.get(index + 1).value()) > 0) {
                            seconds.add(new XAttribute(N.name("decimal-places"), Integer.toString(placeholders(tokens.get(index + 1).value()))));
                            index++;
                        }

                        content.add(seconds);
                    }
                }
                case AM_PM -> content.add(new XElement(N.name("am-pm")));
                case LITERAL -> content.add(text(token.value()));
                case CONDITION -> {
                }
                default -> {
                    if (token.kind() == Kind.DIGITS && placeholders(token.value()) == 0) {
                        // "dd.mm.yyyy": the tokenizer reads the dots as digit characters; in a date they are separators.
                        content.add(text(token.value()));
                    } else {
                        return new Section("", "digits or text in a date format");
                    }
                }
            }
        }

        return new Section(isDate ? "date-style" : "time-style", problem);
    }

    /**
     * A data style as an Excel format code (for the reader), its {@code style:map} targets looked up by name. Null when
     * the style is no data style.
     */
    static String toExcel(XElement style, Function<String, XElement> lookup) {
        List<XElement> maps = style.elements(S.name("map"));
        List<String> sections = new ArrayList<>();
        List<String> conditions = maps.stream().map(map -> orEmpty(map.attributeValue(S.name("condition")))).toList();
        boolean standard = conditions.equals(List.of("value()>=0")) || conditions.equals(List.of("value()>0", "value()<0"));
        for (XElement map : maps) {
            XElement target = lookup.apply(orEmpty(map.attributeValue(S.name("apply-style-name"))));
            if (target == null) {
                return null;
            }

            String condition = orEmpty(map.attributeValue(S.name("condition")));
            String prefix = standard || !condition.startsWith("value()")
                ? ""
                : "[" + condition.substring("value()".length()).replace("!=", "<>") + "]";
            sections.add(prefix + sectionCode(target));
        }

        sections.add(sectionCode(style));
        return String.join(";", sections);
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String sectionCode(XElement style) {
        StringBuilder code = new StringBuilder();
        XElement properties = style.element(S.name("text-properties"));
        String hex = properties == null ? null : properties.attributeValue(FO.name("color"));
        if (hex != null) {
            for (Map.Entry<String, String> entry : COLORS.entrySet()) {
                if (entry.getValue().equalsIgnoreCase(hex)) {
                    code.append('[').append(entry.getKey()).append(']');
                    break;
                }
            }
        }

        boolean isPercent = style.name() == N.name("percentage-style");
        boolean percentShown = false;
        boolean elapsedShown = false;
        boolean isDate = style.name() == N.name("date-style") || style.name() == N.name("time-style");
        for (XElement element : style.elements()) {
            if (element.name().namespace() != N) {
                continue;
            }
            switch (element.name().localName()) {
                case "text" -> {
                    // The first percent sign of a percentage style is Excel's ×100, also inside a longer text (" %").
                    String value = element.value();
                    int percent = isPercent && !percentShown ? value.indexOf('%') : -1;
                    if (percent >= 0) {
                        code.append(quote(value.substring(0, percent), isDate)).append('%').append(quote(value.substring(percent + 1), isDate));
                        percentShown = true;
                    } else {
                        code.append(quote(value, isDate));
                    }
                }
                case "currency-symbol" -> code.append("[$").append(element.value()).append(']');
                case "text-content" -> code.append('@');
                case "number" -> code.append(numberCode(element));
                case "scientific-number" -> code.append(integer(element, false)).append(decimals(element))
                    .append("false".equals(element.attributeValue(N.name("forced-exponent-sign"))) ? "E-" : "E+")
                    .append("0".repeat(Math.max(1, integer(element, "min-exponent-digits"))));
                case "fraction" -> {
                    if (element.attribute(N.name("min-integer-digits")) != null) {
                        code.append(integer(element, "min-integer-digits") > 0 ? "0" : "#").append(' ');
                    }

                    code.append("?".repeat(Math.max(1, integer(element, "min-numerator-digits")))).append('/');
                    String denominator = element.attributeValue(N.name("denominator-value"));
                    code.append(denominator != null ? denominator : "?".repeat(Math.max(1, integer(element, "min-denominator-digits"))));
                }
                case "year" -> code.append(isLong(element) ? "yyyy" : "yy");
                case "month" -> code.append("true".equals(element.attributeValue(N.name("textual")))
                    ? (isLong(element) ? "mmmm" : "mmm") : (isLong(element) ? "mm" : "m"));
                case "day" -> code.append(isLong(element) ? "dd" : "d");
                case "day-of-week" -> code.append(isLong(element) ? "dddd" : "ddd");
                case "hours", "minutes", "seconds" -> {
                    char letter = element.name().localName().charAt(0);
                    String unit = String.valueOf(letter).repeat(isLong(element) ? 2 : 1);
                    // Only the first unit of an elapsed time is bracketed ([h]:mm); a colour's bracket does not count.
                    boolean elapsed = "false".equals(style.attributeValue(N.name("truncate-on-overflow"))) && !elapsedShown;
                    elapsedShown = true;
                    code.append(elapsed ? "[" + unit + "]" : unit);
                    int places = integer(element, "decimal-places");
                    if (letter == 's' && places > 0) {
                        code.append('.').append("0".repeat(places));
                    }
                }
                case "am-pm" -> code.append("AM/PM");
                default -> {
                }
            }
        }

        return code.toString();
    }

    private static String numberCode(XElement number) {
        // Without decimal places the number shows as many as it needs: LibreOffice's standard format, Excel's General.
        if (number.attribute(N.name("decimal-places")) == null && !number.hasElements() && number.attribute(N.name("grouping")) == null) {
            return "General";
        }

        String integer = integer(number, "true".equals(number.attributeValue(N.name("grouping"))));
        List<XElement> texts = number.elements(N.name("embedded-text"));
        if (!texts.isEmpty()) {
            // A text needs as many placeholders to its right as its position, and one to its left.
            int needed = texts.stream().mapToInt(text -> integer(text, "position")).max().getAsInt() + 1;
            int placeholders = placeholders(integer);
            if (placeholders < needed) {
                integer = "#".repeat(needed - placeholders) + integer;
            }
        }

        List<XElement> ordered = new ArrayList<>(texts);
        ordered.sort(Comparator.comparingInt((XElement text) -> integer(text, "position")).reversed());
        for (XElement text : ordered) {
            int position = integer(text, "position");
            int placeholders = 0;
            for (int index = integer.length() - 1; index >= 0; index--) {
                if (isPlaceholder(integer.charAt(index)) && ++placeholders == position) {
                    integer = integer.substring(0, index) + quote(text.value(), false) + integer.substring(index);
                    break;
                }
            }
        }

        Double parsed = NetFormat.tryParseDouble(number.attributeValue(N.name("display-factor")));
        double factor = parsed != null ? parsed : 1;
        // At most MAX_DIGITS commas: an infinite factor would ask for 2^31 of them.
        int commas = factor > 1 ? (int) Math.min(NetMath.round(Math.log10(factor) / 3), MAX_DIGITS) : 0;
        return integer + decimals(number) + ",".repeat(commas);
    }

    private static String integer(XElement number, boolean grouping) {
        int zeros = integer(number, "min-integer-digits");
        if (!grouping) {
            return zeros == 0 ? "#" : "0".repeat(zeros);
        }

        String digits = "#".repeat(Math.max(0, 4 - zeros)) + "0".repeat(zeros);
        StringBuilder grouped = new StringBuilder();
        for (int index = 0; index < digits.length(); index++) {
            if (index > 0 && (digits.length() - index) % 3 == 0) {
                grouped.append(',');
            }

            grouped.append(digits.charAt(index));
        }

        return grouped.toString();
    }

    private static String decimals(XElement number) {
        int places = integer(number, "decimal-places");
        int minimum = number.attribute(N.name("min-decimal-places")) == null ? places : integer(number, "min-decimal-places");
        return places == 0 ? "" : "." + "0".repeat(minimum) + "#".repeat(Math.max(0, places - minimum));
    }

    /** A count of a data style (digits, decimals, a position), at most {@link #MAX_DIGITS} as in Excel. */
    private static int integer(XElement element, String attribute) {
        String text = element.attributeValue(N.name(attribute));
        if (text == null || text.isEmpty() || !text.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return 0;
        }
        // int.TryParse fails on overflow: a count beyond int is no count.
        String digits = text.replaceFirst("^0+(?=.)", "");
        return digits.length() > 10 || Long.parseLong(digits) > Integer.MAX_VALUE ? 0 : Math.min(Integer.parseInt(digits), MAX_DIGITS);
    }

    private static boolean isLong(XElement element) {
        return "long".equals(element.attributeValue(N.name("style")));
    }

    /**
     * A literal in a format code: common separators bare, anything else in quotes. In a number format a dot, comma or
     * slash would be a decimal point, grouping or fraction, so they are quoted there; a quote is escaped with a backslash.
     */
    private static String quote(String text, boolean isDate) {
        if (text.chars().allMatch(c -> c == ' ' || c == '-' || c == ':' || c == '(' || c == ')' || c == '+' || c == '$' || c == '€' || c == '£'
                || (isDate && (c == '.' || c == ',' || c == '/')))) {
            return text;
        }

        if (text.contains("\"")) {
            StringBuilder escaped = new StringBuilder();
            for (int index = 0; index < text.length(); index++) {
                escaped.append('\\').append(text.charAt(index));
            }
            return escaped.toString();
        }
        return "\"" + text + "\"";
    }
}
