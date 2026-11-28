package com.maganati.reglet.validation;

import com.maganati.reglet.internal.NetChar;
import com.maganati.reglet.internal.NetFormat;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * A datatype of a RELAX NG schema: the built-in {@code string} and {@code token}, and the XML Schema datatypes the ODF
 * schemas use, with the facets {@code pattern}, {@code length}, {@code minLength}, {@code maxLength} and the numeric
 * bounds. shortcut: ID uniqueness and IDREF targets are not checked (RELAX NG DTD compatibility); add it when needed.
 * shortcut: the regular expressions run without the original's one-second timeout; they come from the embedded
 * schemas, which have no pathological patterns.
 */
final class Datatype {
    private static final String XSD_LIBRARY = "http://www.w3.org/2001/XMLSchema-datatypes";
    private static final Map<String, Pattern> REGEXES = new HashMap<>();

    // UNIX_LINES: '.', '^' and '$' know only \n as a line end, as in .NET.
    private static final Pattern NC_NAME = regex("^[\\p{L}_][\\p{L}\\p{Nd}\\p{Mn}\\p{Mc}\\p{Pc}\\p{Lm}._\\-·]*$");
    private static final Pattern LANGUAGE = regex("^[a-zA-Z]{1,8}(-[a-zA-Z0-9]{1,8})*$");
    private static final Pattern INTEGER = regex("^[+-]?[0-9]+$");
    private static final Pattern DECIMAL = regex("^[+-]?([0-9]+(\\.[0-9]*)?|\\.[0-9]+)$");
    private static final Pattern DATE = regex("^-?[0-9]{4,}-[0-9]{2}-[0-9]{2}(Z|[+-][0-9]{2}:[0-9]{2})?$");
    private static final Pattern TIME = regex("^[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?(Z|[+-][0-9]{2}:[0-9]{2})?$");
    private static final Pattern DATE_TIME = regex("^-?[0-9]{4,}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?(Z|[+-][0-9]{2}:[0-9]{2})?$");
    private static final Pattern DURATION = regex("^-?P(?=[0-9T])([0-9]+Y)?([0-9]+M)?([0-9]+D)?(T(?=[0-9])([0-9]+H)?([0-9]+M)?([0-9]+(\\.[0-9]+)?S)?)?$");

    private final String type;
    private final List<String[]> parameters;
    private final Pattern[] patterns;
    private final String key;

    private Datatype(String library, String type, List<String[]> parameters) {
        this.type = library.equals(XSD_LIBRARY) ? type : type.equals("string") ? "builtin-string" : "builtin-token";
        this.parameters = parameters;
        patterns = parameters.stream().filter(parameter -> parameter[0].equals("pattern")).map(parameter -> pattern(parameter[1])).toArray(Pattern[]::new);
        key = this.type + "|" + parameters.stream().map(parameter -> parameter[0] + "=" + parameter[1]).collect(Collectors.joining("|"));
    }

    private static Pattern regex(String expression) {
        return Pattern.compile(expression, Pattern.UNIX_LINES);
    }

    private static boolean matches(Pattern pattern, String text) {
        return pattern.matcher(text).find();
    }

    /** A key equal for equal datatypes (type and parameters). */
    String key() {
        return key;
    }

    /** @throws UnsupportedOperationException the library or type is not supported */
    static Datatype create(String library, String type, List<String[]> parameters) {
        if (!(library.isEmpty() || library.equals(XSD_LIBRARY)) || (library.isEmpty() && !(type.equals("string") || type.equals("token")))) {
            throw new UnsupportedOperationException("The datatype " + library + "#" + type + " is not supported.");
        }
        return new Datatype(library, type, parameters);
    }

