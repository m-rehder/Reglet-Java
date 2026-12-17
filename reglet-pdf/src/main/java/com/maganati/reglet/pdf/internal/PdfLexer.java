package com.maganati.reglet.pdf.internal;

import com.maganati.reglet.DocumentValidationException;
import com.maganati.reglet.internal.NetFormat;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** Splits PDF syntax into tokens. Arithmetic and object construction are handled by the parser. */
public final class PdfLexer {
    private final byte[] data;
    private int position;

    public PdfLexer(byte[] data) {
        this(data, 0);
    }

    public PdfLexer(byte[] data, int position) {
        this.data = data;
        this.position = position;
    }

    public int position() {
        return position;
    }

    public void reset(int value) {
        position = value;
    }

    public PdfToken next() {
        skipWhitespace();
        if (position >= data.length) {
            return new PdfToken(PdfTokenKind.END_OF_FILE, 0, 0, null, null, position);
        }

        int value = data[position] & 0xFF;
        switch (value) {
            case '[':
                position++;
                return simple(PdfTokenKind.ARRAY_OPEN);
            case ']':
                position++;
                return simple(PdfTokenKind.ARRAY_CLOSE);
            case '<':
                if (position + 1 < data.length && data[position + 1] == '<') {
                    position += 2;
                    return simple(PdfTokenKind.DICTIONARY_OPEN);
                }
                return readHexString();
            case '>':
                if (position + 1 < data.length && data[position + 1] == '>') {
                    position += 2;
                    return simple(PdfTokenKind.DICTIONARY_CLOSE);
                }
                throw new DocumentValidationException("Unexpected '>' in the PDF file.");
            case '/':
                return readName();
            case '(':
                return readLiteralString();
            default:
                if (value == '+' || value == '-' || value == '.' || (value >= '0' && value <= '9')) {
                    return readNumber();
                }
                return readKeyword();
        }
    }

    private PdfToken simple(PdfTokenKind kind) {
        return new PdfToken(kind, 0, 0, null, null, position);
    }

    private void skipWhitespace() {
        while (position < data.length) {
            int value = data[position] & 0xFF;
            if (isWhitespace(value)) {
                position++;
            } else if (value == '%') {
                while (position < data.length && data[position] != 13 && data[position] != 10) {
                    position++;
                }
            } else {
                break;
            }
        }
    }

    private PdfToken readNumber() {
        int start = position;
        boolean isReal = false;
        while (position < data.length) {
            int value = data[position] & 0xFF;
            if ((value >= '0' && value <= '9') || value == '+' || value == '-') {
                position++;
            } else if (value == '.') {
                isReal = true;
                position++;
            } else {
                break;
            }
        }

        String text = new String(data, start, position - start, StandardCharsets.US_ASCII);
        if (!isReal) {
            Long integer = parseLong(text);
            if (integer != null) {
                return new PdfToken(PdfTokenKind.INTEGER, integer, 0, null, null, position);
            }
        }

        Double real = NetFormat.tryParseDouble(text);
        if (real != null) {
            return new PdfToken(PdfTokenKind.REAL, 0, real, null, null, position);
        }
        throw new DocumentValidationException("Invalid PDF number '" + text + "'.");
    }

