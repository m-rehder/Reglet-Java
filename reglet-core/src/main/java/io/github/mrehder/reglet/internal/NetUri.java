package io.github.mrehder.reglet.internal;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/** URI helpers with the semantics of .NET {@code System.Uri}. Internal API. */
public final class NetUri {
    private NetUri() {}

    /**
     * {@code Uri.UnescapeDataString}: decodes {@code %XX} sequences that form valid UTF-8; {@code +} stays
     * (unlike {@code URLDecoder}) and an invalid sequence is kept as it is.
     */
    public static String unescapeDataString(String text) {
        if (text.indexOf('%') < 0) {
            return text;
        }
        StringBuilder result = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            if (text.charAt(i) != '%' || hex(text, i) < 0) {
                result.append(text.charAt(i++));
                continue;
            }
            // Collect a run of escapes and decode it as UTF-8; fall back to the escapes when it is not valid.
            int start = i;
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            while (i < text.length() && text.charAt(i) == '%' && hex(text, i) >= 0) {
                bytes.write(hex(text, i));
                i += 3;
            }
            try {
                result.append(StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes.toByteArray())));
            } catch (CharacterCodingException e) {
                // shortcut: .NET decodes the valid prefix of a broken run; here the whole run stays escaped.
                result.append(text, start, i);
            }
        }
        return result.toString();
    }

    private static int hex(String text, int index) {
        if (index + 2 >= text.length()) {
            return -1;
        }
        int high = Character.digit(text.charAt(index + 1), 16);
        int low = Character.digit(text.charAt(index + 2), 16);
        return high < 0 || low < 0 ? -1 : high * 16 + low;
    }
}
