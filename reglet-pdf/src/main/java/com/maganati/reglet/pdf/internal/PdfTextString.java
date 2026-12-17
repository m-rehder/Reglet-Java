package com.maganati.reglet.pdf.internal;

import java.net.IDN;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decodes PDF text strings (ISO 32000-1, 7.9.2.2): UTF-16BE with byte order mark, UTF-8 with byte order mark (PDF
 * 2.0), otherwise PDFDocEncoding (which differs from Latin-1 in 0x18–0x1F and 0x80–0xA0).
 */
public final class PdfTextString {
    private static final String HIGH_TABLE = "•†‡…—–ƒ⁄‹›−‰„“”‘" + "’‚™ﬁﬂŁŒŠŸŽıłœšž�€";
    private static final String LOW_TABLE = "˘ˇˆ˙˝˛˚˜";
    private static final Map<Character, Byte> PDF_DOC_BYTES = new HashMap<>();

    static {
        for (int value = 0; value < 256; value++) {
            // 0x7F, 0x9F and 0xAD are undefined in PDFDocEncoding.
            if (value != 0x7F && value != 0x9F && value != 0xAD) {
                PDF_DOC_BYTES.put(character(value), (byte) value);
            }
        }
    }

    private PdfTextString() {}

    private static char character(int value) {
        if (value >= 0x18 && value <= 0x1F) {
            return LOW_TABLE.charAt(value - 0x18);
        }
        if (value >= 0x80 && value <= 0xA0) {
            return HIGH_TABLE.charAt(value - 0x80);
        }
        return (char) value;
    }

    /** The bytes {@code PdfTokenWriter.writeLiteralString(String)} writes for a text string. */
    public static byte[] encode(String text) {
        Objects.requireNonNull(text, "text");
        if (text.chars().allMatch(c -> c >= ' ' && c <= '~')) {
            return text.getBytes(StandardCharsets.US_ASCII);
        }
        return toUtf16Be(text);
    }

    /** A UTF-16BE text string with byte order mark, the safe encoding for arbitrary Unicode (OF-F01). */
    public static byte[] toUtf16Be(String text) {
        Objects.requireNonNull(text, "text");
        byte[] body = text.getBytes(StandardCharsets.UTF_16BE);
        byte[] result = new byte[body.length + 2];
        result[0] = (byte) 0xFE;
        result[1] = (byte) 0xFF;
        System.arraycopy(body, 0, result, 2, body.length);
        return result;
    }

    private static final Pattern HIERARCHICAL = Pattern.compile("^([A-Za-z][A-Za-z0-9+.-]*)://([^/?#]*)(.*)$", Pattern.DOTALL);

    /**
     * A URI as 7-bit ASCII (ISO 32000-1, 12.6.4.7): IDN host names become punycode, other non-ASCII characters are
     * percent-encoded as UTF-8, as are the characters no URI holds (quotation marks, angle brackets, braces and the like).
     */
    // shortcut: .NET's Uri.AbsoluteUri is reproduced for scheme://host URIs (lower-case scheme and host, punycode, a "/"
    // for an empty path); dot segments and default ports stay as written.
    public static String toAsciiUri(String target) {
        Objects.requireNonNull(target, "target");
        Matcher match = HIERARCHICAL.matcher(target);
        if (match.matches() && !match.group(2).isEmpty()) {
            String authority = match.group(2);
            int at = authority.lastIndexOf('@');
            String user = at >= 0 ? authority.substring(0, at + 1) : "";
            String hostPort = authority.substring(at + 1);
            int colon = hostPort.startsWith("[") ? hostPort.indexOf(']') + 1 : hostPort.lastIndexOf(':');
            String host = colon > 0 && colon < hostPort.length() && hostPort.charAt(colon) == ':' ? hostPort.substring(0, colon) : hostPort;
            String port = hostPort.substring(host.length());
            try {
                host = IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).toLowerCase(Locale.ROOT);
            } catch (IllegalArgumentException exception) {
                host = host.toLowerCase(Locale.ROOT);
            }
            String rest = match.group(3);
            if (rest.isEmpty() || rest.startsWith("?") || rest.startsWith("#")) {
                rest = "/" + rest;
            }
            target = match.group(1).toLowerCase(Locale.ROOT) + "://" + user + host + port + rest;
        } else if (target.regionMatches(true, 0, "mailto:", 0, 7) && target.indexOf('@') > 0 && target.indexOf('@') == target.lastIndexOf('@')) {
            // One address: the scheme and the host in lower case, as .NET's Uri writes them.
            int query = target.indexOf('?') >= 0 ? target.indexOf('?') : target.length();
            int at = target.indexOf('@');
            if (at < query) {
                target = "mailto:" + target.substring(7, at) + target.substring(at, query).toLowerCase(Locale.ROOT) + target.substring(query);
            }
        }

        StringBuilder builder = new StringBuilder(target.length());
        for (byte value : target.getBytes(StandardCharsets.UTF_8)) {
            int unsigned = value & 0xFF;
            if (unsigned > 32 && unsigned < 127 && "\"<>^`{|}".indexOf(unsigned) < 0) {
                builder.append((char) unsigned);
            } else {
                builder.append('%').append(String.format("%02X", unsigned));
            }
        }
        return builder.toString();
    }

    /** The text in PDFDocEncoding, or null when a character is outside it. */
    public static byte[] encodePdfDoc(String text) {
        Objects.requireNonNull(text, "text");
        byte[] bytes = new byte[text.length()];
        for (int index = 0; index < text.length(); index++) {
            Byte value = PDF_DOC_BYTES.get(text.charAt(index));
            if (value == null) {
                return null;
            }
            bytes[index] = value;
        }
        return bytes;
    }

    public static String decode(byte[] bytes) {
        Objects.requireNonNull(bytes, "bytes");
        if (bytes.length >= 2 && (bytes[0] & 0xFF) == 0xFE && (bytes[1] & 0xFF) == 0xFF) {
            return new String(bytes, 2, (bytes.length - 2) & ~1, StandardCharsets.UTF_16BE);
        }
        if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
            return new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        }
        StringBuilder builder = new StringBuilder(bytes.length);
        for (byte value : bytes) {
            builder.append(character(value & 0xFF));
        }
        return builder.toString();
    }

}
