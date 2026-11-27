package io.github.mrehder.reglet.fonts;

import io.github.mrehder.reglet.DocumentValidationException;
import io.github.mrehder.reglet.FontException;
import io.github.mrehder.reglet.UnsupportedFeatureException;
import io.github.mrehder.reglet.fonts.internal.TrueTypeFont;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * An immutable collection of caller-provided fonts, grouped by family and style (normal, bold, italic, bold-italic).
 * Family names are compared case-insensitively; the empty name stands for the default font of text without its own
 * family. Every change yields a new collection.
 *
 * <pre>{@code
 * FontCollection fonts = FontCollection.EMPTY
 *     .add(FontFace.loadFile(Path.of("NotoSans-Regular.ttf")))
 *     .add(FontFace.loadFile(Path.of("NotoSans-Bold.ttf")))
 *     .addDefault(FontFace.loadFile(Path.of("NotoSans-Regular.ttf")));
 * }</pre>
 */
public final class FontCollection {
    /** An empty collection. */
    public static final FontCollection EMPTY = new FontCollection(new TreeMap<>(String.CASE_INSENSITIVE_ORDER), List.of());

    /** Faces per family, indexed by {@link #slot}; the map is never changed after construction. */
    private final Map<String, FontFace[]> families;
    private final List<String> fallbacks;

    private FontCollection(Map<String, FontFace[]> families, List<String> fallbacks) {
        this.families = families;
        this.fallbacks = fallbacks;
    }

    private static int slot(boolean bold, boolean italic) {
        return (bold ? 2 : 0) + (italic ? 1 : 0);
    }

    private static TreeMap<String, FontFace[]> copy(Map<String, FontFace[]> families) {
        TreeMap<String, FontFace[]> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        result.putAll(families);
        return result;
    }

    /** The family names of the collection, sorted case-insensitively (the empty name stands for the default font). */
    public Set<String> families() {
        return Collections.unmodifiableSet(families.keySet());
    }

    /**
     * The fallback families in the order they were added ({@link #addFallback(FontFace)}): for a character the requested
     * font does not have, the PDF takes the first of them that has it, as Word falls back to a font of the character's
     * script.
     */
    public List<String> fallbackFamilies() {
        return fallbacks;
    }

    /** Number of styles across all families. */
    public int count() {
        int count = 0;
        for (FontFace[] faces : families.values()) {
            for (FontFace face : faces) {
                count += face != null ? 1 : 0;
            }
        }
        return count;
    }

    /**
     * Loads all {@code .ttf} files and every font of the {@code .ttc} collections of a directory (non-recursive) under
     * their family name.
     *
     * @throws FontException a file is corrupted, or two files use the same style
     */
    public static FontCollection fromDirectory(Path directory) {
        Objects.requireNonNull(directory, "directory");

        List<Path> files;
        try {
            files = fontFiles(directory, 1);
        } catch (IOException | UncheckedIOException | SecurityException exception) {
            throw new FontException("The font directory could not be read.", exception);
        }

        FontCollection collection = EMPTY;
        for (Path file : files) {
            for (FontFace face : FontFace.loadCollectionFile(file)) {
                collection = collection.add(face);
            }
        }

        return collection;
    }

    /**
     * Loads the installed TrueType fonts from the standard font directories of the platform. Files that are not
     * TrueType outlines, are corrupted or repeat an existing family/style are skipped; directories that cannot be read
     * are ignored.
     */
    public static FontCollection fromSystem() {
        return fromDirectories(systemFontDirectories());
    }

    static FontCollection fromDirectories(List<String> directories) {
        Objects.requireNonNull(directories, "directories");
        // Distinct case-insensitively (the first spelling stays), then ordinal order.
        Set<String> distinct = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        List<String> paths = new ArrayList<>();
        for (String path : directories) {
            if (path != null && !path.isBlank() && distinct.add(path)) {
                paths.add(path);
            }
        }
        Collections.sort(paths);

        FontCollection collection = EMPTY;
        for (String directory : paths) {
            List<Path> files;
            try {
                files = fontFiles(Path.of(directory), Integer.MAX_VALUE);
            } catch (IOException | UncheckedIOException | SecurityException | InvalidPathException exception) {
                continue;
            }

            for (Path file : files) {
                List<byte[]> members;
                try {
                    members = TrueTypeFont.collectionMembers(Files.readAllBytes(file));
                } catch (FontException | IOException | SecurityException exception) {
                    continue;
                }

                for (byte[] member : members) {
                    try {
                        collection = collection.add(FontFace.load(member));
                    } catch (FontException | UnsupportedFeatureException | DocumentValidationException exception) {
                        // A system directory may contain CFF outlines, broken files or a second file for an already
                        // loaded family/style: that font is skipped, the others stay.
                    }
                }
            }
        }

        return collection;
    }

    /** The {@code .ttf} and {@code .ttc} files of a directory, sorted so the result does not depend on the file system order. */
    private static List<Path> fontFiles(Path directory, int depth) throws IOException {
        List<String> files = new ArrayList<>();
        // The extension is matched case-insensitively (".TTF" too).
        try (Stream<Path> walk = Files.walk(directory, depth)) {
            walk.filter(Files::isRegularFile).map(Path::toString).filter(name -> {
                String lower = name.toLowerCase(Locale.ROOT);
                return lower.endsWith(".ttf") || lower.endsWith(".ttc");
            }).forEach(files::add);
        }
        Collections.sort(files);
        return files.stream().map(Path::of).toList();
    }

