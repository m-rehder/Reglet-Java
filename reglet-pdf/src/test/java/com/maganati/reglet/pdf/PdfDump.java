package com.maganati.reglet.pdf;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * A comparable form of a written PDF: every object in file order with Flate streams decompressed and the stream
 * lengths dropped (.NET's ZLibStream and java.util.zip compress the same data to different bytes), then the trailer
 * without the byte offsets.
 */
final class PdfDump {
    private static final Pattern OBJECT = Pattern.compile("(\\d+) 0 obj\n");
    private static final Pattern LENGTH = Pattern.compile("^<< /Length (\\d+) ?");

    private PdfDump() {}

    static List<String> of(byte[] pdf) {
        String text = new String(pdf, StandardCharsets.ISO_8859_1);
        List<String> entries = new ArrayList<>();
        Matcher matcher = OBJECT.matcher(text);
        int position = 0;
        while (matcher.find(position)) {
            int bodyStart = matcher.end();
            Matcher length = LENGTH.matcher(text.substring(bodyStart, Math.min(text.length(), bodyStart + 40)));
            if (length.find() && text.startsWith("<< /Length", bodyStart)) {
                int dictionaryEnd = text.indexOf(">>\nstream\n", bodyStart);
                String dictionary = text.substring(bodyStart, dictionaryEnd + 2);
                int dataStart = dictionaryEnd + ">>\nstream\n".length();
                int dataLength = Integer.parseInt(length.group(1));
                byte[] data = java.util.Arrays.copyOfRange(pdf, dataStart, dataStart + dataLength);
                if (dictionary.contains("/FlateDecode")) {
                    data = inflate(data);
                }
                String normalized = dictionary.replaceFirst("^<< /Length \\d+ ?", "<< ");
                entries.add(matcher.group(1) + " obj " + normalized + "\n" + render(data));
                position = dataStart + dataLength;
            } else {
                int end = text.indexOf("\nendobj\n", bodyStart);
                entries.add(matcher.group(1) + " obj " + text.substring(bodyStart, end));
                position = end;
            }
        }
        int trailer = text.lastIndexOf("trailer\n");
        int startxref = text.lastIndexOf("\nstartxref\n");
        entries.add(text.substring(trailer, startxref));
        return entries;
    }

    private static String render(byte[] data) {
        for (byte b : data) {
            int value = b & 0xFF;
            if (value < 9 || (value > 13 && value < 32) || value > 126) {
                return "base64:" + Base64.getEncoder().encodeToString(data);
            }
        }
        return new String(data, StandardCharsets.ISO_8859_1);
    }

    private static byte[] inflate(byte[] data) {
        Inflater inflater = new Inflater();
        inflater.setInput(data);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        try {
            while (!inflater.finished()) {
                int read = inflater.inflate(buffer);
                if (read == 0 && inflater.needsInput()) {
                    break;
                }
                output.write(buffer, 0, read);
            }
        } catch (DataFormatException exception) {
            throw new IllegalStateException(exception);
        } finally {
            inflater.end();
        }
        return output.toByteArray();
    }
}
