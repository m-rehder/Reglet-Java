package com.maganati.reglet.compat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.InflaterInputStream;

/** PdfStreams: the decompressed content of produced PDF bytes. */
final class PdfStreams {
    private static final Pattern SHOWN = Pattern.compile("\\(([^)]*)\\) Tj");

    private PdfStreams() {}

    /** All /Filter /FlateDecode streams, decompressed, as Latin-1 text. */
    static List<String> streams(byte[] pdf) {
        String latin = new String(pdf, StandardCharsets.ISO_8859_1);
        List<String> result = new ArrayList<>();
        int index = 0;
        while (index < latin.length()) {
            int filter = latin.indexOf("/Filter /FlateDecode", index);
            if (filter < 0) {
                break;
            }
            int start = latin.indexOf("stream\n", filter) + "stream\n".length();
            int end = latin.indexOf("\nendstream", start);
            try (InflaterInputStream zlib = new InflaterInputStream(new ByteArrayInputStream(pdf, start, end - start))) {
                result.add(new String(zlib.readAllBytes(), StandardCharsets.ISO_8859_1));
            } catch (IOException exception) {
                throw new UncheckedIOException(exception);
            }
            index = end;
        }
        return result;
    }

    /** All /Filter /FlateDecode streams, decompressed and joined. */
    static String decompress(byte[] pdf) {
        return String.join("", streams(pdf));
    }

    /** The page content streams in page order (streams that show or place text). */
    static List<String> decompressPages(byte[] pdf) {
        return streams(pdf).stream().filter(text -> text.contains(" Td") || text.contains(" Tj")).toList();
    }

    /** The text pieces of all pages shown via ( … ) Tj. */
    static String extractText(byte[] pdf) {
        Matcher matcher = SHOWN.matcher(decompress(pdf));
        List<String> pieces = new ArrayList<>();
        while (matcher.find()) {
            pieces.add(matcher.group(1));
        }
        return pieces.stream().collect(Collectors.joining(" "));
    }
}
