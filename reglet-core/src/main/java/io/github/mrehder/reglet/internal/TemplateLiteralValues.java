package io.github.mrehder.reglet.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Keeps repeated-row values opaque until template processing has finished. Internal API. */
public final class TemplateLiteralValues {
    private final String prefix = "" + UUID.randomUUID().toString().replace("-", "") + ":";
    private final List<String> values = new ArrayList<>();

    public String protect(String value) {
        String token = prefix + values.size() + "";
        values.add(value);
        return token;
    }

    public long restoredLength(String text) {
        long length = text.length();
        int start = text.indexOf(prefix);
        while (start >= 0) {
            int end = text.indexOf('', start + prefix.length());
            int index = end < 0 ? -1 : index(text.substring(start + prefix.length(), end));
            if (index < 0 || index >= values.size()) {
                break;
            }
            length += (long) values.get(index).length() - (end + 1 - start);
            start = text.indexOf(prefix, end + 1);
        }
        return length;
    }

    public String restore(String text) {
        int start = text.indexOf(prefix);
        if (start < 0) {
            return text;
        }
        StringBuilder builder = new StringBuilder(text.length());
        int position = 0;
        while (start >= 0) {
            int end = text.indexOf('', start + prefix.length());
            int index = end < 0 ? -1 : index(text.substring(start + prefix.length(), end));
            if (index < 0 || index >= values.size()) {
                break;
            }
            builder.append(text, position, start).append(values.get(index));
            position = end + 1;
            start = text.indexOf(prefix, position);
        }
        return builder.append(text, position, text.length()).toString();
    }

    /** {@code int.TryParse(…, NumberStyles.None)}: digits only; -1 when it is not a number. */
    private static int index(String digits) {
        if (digits.isEmpty() || !digits.chars().allMatch(c -> c >= '0' && c <= '9')) {
            return -1;
        }
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
