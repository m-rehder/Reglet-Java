package com.maganati.reglet.pdf;

import com.maganati.reglet.DocumentValidationException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A minimal BER/DER reader for the CMS structures of a PDF signature. Definite lengths and the indefinite length of BER
 * are read; tags above 30 are not.
 */
final class DerNode {
    private static final int MAX_DEPTH = 32;

    final byte[] buffer;
    /** The offset of the tag. */
    final int start;
    final int contentStart;
    final int contentEnd;
    /** The offset after the element (including the end marker of an indefinite length). */
    final int end;

    private DerNode(byte[] buffer, int start, int contentStart, int contentEnd, int end) {
        this.buffer = buffer;
        this.start = start;
        this.contentStart = contentStart;
        this.contentEnd = contentEnd;
        this.end = end;
    }

    int tag() {
        return buffer[start] & 0xFF;
    }

    boolean isConstructed() {
        return (tag() & 0x20) != 0;
    }

    byte[] content() {
        return Arrays.copyOfRange(buffer, contentStart, contentEnd);
    }

    int contentLength() {
        return contentEnd - contentStart;
    }

    /** The whole encoding (tag, length and content) as a copy. */
    byte[] raw() {
        return Arrays.copyOfRange(buffer, start, end);
    }

    /** Reads one element at {@code offset}; throws {@link DocumentValidationException} for a malformed structure. */
    static DerNode parse(byte[] buffer, int offset, int limit) {
        return parse(buffer, offset, limit, 0);
    }

    /** The elements inside a constructed element. */
    List<DerNode> children() {
        List<DerNode> result = new ArrayList<>();
        int position = contentStart;
        while (position < contentEnd) {
            DerNode child = parse(buffer, position, contentEnd, 1);
            result.add(child);
            position = child.end;
        }
        return result;
    }

    /** The bytes of an OCTET STRING (a constructed one is joined from its segments). */
    byte[] octetValue() {
        return octetValue(0);
    }

    private byte[] octetValue(int depth) {
        if (!isConstructed()) {
            return content();
        }
        // Each level recurses; without a limit a deeply nested signature overflows the stack.
        if (depth > MAX_DEPTH) {
            throw new DocumentValidationException("PDF signature: the structure is nested too deeply.");
        }
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        for (DerNode child : children()) {
            joined.writeBytes(child.octetValue(depth + 1));
        }
        return joined.toByteArray();
    }

    /** The dotted form of an OBJECT IDENTIFIER. */
    String oidValue() {
        if (tag() != 0x06 || contentLength() == 0) {
            return "";
        }
        int first = buffer[contentStart] & 0xFF;
        StringBuilder text = new StringBuilder().append(first / 40).append('.').append(first % 40);
        long value = 0;
        for (int index = contentStart + 1; index < contentEnd; index++) {
            int next = buffer[index] & 0xFF;
            value = (value << 7) | (next & 0x7F);
            if ((next & 0x80) == 0) {
                text.append('.').append(value);
                value = 0;
            } else if (value > Long.MAX_VALUE >> 8) {
                return "";
            }
        }
        return text.toString();
    }

    /** The value of a small INTEGER (version, salt length). */
    long integerValue() {
        long value = 0;
        for (int index = contentStart; index < Math.min(contentEnd, contentStart + 8); index++) {
            value = (value << 8) | (buffer[index] & 0xFF);
        }
        return value;
    }

    /** The time of a UTCTime or GeneralizedTime, or null for another value. */
    Instant timeValue() {
        String text = new String(buffer, contentStart, contentLength(), StandardCharsets.US_ASCII);
        String[] patterns = tag() == 0x17 ? new String[] {"yyMMddHHmmss'Z'", "yyMMddHHmm'Z'"} : new String[] {"yyyyMMddHHmmss'Z'", "yyyyMMddHHmmss.SSSSSSS'Z'"};
        for (String pattern : patterns) {
            try {
                DateTimeFormatter formatter = tag() == 0x17
                        ? new java.time.format.DateTimeFormatterBuilder().appendValueReduced(java.time.temporal.ChronoField.YEAR, 2, 2, 1950)
                                .appendPattern(pattern.substring(2)).toFormatter()
                        : DateTimeFormatter.ofPattern(pattern);
                return LocalDateTime.parse(text, formatter).toInstant(ZoneOffset.UTC);
            } catch (DateTimeParseException exception) {
                // try the next format
            }
        }
        if (tag() != 0x17 && text.matches("\\d{14}\\.\\d{1,7}Z")) {
            // GeneralizedTime with 1 to 7 fraction digits (C# FFFFFFF).
            LocalDateTime whole = LocalDateTime.parse(text.substring(0, 14), DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
            String fraction = (text.substring(15, text.length() - 1) + "000000000").substring(0, 9);
            return whole.plusNanos(Long.parseLong(fraction)).toInstant(ZoneOffset.UTC);
        }
        return null;
    }

    private static DerNode parse(byte[] buffer, int offset, int limit, int depth) {
        if (depth > MAX_DEPTH) {
            throw new DocumentValidationException("PDF signature: the structure is nested too deeply.");
        }
        if (offset + 2 > limit) {
            throw new DocumentValidationException("PDF signature: the structure ends unexpectedly.");
        }
        if ((buffer[offset] & 0x1F) == 0x1F) {
            throw new DocumentValidationException("PDF signature: a long tag form is not supported.");
        }
        int position = offset + 1;
        int first = buffer[position++] & 0xFF;
        if (first == 0x80) {
            // Indefinite length: the children follow up to the end marker 00 00.
            if ((buffer[offset] & 0x20) == 0) {
                throw new DocumentValidationException("PDF signature: an indefinite length on a primitive element.");
            }
            int contentStart = position;
            while (true) {
                if (position + 2 > limit) {
                    throw new DocumentValidationException("PDF signature: an indefinite length is not closed.");
                }
                if (buffer[position] == 0 && buffer[position + 1] == 0) {
                    return new DerNode(buffer, offset, contentStart, position, position + 2);
                }
                position = parse(buffer, position, limit, depth + 1).end;
            }
        }
        long length = first;
        if ((first & 0x80) != 0) {
            int count = first & 0x7F;
            if (count == 0 || count > 4 || position + count > limit) {
                throw new DocumentValidationException("PDF signature: an invalid length.");
            }
            length = 0;
            for (int index = 0; index < count; index++) {
                length = (length << 8) | (buffer[position++] & 0xFF);
            }
        }
        if (length > limit - position) {
            throw new DocumentValidationException("PDF signature: an element is longer than its container.");
        }
        return new DerNode(buffer, offset, position, position + (int) length, position + (int) length);
    }
}
