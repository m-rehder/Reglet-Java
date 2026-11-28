package com.maganati.reglet.mcp;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON for the protocol: objects are {@code LinkedHashMap<String, Object>}, arrays {@code List<Object>}, numbers
 * {@code Long} when integral, otherwise {@code Double}, plus {@code String}, {@code Boolean} and {@code null}.
 */
final class Json {
    private static final int MAX_DEPTH = 256;

    private final String text;
    private int index;

    private Json(String text) {
        this.text = text;
    }

    /** Parses one JSON value. */
    static Object parse(String text) {
        Json json = new Json(text);
        json.skip();
        Object value = json.value(0);
        json.skip();
        if (json.index != text.length()) {
            throw json.error();
        }
        return value;
    }

    /** Writes a value as compact JSON. */
    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String string) {
            out.append('"');
            for (int position = 0; position < string.length(); position++) {
                char ch = string.charAt(position);
                switch (ch) {
                    case '"' -> out.append("\\\"");
                    case '\\' -> out.append("\\\\");
                    case '\n' -> out.append("\\n");
                    case '\r' -> out.append("\\r");
                    case '\t' -> out.append("\\t");
                    default -> {
                        if (ch < 0x20 || ch == ' ' || ch == ' ') {
                            out.append(String.format("\\u%04x", (int) ch));
                        } else {
                            out.append(ch);
                        }
                    }
                }
            }
            out.append('"');
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                write(String.valueOf(entry.getKey()), out);
                out.append(':');
                write(entry.getValue(), out);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int position = 0; position < list.size(); position++) {
                if (position > 0) {
                    out.append(',');
                }
                write(list.get(position), out);
            }
            out.append(']');
        } else if (value instanceof Double number && (number.isNaN() || number.isInfinite())) {
            out.append("null");
        } else {
            out.append(value); // Boolean, Long, Integer, Double
        }
    }

    private Object value(int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("The JSON is nested too deeply.");
        }
        char ch = peek();
        return switch (ch) {
            case '{' -> object(depth);
            case '[' -> array(depth);
            case '"' -> string();
            case 't' -> literal("true", Boolean.TRUE);
            case 'f' -> literal("false", Boolean.FALSE);
            case 'n' -> literal("null", null);
            default -> number();
        };
    }

    private Map<String, Object> object(int depth) {
        Map<String, Object> map = new LinkedHashMap<>();
        index++;
        skip();
        if (peek() == '}') {
            index++;
            return map;
        }
        while (true) {
            skip();
            String key = string();
            skip();
            expect(':');
            skip();
            map.put(key, value(depth + 1));
            skip();
            if (peek() == ',') {
                index++;
            } else {
                expect('}');
                return map;
            }
        }
    }

    private List<Object> array(int depth) {
        List<Object> list = new ArrayList<>();
        index++;
        skip();
        if (peek() == ']') {
            index++;
            return list;
        }
        while (true) {
            skip();
            list.add(value(depth + 1));
            skip();
            if (peek() == ',') {
                index++;
            } else {
                expect(']');
                return list;
            }
        }
    }

    private String string() {
        expect('"');
        StringBuilder out = new StringBuilder();
        while (index < text.length()) {
            char ch = text.charAt(index++);
            if (ch == '"') {
                return out.toString();
            }
            if (ch < 0x20) {
                throw error();
            }
            if (ch != '\\') {
                out.append(ch);
                continue;
            }
            char escape = index < text.length() ? text.charAt(index++) : '\0';
            switch (escape) {
                case '"', '\\', '/' -> out.append(escape);
                case 'b' -> out.append('\b');
                case 'f' -> out.append('\f');
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case 'u' -> {
                    if (index + 4 > text.length()) {
                        throw error();
                    }
                    int code = 0;
                    for (int position = 0; position < 4; position++) {
                        int digit = Character.digit(text.charAt(index++), 16);
                        if (digit < 0 || text.charAt(index - 1) > 'f') {
                            throw error();
                        }
                        code = (code << 4) | digit;
                    }
                    out.append((char) code);
                }
                default -> throw error();
            }
        }
        throw error();
    }

    private Object number() {
        int start = index;
        if (peek() == '-') {
            index++;
        }
        while (index < text.length() && "0123456789.eE+-".indexOf(text.charAt(index)) >= 0) {
            index++;
        }
        String literal = text.substring(start, index);
        if (!literal.matches("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")) {
            throw error();
        }
        if (literal.matches("-?[0-9]{1,18}")) {
            return Long.parseLong(literal);
        }
        return Double.parseDouble(literal);
    }

    private Object literal(String word, Object value) {
        if (!text.startsWith(word, index)) {
            throw error();
        }
        index += word.length();
        return value;
    }

    private void expect(char ch) {
        if (peek() != ch) {
            throw error();
        }
        index++;
    }

    private char peek() {
        return index < text.length() ? text.charAt(index) : '\0';
    }

    private void skip() {
        while (index < text.length() && " \t\r\n".indexOf(text.charAt(index)) >= 0) {
            index++;
        }
    }

    private IllegalArgumentException error() {
        return new IllegalArgumentException("The JSON is not well formed at position " + index + ".");
    }
}