    /** {@code long.TryParse(text, NumberStyles.Integer, …)}: an optional sign and digits; null on failure or overflow. */
    public static Long parseLong(String text) {
        if (!text.matches("[+-]?[0-9]+")) {
            return null;
        }
        try {
            return Long.parseLong(text.startsWith("+") ? text.substring(1) : text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private PdfToken readKeyword() {
        int start = position;
        while (position < data.length && !isWhitespace(data[position] & 0xFF) && !isDelimiter(data[position] & 0xFF)) {
            position++;
        }

        // A standalone separator ('{', '}', ')') would result in an empty keyword without progress; callers that skip
        // keywords would then loop forever.
        if (position == start) {
            position++;
        }

        return new PdfToken(PdfTokenKind.KEYWORD, 0, 0, null, new String(data, start, position - start, StandardCharsets.US_ASCII).replace('\uFFFD', '?'), position);
    }

    private PdfToken readName() {
        position++; // '/'
        StringBuilder builder = new StringBuilder();
        while (position < data.length && !isWhitespace(data[position] & 0xFF) && !isDelimiter(data[position] & 0xFF)) {
            int value = data[position] & 0xFF;
            int high = position + 2 < data.length ? hex(data[position + 1] & 0xFF) : -1;
            int low = position + 2 < data.length ? hex(data[position + 2] & 0xFF) : -1;
            if (value == '#' && high >= 0 && low >= 0) {
                builder.append((char) ((high << 4) | low));
                position += 3;
            } else {
                builder.append((char) value);
                position++;
            }
        }
        return new PdfToken(PdfTokenKind.NAME, 0, 0, null, builder.toString(), position);
    }

    private PdfToken readHexString() {
        position++; // '<'
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int high = -1;
        while (position < data.length) {
            int value = data[position] & 0xFF;
            position++;
            if (value == '>') {
                break;
            }
            if (isWhitespace(value)) {
                continue;
            }
            int nibble = hex(value);
            if (nibble < 0) {
                throw new DocumentValidationException("Invalid character in PDF hex string.");
            }
            if (high < 0) {
                high = nibble;
            } else {
                bytes.write((high << 4) | nibble);
                high = -1;
            }
        }
        if (high >= 0) {
            bytes.write(high << 4);
        }
        return new PdfToken(PdfTokenKind.STRING, 0, 0, bytes.toByteArray(), null, position);
    }

    private PdfToken readLiteralString() {
        position++; // '('
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int depth = 1;
        while (position < data.length) {
            int value = data[position] & 0xFF;
            position++;

            if (value == '\\') {
                if (position >= data.length) {
                    break;
                }
                int escaped = data[position] & 0xFF;
                position++;
                switch (escaped) {
                    case 'n' -> bytes.write(10);
                    case 'r' -> bytes.write(13);
                    case 't' -> bytes.write(9);
                    case 'b' -> bytes.write(8);
                    case 'f' -> bytes.write(12);
                    case '(', ')', '\\' -> bytes.write(escaped);
                    case 13 -> {
                        if (position < data.length && data[position] == 10) {
                            position++;
                        }
                    }
                    case 10 -> {
                        // a line continuation
                    }
                    default -> {
                        if (escaped >= '0' && escaped <= '7') {
                            int octal = escaped - '0';
                            for (int index = 0; index < 2 && position < data.length && data[position] >= '0' && data[position] <= '7'; index++) {
                                octal = (octal * 8) + (data[position] - '0');
                                position++;
                            }
                            bytes.write(octal & 0xFF);
                        } else {
                            bytes.write(escaped);
                        }
                    }
                }
            } else if (value == '(') {
                depth++;
                bytes.write(value);
            } else if (value == ')') {
                depth--;
                if (depth == 0) {
                    break;
                }
                bytes.write(value);
            } else {
                bytes.write(value);
            }
        }
        return new PdfToken(PdfTokenKind.STRING, 0, 0, bytes.toByteArray(), null, position);
    }

    /** The value of a hex digit, or -1. */
    public static int hex(int value) {
        if (value >= '0' && value <= '9') {
            return value - '0';
        }
        if (value >= 'a' && value <= 'f') {
            return value - 'a' + 10;
        }
        if (value >= 'A' && value <= 'F') {
            return value - 'A' + 10;
        }
        return -1;
    }

    public static boolean isWhitespace(int value) {
        return value == 0 || value == 9 || value == 10 || value == 12 || value == 13 || value == 32;
    }

    public static boolean isDelimiter(int value) {
        return value == '(' || value == ')' || value == '<' || value == '>' || value == '[' || value == ']' || value == '{' || value == '}'
                || value == '/' || value == '%';
    }
}
