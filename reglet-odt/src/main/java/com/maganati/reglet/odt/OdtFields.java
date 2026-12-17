package com.maganati.reglet.odt;

import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.internal.xml.XNamespace;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * General fields that ODF can express (OF-C02): {@code SEQ} → {@code text:sequence}, {@code REF} →
 * {@code text:bookmark-ref} (text, paragraph number, above/below), {@code TITLE}/{@code SUBJECT}/{@code AUTHOR}/{@code KEYWORDS}/{@code FILENAME} →
 * the document information fields, {@code PAGE}/{@code NUMPAGES} → page number and count. Other fields and switches
 * ODF cannot express keep only their result as text; the writer reports that.
 */
final class OdtFields {
    private OdtFields() {}

    /** An attribute of a field element. */
    record FieldAttribute(String namespace, String prefix, String name, String value) {}

    /** An ODF field element: local name in the text namespace, attributes, sequence name. */
    record Mapping(String localName, List<FieldAttribute> attributes, String sequence) {
        Mapping(String localName, List<FieldAttribute> attributes) {
            this(localName, attributes, null);
        }
    }

    private static final XNamespace TEXT = XNamespace.get(OdtNamespaces.TEXT);
    private static final XNamespace STYLE = XNamespace.get(OdtNamespaces.STYLE);

    /**
     * The REF switches ODF expresses as a reference format: the paragraph number in relative context (\r), without its
     * superior levels (\n), in full context (\w), and above/below (\p).
     */
    private static final Map<String, String> REFERENCE_FORMATS = Map.of(
            "\\r", "number",
            "\\n", "number-no-superior",
            "\\w", "number-all-superior",
            "\\p", "direction");

    private static final Map<String, String> INFO_FIELDS = Map.of(
            "TITLE", "title",
            "SUBJECT", "subject",
            "AUTHOR", "initial-creator",
            "KEYWORDS", "keywords",
            "FILENAME", "file-name",
            "PAGE", "page-number",
            "NUMPAGES", "page-count");

    private static FieldAttribute text(String name, String value) {
        return new FieldAttribute(OdtNamespaces.TEXT, "text", name, value);
    }

    /** The document information element for a built-in property name (DOCPROPERTY), or null. */
    static String infoElementOf(String propertyName) {
        return switch (propertyName.toUpperCase(Locale.ROOT)) {
            case "TITLE" -> "title";
            case "SUBJECT" -> "subject";
            case "AUTHOR" -> "initial-creator";
            case "KEYWORDS" -> "keywords";
            default -> null;
        };
    }

    /** The ODF element for a field code, or null if ODF has none. */
    static Mapping map(String instruction) {
        List<String> tokens = new ArrayList<>(Arrays.stream(instruction.split("[ \\t]")).filter(token -> !token.isEmpty()).toList());

        // \* MERGEFORMAT only keeps Word's formatting of the result; it does not change the value.
        for (int index = tokens.size() - 2; index >= 0; index--) {
            if (index + 1 < tokens.size() && tokens.get(index).equals("\\*") && tokens.get(index + 1).equalsIgnoreCase("MERGEFORMAT")) {
                tokens.subList(index, index + 2).clear();
            }
        }

        if (tokens.isEmpty()) {
            return null;
        }

        String command = tokens.get(0).toUpperCase(Locale.ROOT);
        String info = INFO_FIELDS.get(command);
        if (info != null && tokens.size() == 1) {
            return switch (command) {
                case "FILENAME" -> new Mapping(info, List.of(text("display", "name-and-extension")));
                case "PAGE" -> new Mapping(info, List.of(text("select-page", "current")));
                // LibreOffice shows meta:initial-creator only with a creation date; fixed keeps the written text.
                case "AUTHOR" -> new Mapping(info, List.of(text("fixed", "true")));
                default -> new Mapping(info, List.of());
            };
        }

        if (command.equals("REF") && tokens.size() >= 2) {
            // At most one switch that names what is shown (the paragraph number, above/below); \h is the link.
            List<String> shown = tokens.subList(2, tokens.size()).stream().filter(token -> !token.equals("\\h")).toList();
            String format = shown.isEmpty() ? "text" : shown.size() == 1 ? REFERENCE_FORMATS.get(shown.get(0)) : null;
            if (format != null) {
                return new Mapping("bookmark-ref", List.of(text("reference-format", format), text("ref-name", tokens.get(1))));
            }
        }

        if (command.equals("SEQ") && tokens.size() >= 2 && isSequenceName(tokens.get(1))) {
            String format = "1";
            List<String> rest = tokens.subList(2, tokens.size());
            if (rest.size() == 2 && rest.get(0).equals("\\*")) {
                format = switch (rest.get(1)) {
                    case "ARABIC" -> "1";
                    case "ROMAN" -> "I";
                    case "roman" -> "i";
                    case "ALPHABETIC" -> "A";
                    case "alphabetic" -> "a";
                    default -> "";
                };
                if (format.isEmpty()) {
                    return null;
                }
            } else if (!rest.isEmpty()) {
                // \r (restart), \c (repeat), \h (hidden) have no ODF counterpart here.
                return null;
            }

            String name = tokens.get(1);
            return new Mapping("sequence", List.of(text("name", name), text("formula", "ooow:" + name + "+1"),
                    new FieldAttribute(OdtNamespaces.STYLE, "style", "num-format", format)), name);
        }

        return null;
    }

    /** The field code for an ODF field element, or null if it is not a general field. */
    static String instructionOf(XElement element) {
        if (!element.name().namespace().equals(TEXT)) {
            return null;
        }

        switch (element.name().localName()) {
            case "sequence": {
                String name = element.attributeValue(TEXT.name("name"));
                if (name == null || name.isEmpty()) {
                    return null;
                }
                String format = element.attributeValue(STYLE.name("num-format"));
                String picture = format == null ? "ARABIC" : switch (format) {
                    case "I" -> "ROMAN";
                    case "i" -> "roman";
                    case "A" -> "ALPHABETIC";
                    case "a" -> "alphabetic";
                    default -> "ARABIC";
                };
                return "SEQ " + name + " \\* " + picture;
            }
            case "bookmark-ref": {
                String reference = element.attributeValue(TEXT.name("ref-name"));
                String format = element.attributeValue(TEXT.name("reference-format"));
                if (reference == null || reference.isEmpty()) {
                    return null;
                }
                if ("text".equals(format)) {
                    return "REF " + reference + " \\h";
                }
                // (the page format is a PageRefField; chapter, caption and value have no Word switch)
                for (Map.Entry<String, String> pair : REFERENCE_FORMATS.entrySet()) {
                    if (pair.getValue().equals(format)) {
                        return "REF " + reference + " " + pair.getKey() + " \\h";
                    }
                }
                return null;
            }
            case "title":
                return "TITLE";
            case "subject":
                return "SUBJECT";
            case "initial-creator":
                return "AUTHOR";
            case "keywords":
                return "KEYWORDS";
            case "file-name":
                return "FILENAME";
            default:
                return null;
        }
    }

    /** Sequence names must be valid ODF variable names (letters, digits, underscore). */
    private static boolean isSequenceName(String name) {
        return !name.isEmpty() && Character.isLetter(name.charAt(0))
                && name.chars().allMatch(character -> Character.isLetterOrDigit(character) || character == '_');
    }
}
