package io.github.mrehder.reglet.internal;

import java.util.Locale;
import java.util.Objects;

/** Protection against hostile input in the readers. Internal API. */
public final class ReaderGuard {
    private ReaderGuard() {}

    /** Whether a link target runs a script ({@code javascript:}, {@code vbscript:}, {@code data:}), ignoring control characters and spaces. */
    public static boolean isScriptLinkTarget(String target) {
        Objects.requireNonNull(target, "target");
        StringBuilder compact = new StringBuilder();
        for (int i = 0; i < target.length(); i++) {
            if (target.charAt(i) > ' ') {
                compact.append(target.charAt(i));
            }
        }
        int end = -1;
        for (int i = 0; i < compact.length(); i++) {
            if (":/?#\\".indexOf(compact.charAt(i)) >= 0) {
                end = i;
                break;
            }
        }
        if (end <= 0 || compact.charAt(end) != ':') {
            return false;
        }
        String scheme = compact.substring(0, end).toLowerCase(Locale.ROOT);
        return scheme.equals("javascript") || scheme.equals("vbscript") || scheme.equals("data");
    }
}
