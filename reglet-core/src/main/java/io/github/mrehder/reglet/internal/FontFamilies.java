package io.github.mrehder.reglet.internal;

import java.util.Locale;
import java.util.Objects;

/**
 * Resolves font names for formats that expect concrete font names (DOCX, ODT). The generic names
 * {@code serif}, {@code sans-serif} and {@code monospace} are mapped to widely common fonts; all other
 * names remain unchanged. PDF maps the same categories to Helvetica, Times and Courier. Internal API.
 */
public final class FontFamilies {
    /** General font category (like the generic CSS families). */
    public enum GenericFontFamily {
        /** A serif font (CSS {@code serif}). */
        SERIF,
        /** Sans-serif font (CSS {@code sans-serif}). */
        SANS_SERIF,
        /** Monospaced font (CSS {@code monospace}). */
        MONOSPACE,
    }

    /** Concrete font name and, for generic names, the category (else null). */
    public record Resolved(String name, GenericFontFamily generic) {}

    private FontFamilies() {}

    public static Resolved resolve(String family) {
        Objects.requireNonNull(family, "family");
        return switch (family.strip().toLowerCase(Locale.ROOT)) {
            case "sans-serif" -> new Resolved("Arial", GenericFontFamily.SANS_SERIF);
            case "serif" -> new Resolved("Times New Roman", GenericFontFamily.SERIF);
            case "monospace" -> new Resolved("Courier New", GenericFontFamily.MONOSPACE);
            default -> new Resolved(family, null);
        };
    }
}
