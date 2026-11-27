package io.github.mrehder.reglet;

import io.github.mrehder.reglet.internal.NetChar;
import io.github.mrehder.reglet.internal.NetText;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The hyphenation patterns of a language (the Liang algorithm, phase AJ, BJ01). The patterns have the
 * TeX format: letters with digits that give the priority of the position, for example {@code hy3ph} or
 * {@code .ach4}. A position may be broken where the priority is odd. The core library ships no patterns;
 * the caller supplies them, or uses the optional module {@code reglet-hyphenation}. Without patterns the
 * hyphenation does nothing.
 */
public final class HyphenationPatterns implements Cloneable {
    /** A pattern set without patterns (no hyphenation). */
    public static final HyphenationPatterns EMPTY = new HyphenationPatterns();

    // Per pattern length the priorities by letters: a position is looked up, not compared against every pattern.
    private final Map<Integer, Map<String, int[]>> patterns;
    private final int count;
    private int leftMinimum;
    private int rightMinimum;

    private HyphenationPatterns(Map<Integer, Map<String, int[]>> patterns, int count, int leftMinimum, int rightMinimum) {
        this.patterns = patterns;
        this.count = count;
        this.leftMinimum = leftMinimum;
        this.rightMinimum = rightMinimum;
    }

    /** Creates a pattern set without patterns (no hyphenation). */
    public HyphenationPatterns() {
        this(Map.of(), 0, 2, 3);
    }

    /** The number of patterns. */
    public int count() {
        return count;
    }

    /** The least number of characters before a break (TeX: {@code \lefthyphenmin}); the default is 2. */
    public int leftMinimum() {
        return leftMinimum;
    }

    /** Returns a copy with {@link #leftMinimum()} set. */
    public HyphenationPatterns withLeftMinimum(int value) {
        HyphenationPatterns copy = copy();
        copy.leftMinimum = value;
        return copy;
    }

    /** The least number of characters after a break (TeX: {@code \righthyphenmin}); the default is 3. */
    public int rightMinimum() {
        return rightMinimum;
    }

    /** Returns a copy with {@link #rightMinimum()} set. */
    public HyphenationPatterns withRightMinimum(int value) {
        HyphenationPatterns copy = copy();
        copy.rightMinimum = value;
        return copy;
    }

    /** Reads the patterns (one or more per line separated by spaces; {@code %} starts a comment). */
    public static HyphenationPatterns parse(Reader reader) {
        return parse(reader, 2, 3);
    }

