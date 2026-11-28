package com.maganati.reglet.facade;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A minimal JSON reader for the mail merge: an array of objects with scalar values. The library uses no serialization
 * library (zero dependency), so the reader is written by hand.
 */
final class MergeJsonReader {
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");
    private static final String MALFORMED = "The JSON data source is not well formed.";
    private static final String NOT_ARRAY = "The JSON data source must be an array of objects.";

    private final String text;
    private int index;

    private MergeJsonReader(String text) {
        this.text = text;
    }

    /**
     * Reads the rows of a JSON array of objects. A value that is not a string is written as text (a number as it stands, a
     * boolean as "true"/"false"), null stays null.
     */
    static List<Map<String, String>> readRows(String text) throws IOException {
        MergeJsonReader reader = new MergeJsonReader(text);
        List<Map<String, String>> rows = reader.readArray();
        reader.skipWhitespace();
        if (reader.index != text.length()) {
            throw new IOException(MALFORMED);
        }
        return rows;
    }

    private List<Map<String, String>> readArray() throws IOException {
        skipWhitespace();
        if (peek() != '[') {
            throw new IOException(NOT_ARRAY);
        }
        index++;
        List<Map<String, String>> rows = new ArrayList<>();
        skipWhitespace();
        if (peek() == ']') {
            index++;
            return rows;
        }
        while (true) {
            rows.add(readObject());
            skipWhitespace();
            char next = peek();
            if (next == ',') {
                index++;
            } else if (next == ']') {
                index++;
                return rows;
            } else {
                throw new IOException(MALFORMED);
            }
        }
    }

    private Map<String, String> readObject() throws IOException {
        skipWhitespace();
        if (peek() != '{') {
            throw new IOException(NOT_ARRAY);
        }
        index++;
        Map<String, String> row = MergeDataSource.newRow();
        skipWhitespace();
        if (peek() == '}') {
            index++;
            return Collections.unmodifiableMap(row);
        }
        while (true) {
            skipWhitespace();
            String name = readString();
            skipWhitespace();
            if (peek() != ':') {
                throw new IOException(MALFORMED);
            }
            index++;
            skipWhitespace();
            row.put(name, readValue());
            skipWhitespace();
            char next = peek();
            if (next == ',') {
                index++;
            } else if (next == '}') {
                index++;
                return Collections.unmodifiableMap(row);
            } else {
                throw new IOException(MALFORMED);
            }
        }
    }

    /** Reads a value; a nested object or array is kept as text. */
    private String readValue() throws IOException {
        return switch (peek()) {
            case '"' -> readString();
            case '{', '[' -> readComposite();
            default -> readLiteral();
        };
    }

    /** Reads a number, a boolean or null. */
    private String readLiteral() throws IOException {
        int start = index;
        while (index < text.length() && ",}] \t\r\n".indexOf(text.charAt(index)) < 0) {
            index++;
        }
        if (start == index) {
            throw new IOException(MALFORMED);
        }
        String literal = text.substring(start, index);
        if (literal.equals("true") || literal.equals("false")) {
            return literal;
        }
        if (literal.equals("null")) {
            return null;
        }
        if (NUMBER.matcher(literal).matches()) {
            return literal;
        }
        throw new IOException(MALFORMED);
    }

    /** Reads a nested object or array as text. */
    private String readComposite() throws IOException {
        int start = index;
        int depth = 0;
        boolean inString = false;
        while (index < text.length()) {
            char character = text.charAt(index);
            if (inString) {
                if (character == '\\') {
                    index++;
                } else if (character == '"') {
                    inString = false;
                }
            } else if (character == '"') {
                inString = true;
            } else if (character == '{' || character == '[') {
                depth++;
            } else if (character == '}' || character == ']') {
                depth--;
                if (depth == 0) {
                    index++;
                    return text.substring(start, index);
                }
            }
            index++;
        }
        throw new IOException(MALFORMED);
    }

    /** Reads a string with its escape sequences. */
    private String readString() throws IOException {
        if (peek() != '"') {
            throw new IOException(MALFORMED);
        }
        index++;
        StringBuilder builder = new StringBuilder();
        while (index < text.length()) {
            char character = text.charAt(index++);
            if (character == '"') {
                return builder.toString();
            }
            if (character != '\\') {
                builder.append(character);
                continue;
            }
            if (index >= text.length()) {
                break;
            }
            char escape = text.charAt(index++);
            switch (escape) {
                case '"' -> builder.append('"');
                case '\\' -> builder.append('\\');
                case '/' -> builder.append('/');
                case 'b' -> builder.append('\b');
                case 'f' -> builder.append('\f');
                case 'n' -> builder.append('\n');
                case 'r' -> builder.append('\r');
                case 't' -> builder.append('\t');
                case 'u' -> {
                    int code = index + 4 <= text.length() ? hex(text.substring(index, index + 4)) : -1;
                    if (code < 0) {
                        throw new IOException(MALFORMED);
                    }
                    builder.append((char) code);
                    index += 4;
                }
                default -> throw new IOException(MALFORMED);
            }
        }
        throw new IOException(MALFORMED);
    }

    /** ushort.TryParse with AllowHexSpecifier: hex digits only; -1 when it fails. */
    private static int hex(String digits) {
        int value = 0;
        for (int position = 0; position < digits.length(); position++) {
            int digit = Character.digit(digits.charAt(position), 16);
            if (digit < 0 || digits.charAt(position) > 'f') {
                return -1;
            }
            value = (value << 4) | digit;
        }
        return value;
    }

    /** The character at the current position; '\0' at the end. */
    private char peek() {
        return index < text.length() ? text.charAt(index) : '\0';
    }

    private void skipWhitespace() {
        while (index < text.length() && " \t\r\n".indexOf(text.charAt(index)) >= 0) {
            index++;
        }
    }
}
