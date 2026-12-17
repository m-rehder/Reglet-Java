package com.maganati.reglet.pdf.internal;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** A ToUnicode CMap: bfchar and bfrange mappings of codes up to 0xFFFF. */
public final class PdfToUnicodeMap {
    private static final int MAX_CODE = 0xFFFF;
    private final Map<Integer, String> map = new HashMap<>();

    /**
     * The characters bfrange entries may still write: a long target times 65,536 codes, range after range, would take
     * gigabytes; a real map writes a few characters a code.
     */
    private long rangeCharacters = 1 << 22;

    private PdfToUnicodeMap() {}

    public static PdfToUnicodeMap parse(String cmap) {
        PdfToUnicodeMap result = new PdfToUnicodeMap();
        PdfObjectParser parser = new PdfObjectParser(new PdfLexer(cmap.getBytes(StandardCharsets.US_ASCII)));
        while (true) {
            PdfToken token = parser.peek(0);
            if (token.kind() == PdfTokenKind.END_OF_FILE) {
                break;
            }
            if (token.kind() != PdfTokenKind.KEYWORD) {
                parser.advance();
                continue;
            }
            parser.advance();
            if ("beginbfchar".equals(token.text())) {
                result.readBfChar(parser);
            } else if ("beginbfrange".equals(token.text())) {
                result.readBfRange(parser);
            }
        }
        return result;
    }

    public String get(int code) {
        return map.get(code);
    }

    private void readBfChar(PdfObjectParser parser) {
        while (parser.peek(0).kind() == PdfTokenKind.STRING) {
            PdfString source = parser.parseValue() instanceof PdfString value ? value : null;
            PdfString target = parser.parseValue() instanceof PdfString value ? value : null;
            Long code = source != null ? code(source.bytes()) : null;
            if (source != null && target != null && code != null && code <= MAX_CODE) {
                map.put((int) (long) code, decodeTarget(target.bytes()));
            }
        }
    }

    private void readBfRange(PdfObjectParser parser) {
        while (parser.peek(0).kind() == PdfTokenKind.STRING) {
            PdfString low = parser.parseValue() instanceof PdfString value ? value : null;
            PdfString high = parser.parseValue() instanceof PdfString value ? value : null;
            // The decoder reads 2-byte codes; the limit also prevents a range creating billions of entries.
            Long first = low != null ? code(low.bytes()) : null;
            Long last = high != null ? code(high.bytes()) : null;
            boolean valid = first != null && last != null && first <= MAX_CODE;
            int start = valid ? (int) (long) first : 0;
            int end = valid ? (int) Math.min(last, MAX_CODE) : -1;
            if (parser.peek(0).kind() == PdfTokenKind.ARRAY_OPEN) {
                parser.advance();
                int code = start;
                while (parser.peek(0).kind() == PdfTokenKind.STRING) {
                    if (parser.parseValue() instanceof PdfString item && code <= end) {
                        map.put(code, decodeTarget(item.bytes()));
                    }
                    code++;
                }
                if (parser.peek(0).kind() == PdfTokenKind.ARRAY_CLOSE) {
                    parser.advance();
                }
            } else if (parser.parseValue() instanceof PdfString target) {
                String baseText = decodeTarget(target.bytes());
                if (baseText.isEmpty()) {
                    continue;
                }
                // target is UTF-16BE; per code the last code unit is incremented (ISO 32000-1, 9.10.3).
                String prefix = baseText.substring(0, baseText.length() - 1);
                char lastUnit = baseText.charAt(baseText.length() - 1);
                for (int code = start; code <= end && lastUnit + (code - start) <= Character.MAX_VALUE && (rangeCharacters -= baseText.length()) >= 0; code++) {
                    map.put(code, prefix + (char) (lastUnit + (code - start)));
                }
            }
        }
    }

    private static Long code(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > 4) {
            return null;
        }
        long code = 0;
        for (byte value : bytes) {
            code = (code << 8) | (value & 0xFF);
        }
        return code;
    }

    private static String decodeTarget(byte[] bytes) {
        if (bytes.length == 0) {
            return "";
        }
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new String(bytes, 2, bytes.length - 2, StandardCharsets.UTF_16BE);
        }
        return new String(bytes, 0, bytes.length - (bytes.length % 2), StandardCharsets.UTF_16BE);
    }
}