    /** Whether the value is in the lexical space (and within the facets). */
    boolean allows(String value) {
        String text = type.equals("string") || type.equals("builtin-string") ? value : collapse(value);
        if (!lexical(text)) {
            return false;
        }
        for (Pattern regex : patterns) {
            if (!matches(regex, text)) {
                return false;
            }
        }
        for (String[] parameter : parameters) {
            boolean ok = switch (parameter[0]) {
                case "length" -> text.length() == integer(parameter[1]);
                case "minLength" -> text.length() >= integer(parameter[1]);
                case "maxLength" -> text.length() <= integer(parameter[1]);
                case "minInclusive" -> number(text) >= number(parameter[1]);
                case "maxInclusive" -> number(text) <= number(parameter[1]);
                case "minExclusive" -> number(text) > number(parameter[1]);
                case "maxExclusive" -> number(text) < number(parameter[1]);
                default -> true;
            };
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /** Whether a value equals the schema's value, compared in this datatype's value space. */
    boolean equal(String schemaValue, String value) {
        return switch (type) {
            case "string", "builtin-string" -> schemaValue.equals(value);
            case "double", "decimal", "integer", "nonNegativeInteger", "positiveInteger" ->
                allows(value) && number(collapse(value)) == number(collapse(schemaValue));
            default -> collapse(schemaValue).equals(collapse(value));
        };
    }

    private boolean lexical(String text) {
        return switch (type) {
            case "string", "builtin-string", "builtin-token", "token", "anyURI" -> true;
            case "NCName", "ID", "IDREF" -> matches(NC_NAME, text);
            case "IDREFS" -> !text.isEmpty() && Arrays.stream(text.split(" ", -1)).allMatch(item -> matches(NC_NAME, item));
            case "QName" -> {
                String[] parts = text.split(":", -1);
                yield (parts.length == 1 || parts.length == 2) && Arrays.stream(parts).allMatch(item -> matches(NC_NAME, item));
            }
            case "language" -> matches(LANGUAGE, text);
            case "integer" -> matches(INTEGER, text);
            case "nonNegativeInteger" -> matches(INTEGER, text) && number(text) >= 0;
            case "positiveInteger" -> matches(INTEGER, text) && number(text) > 0;
            case "decimal" -> matches(DECIMAL, text);
            case "double" -> text.equals("INF") || text.equals("-INF") || text.equals("NaN") || (NetFormat.tryParseDouble(text) != null && !text.contains(","));
            case "boolean" -> text.equals("true") || text.equals("false") || text.equals("1") || text.equals("0");
            case "date" -> matches(DATE, text);
            case "time" -> matches(TIME, text);
            case "dateTime" -> matches(DATE_TIME, text);
            case "duration" -> matches(DURATION, text);
            case "base64Binary" -> isBase64(text);
            case "hexBinary" -> text.length() % 2 == 0 && text.chars().allMatch(c -> (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F'));
            default -> throw new UnsupportedOperationException("The XML Schema datatype " + type + " is not supported.");
        };
    }

    private static boolean isBase64(String text) {
        StringBuilder compact = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            if (!NetChar.isWhiteSpace(text.charAt(index))) {
                compact.append(text.charAt(index));
            }
        }
        if (compact.length() % 4 != 0) {
            return false;
        }
        try {
            Base64.getDecoder().decode(compact.toString());
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static double number(String text) {
        if (text.equals("INF")) {
            return Double.POSITIVE_INFINITY;
        }
        if (text.equals("-INF")) {
            return Double.NEGATIVE_INFINITY;
        }
        Double value = NetFormat.tryParseDouble(text);
        return value != null ? value : Double.NaN;
    }

    private static int integer(String text) {
        Integer value = NetFormat.tryParseInt(text);
        return value != null ? value : 0;
    }

    /** {@code string.Join(' ', value.Split([' ', '\t', '\n', '\r'], RemoveEmptyEntries))}. */
    static String collapse(String value) {
        return Arrays.stream(value.split("[ \t\n\r]+")).filter(item -> !item.isEmpty()).collect(Collectors.joining(" "));
    }

    /**
     * An XML Schema regular expression as a Java one: the whole value must match, {@code ^} and {@code $} are literals,
     * {@code \i}/{@code \c} (XML name start and name characters) become classes, and class subtraction
     * {@code [a-[b]]} becomes {@code [a&&[^b]]}.
     */
    private static Pattern pattern(String expression) {
        synchronized (REGEXES) {
            Pattern cached = REGEXES.get(expression);
            if (cached != null) {
                return cached;
            }
            String nameStart = "_:A-Za-z\u00C0-\u00D6\u00D8-\u00F6\u00F8-\u02FF\u0370-\u037D\u037F-\u1FFF\u200C-\u200D\u2070-\u218F\u2C00-\u2FEF"
                    + "\u3001-\uD7FF\uF900-\uFDCF\uFDF0-\uFFFD";
            String nameChar = nameStart + "\\-.0-9\u00B7\u0300-\u036F\u203F-\u2040";
            StringBuilder builder = new StringBuilder("^(?:");
            int inClass = 0;
            for (int index = 0; index < expression.length(); index++) {
                char character = expression.charAt(index);
                if (character == '\\' && index + 1 < expression.length()) {
                    char next = expression.charAt(++index);
                    builder.append(switch (next) {
                        case 'i' -> inClass > 0 ? nameStart : "[" + nameStart + "]";
                        case 'I' -> {
                            if (inClass > 0) {
                                throw new UnsupportedOperationException("\\I inside a class");
                            }
                            yield "[^" + nameStart + "]";
                        }
                        case 'c' -> inClass > 0 ? nameChar : "[" + nameChar + "]";
                        case 'C' -> {
                            if (inClass > 0) {
                                throw new UnsupportedOperationException("\\C inside a class");
                            }
                            yield "[^" + nameChar + "]";
                        }
                        default -> "\\" + next;
                    });
                    continue;
                }
                if (character == '[') {
                    inClass++;
                } else if (character == ']' && inClass > 0) {
                    inClass--;
                } else if (inClass > 0 && character == '-' && index + 1 < expression.length() && expression.charAt(index + 1) == '[') {
                    builder.append("&&[^");
                    index++;
                    inClass++;
                    continue;
                } else if (inClass == 0 && (character == '^' || character == '$')) {
                    builder.append('\\');
                }
                builder.append(character);
            }
            builder.append(")$");
            Pattern regex = regex(builder.toString());
            REGEXES.put(expression, regex);
            return regex;
        }
    }
}
