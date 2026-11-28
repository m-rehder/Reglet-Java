package com.maganati.reglet.hyphenation;

import com.maganati.reglet.HyphenationPatterns;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The hyphenation patterns that ship with this module: the TeX patterns of the {@code hyph-utf8} project for several
 * languages, unmodified. Pass the result to {@code PdfWriteOptions.withHyphenation}. The licences of the patterns are in
 * {@code THIRD-PARTY-NOTICES.md} of the module.
 */
public final class HyphenationLanguages {
    /** Language key and the least characters before and after a break. */
    private record Language(String key, int left, int right) {}

    private static final List<Language> LANGUAGES = List.of(
            new Language("de-1996", 2, 2), new Language("de-1901", 2, 2), new Language("de-CH-1901", 2, 2),
            new Language("en-US", 2, 3), new Language("en-GB", 2, 3), new Language("fr", 2, 2), new Language("es", 2, 2),
            new Language("it", 2, 2), new Language("nl", 2, 2), new Language("pt", 2, 3), new Language("pl", 2, 2),
            new Language("da", 2, 2), new Language("nb", 2, 2), new Language("sk", 2, 3), new Language("lt", 2, 2),
            new Language("et", 2, 3), new Language("uk", 2, 2), new Language("sl", 2, 2), new Language("el-monoton", 1, 1),
            new Language("be", 2, 2), new Language("sq", 2, 2), new Language("gl", 2, 2), new Language("bg", 2, 2),
            new Language("eu", 2, 2));

    /** Regional and short names (lower case) that map to a language of the module. */
    private static final Map<String, String> ALIASES = Map.ofEntries(
            Map.entry("de", "de-1996"), Map.entry("de-de", "de-1996"), Map.entry("de-at", "de-1996"), Map.entry("de-ch", "de-CH-1901"),
            Map.entry("en", "en-US"), Map.entry("fr-fr", "fr"), Map.entry("es-es", "es"), Map.entry("it-it", "it"), Map.entry("nl-nl", "nl"),
            Map.entry("pt-pt", "pt"), Map.entry("pt-br", "pt"), Map.entry("pl-pl", "pl"), Map.entry("da-dk", "da"), Map.entry("nb-no", "nb"),
            Map.entry("no", "nb"), Map.entry("sk-sk", "sk"), Map.entry("lt-lt", "lt"), Map.entry("et-ee", "et"), Map.entry("uk-ua", "uk"),
            Map.entry("sl-si", "sl"), Map.entry("el", "el-monoton"), Map.entry("el-gr", "el-monoton"), Map.entry("be-by", "be"),
            Map.entry("sq-al", "sq"), Map.entry("gl-es", "gl"), Map.entry("bg-bg", "bg"), Map.entry("eu-es", "eu"));

    private static final Map<String, HyphenationPatterns> CACHE = new ConcurrentHashMap<>();

    private static final List<String> AVAILABLE = LANGUAGES.stream().map(Language::key).toList();

    private HyphenationLanguages() {}

    /** The language keys of the module, for example {@code de-1996} and {@code en-US}. */
    public static List<String> available() {
        return AVAILABLE;
    }

    /** Whether patterns exist for the language. Case does not matter; {@code de}, {@code de-DE} and {@code en} name the usual variant. */
    public static boolean isAvailable(String language) {
        return language != null && resolve(language) != null;
    }

    /**
     * Loads the patterns of a language (parsed once, then shared).
     *
     * @throws IllegalArgumentException the language is empty or not part of the module
     */
    public static HyphenationPatterns load(String language) {
        Objects.requireNonNull(language, "language");
        if (language.isBlank()) {
            throw new IllegalArgumentException("The value cannot be an empty string or composed entirely of whitespace.");
        }
        Language key = resolve(language);
        if (key == null) {
            throw new IllegalArgumentException("No hyphenation patterns for '" + language + "'. Available: " + String.join(", ", AVAILABLE) + ".");
        }
        return CACHE.computeIfAbsent(key.key(), ignored -> read(key));
    }

    private static Language resolve(String language) {
        String name = language.strip().replace('_', '-').toLowerCase(Locale.ROOT);
        String alias = ALIASES.getOrDefault(name, name);
        return LANGUAGES.stream().filter(entry -> entry.key().equalsIgnoreCase(alias)).findFirst().orElse(null);
    }

    private static HyphenationPatterns read(Language language) {
        String resource = "hyph-" + language.key().toLowerCase(Locale.ROOT) + ".pat.txt";
        try (InputStream stream = HyphenationLanguages.class.getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("The pattern resource '" + resource + "' is missing.");
            }
            return HyphenationPatterns.parse(new InputStreamReader(stream, StandardCharsets.UTF_8), language.left(), language.right());
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