    /**
     * Reads the patterns and sets the least number of characters before and after a break.
     *
     * @throws IllegalArgumentException a minimum is below 1
     */
    public static HyphenationPatterns parse(Reader reader, int leftMinimum, int rightMinimum) {
        Objects.requireNonNull(reader, "reader");
        if (leftMinimum < 1 || rightMinimum < 1) {
            throw new IllegalArgumentException("The minimums must be at least 1.");
        }
        Map<Integer, Map<String, int[]>> patterns = new LinkedHashMap<>();
        int count = 0;
        BufferedReader lines = reader instanceof BufferedReader buffered ? buffered : new BufferedReader(reader);
        try {
            for (String line; (line = lines.readLine()) != null; ) {
                int comment = line.indexOf('%');
                if (comment >= 0) {
                    line = line.substring(0, comment);
                }
                for (String token : NetText.splitWhitespace(line)) {
                    Pattern pattern = Pattern.parse(token);
                    if (pattern == null) {
                        continue;
                    }
                    Map<String, int[]> byLetters = patterns.computeIfAbsent(pattern.letters.length(), key -> new HashMap<>());
                    // The same letters twice: both apply, so the higher priority of each position wins.
                    int[] earlier = byLetters.get(pattern.letters);
                    if (earlier != null) {
                        int[] merged = new int[Math.min(earlier.length, pattern.values.length)];
                        for (int i = 0; i < merged.length; i++) {
                            merged[i] = Math.max(earlier[i], pattern.values[i]);
                        }
                        byLetters.put(pattern.letters, merged);
                    } else {
                        byLetters.put(pattern.letters, pattern.values);
                    }
                    count++;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new HyphenationPatterns(patterns, count, leftMinimum, rightMinimum);
    }

    /** Reads the patterns from a text (see {@link #parse(Reader)}). */
    public static HyphenationPatterns parse(String text) {
        return parse(new StringReader(Objects.requireNonNull(text, "text")));
    }

    /** The positions of a word where a break is allowed (the number of characters before the break). */
    public List<Integer> breakPositions(String word) {
        Objects.requireNonNull(word, "word");
        if (count == 0 || word.length() < leftMinimum + rightMinimum) {
            return List.of();
        }
        // The word is surrounded by a point, so that the patterns for the word borders (".ach4") match.
        String padded = "." + lower(word) + ".";
        int[] values = new int[padded.length() + 1];
        for (Map.Entry<Integer, Map<String, int[]>> entry : patterns.entrySet()) {
            int length = entry.getKey();
            Map<String, int[]> byLetters = entry.getValue();
            for (int start = 0; start + length <= padded.length(); start++) {
                int[] priorities = byLetters.get(padded.substring(start, start + length));
                if (priorities == null) {
                    continue;
                }
                for (int index = 0; index <= length; index++) {
                    if (priorities[index] > values[start + index]) {
                        values[start + index] = priorities[index];
                    }
                }
            }
        }
        List<Integer> positions = new ArrayList<>();
        for (int index = 1; index < word.length(); index++) {
            // The position before the character at index: in the padded word the value at index + 1 belongs to it.
            if (values[index + 1] % 2 == 0 || index < leftMinimum || word.length() - index < rightMinimum) {
                continue;
            }
            positions.add(index);
        }
        return positions;
    }

    /** Inserts the soft hyphen (U+00AD) at the positions where a break is allowed. */
    public String apply(String word) {
        List<Integer> positions = breakPositions(word);
        if (positions.isEmpty()) {
            return word;
        }
        StringBuilder builder = new StringBuilder(word.length() + positions.size());
        int next = 0;
        for (int position : positions) {
            builder.append(word, next, position).append('­');
            next = position;
        }
        return builder.append(word, next, word.length()).toString();
    }

    /** Inserts the soft hyphens in a text: every word between letters is hyphenated, the rest stays. */
    public String applyToText(String text) {
        Objects.requireNonNull(text, "text");
        if (count == 0 || text.isEmpty()) {
            return text;
        }
        StringBuilder builder = new StringBuilder(text.length() + 16);
        int index = 0;
        while (index < text.length()) {
            if (!Character.isLetter(text.charAt(index))) {
                builder.append(text.charAt(index++));
                continue;
            }
            int start = index;
            while (index < text.length() && Character.isLetter(text.charAt(index))) {
                index++;
            }
            builder.append(apply(text.substring(start, index)));
        }
        return builder.toString();
    }

    /** Per-character lower case: keeps the length, as .NET {@code ToLowerInvariant} does ("İ" stays one char). */
    private static String lower(String text) {
        char[] chars = text.toCharArray();
        for (int i = 0; i < chars.length; i++) {
            chars[i] = Character.toLowerCase(chars[i]);
        }
        return new String(chars);
    }

    private HyphenationPatterns copy() {
        try {
            return (HyphenationPatterns) super.clone();
        } catch (CloneNotSupportedException e) {
            throw new AssertionError(e);
        }
    }

    /** A pattern: the letters and the priorities of the positions (one more than the letters). */
    private record Pattern(String letters, int[] values) {
        /** Reads a pattern; null when it has no letters. */
        static Pattern parse(String token) {
            StringBuilder letters = new StringBuilder();
            List<Integer> values = new ArrayList<>(List.of(0));
            for (int i = 0; i < token.length(); i++) {
                char character = token.charAt(i);
                if (character >= '0' && character <= '9') {
                    values.set(values.size() - 1, character - '0');
                    continue;
                }
                // As in TeX, every character but a digit belongs to the pattern: a point marks the word border.
                if (NetChar.isWhiteSpace(character)) {
                    continue;
                }
                letters.append(Character.toLowerCase(character));
                values.add(0);
            }
            return letters.isEmpty() ? null : new Pattern(letters.toString(), values.stream().mapToInt(Integer::intValue).toArray());
        }
    }
}
