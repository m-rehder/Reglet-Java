package com.maganati.reglet.pdf;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/** A minimal DER encoder (ITU-T X.690) for the few structures the CMS needs; no ASN.1 library. */
final class PdfDer {
    private static final DateTimeFormatter UTC_TIME = DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'").withZone(ZoneOffset.UTC);

    private PdfDer() {}

    /** Encodes a value with a tag and a content (tag, length, content). */
    static byte[] tlv(int tag, byte[] content) {
        byte[] length = length(content.length);
        byte[] result = new byte[1 + length.length + content.length];
        result[0] = (byte) tag;
        System.arraycopy(length, 0, result, 1, length.length);
        System.arraycopy(content, 0, result, 1 + length.length, content.length);
        return result;
    }

    /** Encodes a SEQUENCE. */
    static byte[] sequence(byte[]... elements) {
        return tlv(0x30, concat(Arrays.asList(elements)));
    }

    /** Encodes a SET OF: the elements are sorted by their encoding, as DER requires. */
    static byte[] setOf(Collection<byte[]> elements) {
        List<byte[]> sorted = new ArrayList<>(elements);
        sorted.sort(Arrays::compareUnsigned);
        return tlv(0x31, concat(sorted));
    }

    /** Encodes an INTEGER (two's complement, minimal length). */
    static byte[] integer(long value) {
        return tlv(0x02, java.math.BigInteger.valueOf(value).toByteArray());
    }

    /** Encodes an OBJECT IDENTIFIER (the dotted notation). */
    static byte[] oid(String dotted) {
        List<Long> parts = new ArrayList<>();
        for (String part : dotted.split("\\.")) {
            if (!part.isEmpty()) {
                parts.add(Long.parseLong(part));
            }
        }
        if (parts.size() < 2) {
            throw new IllegalArgumentException("An object identifier needs at least two parts.");
        }
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        content.write((int) (parts.get(0) * 40 + parts.get(1)));
        for (int index = 2; index < parts.size(); index++) {
            long value = parts.get(index);
            List<Integer> group = new ArrayList<>();
            group.add((int) (value & 0x7F));
            value >>= 7;
            while (value > 0) {
                group.add(0, (int) ((value & 0x7F) | 0x80));
                value >>= 7;
            }
            group.forEach(content::write);
        }
        return tlv(0x06, content.toByteArray());
    }

    static byte[] octetString(byte[] data) {
        return tlv(0x04, data);
    }

    static byte[] nullValue() {
        return tlv(0x05, new byte[0]);
    }

    static byte[] utf8String(String value) {
        return tlv(0x0C, value.getBytes(StandardCharsets.UTF_8));
    }

    static byte[] printableString(String value) {
        return tlv(0x13, value.getBytes(StandardCharsets.US_ASCII));
    }

    /** Encodes a UTCTime (the format of the CMS attribute "signing time"). */
    static byte[] utcTime(Instant value) {
        return tlv(0x17, UTC_TIME.format(value).getBytes(StandardCharsets.US_ASCII));
    }

    /** Encodes a context specific value (the tag [n]). */
    static byte[] context(int number, boolean constructed, byte[] content) {
        return tlv(0x80 | (constructed ? 0x20 : 0) | number, content);
    }

    /** The content of an encoded value (without tag and length). */
    static byte[] contentOf(byte[] encoded) {
        if (encoded.length < 2) {
            return new byte[0];
        }
        int first = encoded[1] & 0xFF;
        return Arrays.copyOfRange(encoded, first < 0x80 ? 2 : 2 + (first & 0x7F), encoded.length);
    }

    static byte[] concat(Collection<byte[]> elements) {
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        elements.forEach(result::writeBytes);
        return result.toByteArray();
    }

    /** The length in the DER format (short or long form). */
    private static byte[] length(int length) {
        if (length < 0x80) {
            return new byte[] {(byte) length};
        }
        int count = (32 - Integer.numberOfLeadingZeros(length) + 7) / 8;
        byte[] result = new byte[1 + count];
        result[0] = (byte) (0x80 | count);
        for (int index = 0; index < count; index++) {
            result[count - index] = (byte) (length >> (8 * index));
        }
        return result;
    }
}