    private static List<String> systemFontDirectories() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", "");
        if (os.startsWith("windows")) {
            List<String> result = new ArrayList<>();
            String windows = System.getenv("WINDIR");
            if (windows != null && !windows.isEmpty()) {
                result.add(Path.of(windows, "Fonts").toString());
            }
            String local = System.getenv("LOCALAPPDATA");
            if (local != null && !local.isEmpty()) {
                result.add(Path.of(local, "Microsoft", "Windows", "Fonts").toString());
            }
            return result;
        }

        if (os.startsWith("mac")) {
            return List.of("/System/Library/Fonts", "/Library/Fonts", Path.of(home, "Library", "Fonts").toString());
        }

        return List.of("/usr/share/fonts", "/usr/local/share/fonts", Path.of(home, ".fonts").toString(),
                Path.of(home, ".local", "share", "fonts").toString());
    }

    /**
     * Adds a style under its own family name.
     *
     * @throws DocumentValidationException the style is already taken in the family
     */
    public FontCollection add(FontFace face) {
        Objects.requireNonNull(face, "face");
        return add(face.familyName(), face);
    }

    /**
     * Adds a style under a freely chosen family name (e.g. the name used in the document).
     *
     * @throws DocumentValidationException the style is already taken in the family
     */
    public FontCollection add(String family, FontFace face) {
        Objects.requireNonNull(face, "face");
        return add(family, face, face.isBold(), face.isItalic());
    }

    /**
     * Adds a style with an explicitly specified style, for example when the information in the font file does not
     * match.
     *
     * @throws DocumentValidationException the style is already taken in the family
     */
    public FontCollection add(String family, FontFace face, boolean bold, boolean italic) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(face, "face");

        FontFace[] existing = families.get(family);
        FontFace[] updated = existing != null ? existing.clone() : new FontFace[4];
        if (updated[slot(bold, italic)] != null) {
            throw new DocumentValidationException(
                    "The family '" + family + "' already has a style " + styleText(bold, italic) + ".", "face");
        }
        updated[slot(bold, italic)] = face;

        TreeMap<String, FontFace[]> result = copy(families);
        result.put(family, updated);
        return new FontCollection(result, fallbacks);
    }

    /** Internal API: a collection with only the faces that satisfy {@code predicate}. */
    public FontCollection where(Predicate<FontFace> predicate) {
        Objects.requireNonNull(predicate, "predicate");

        TreeMap<String, FontFace[]> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Map.Entry<String, FontFace[]> entry : families.entrySet()) {
            FontFace[] kept = new FontFace[4];
            boolean any = false;
            for (int slot = 0; slot < 4; slot++) {
                FontFace face = entry.getValue()[slot];
                if (face != null && predicate.test(face)) {
                    kept[slot] = face;
                    any = true;
                }
            }
            if (any) {
                result.put(entry.getKey(), kept);
            }
        }

        return new FontCollection(result, fallbacks.stream().filter(result::containsKey).toList());
    }

    /**
     * Adds a style under its own family name and makes the family a fallback ({@link #fallbackFamilies()}), for example
     * a Japanese or Chinese font for text whose font has no East Asian characters. Adding a further style of a family
     * that is a fallback already keeps its place.
     *
     * @throws DocumentValidationException the style is already taken in the family
     */
    public FontCollection addFallback(FontFace face) {
        Objects.requireNonNull(face, "face");
        FontCollection added = add(face);
        if (fallbacks.stream().anyMatch(name -> name.equalsIgnoreCase(face.familyName()))) {
            return added;
        }
        List<String> result = new ArrayList<>(fallbacks);
        result.add(face.familyName());
        return new FontCollection(added.families, List.copyOf(result));
    }

    /**
     * Sets the default font for text without its own family (family name "").
     *
     * @throws DocumentValidationException the style is already taken
     */
    public FontCollection addDefault(FontFace face) {
        return add("", face);
    }

    /** Whether the family is contained in the collection. */
    public boolean contains(String family) {
        Objects.requireNonNull(family, "family");
        return families.containsKey(family);
    }

    /** The styles of a family in the order normal, italic, bold, bold-italic (empty if the family is missing). */
    public List<FontFace> faces(String family) {
        Objects.requireNonNull(family, "family");
        FontFace[] faces = families.get(family);
        if (faces == null) {
            return List.of();
        }
        List<FontFace> result = new ArrayList<>(4);
        for (FontFace face : faces) {
            if (face != null) {
                result.add(face);
            }
        }
        return List.copyOf(result);
    }

    /**
     * Chooses the best style of a family. Order: exact style; for bold-italic first bold, then italic; then normal;
     * finally any style of the family. Missing attributes are marked as synthetic in the result.
     *
     * @param family family name; {@code null} or empty for the default font
     * @param bold bold requested
     * @param italic italic requested
     * @return the selection, or {@code null} if the family is missing
     */
    public FontMatch match(String family, boolean bold, boolean italic) {
        FontFace[] faces = families.get(family != null ? family : "");
        if (faces == null) {
            return null;
        }

        boolean[][] preferences = {
            {bold, italic},
            {bold, false},
            {false, italic},
            {false, false},
            {true, false},
            {false, true},
            {true, true},
        };

        for (boolean[] preference : preferences) {
            FontFace face = faces[slot(preference[0], preference[1])];
            if (face != null) {
                return new FontMatch(face, bold && !preference[0], italic && !preference[1]);
            }
        }

        return null;
    }

    private static String styleText(boolean bold, boolean italic) {
        if (bold) {
            return italic ? "bold italic" : "bold";
        }
        return italic ? "italic" : "normal";
    }
}
