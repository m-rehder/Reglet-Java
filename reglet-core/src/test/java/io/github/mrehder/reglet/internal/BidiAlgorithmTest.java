package io.github.mrehder.reglet.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * bidi.net.txt: 500 random strings over all bidi classes (explicit controls, isolates, brackets, digits,
 * Hebrew, Arabic, NSM) with the paragraph level, levels, removed flags and visual order of the .NET 10 original.
 */
class BidiAlgorithmTest {
    @Test
    void matchesDotNet() throws IOException {
        List<String> lines;
        try (InputStream input = BidiAlgorithmTest.class.getResourceAsStream("/parity/bidi.net.txt")) {
            lines = new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        List<String> mismatches = new ArrayList<>();
        for (String line : lines) {
            String[] parts = line.split("\\|");
            int[] codePoints = Arrays.stream(parts[0].split(",")).mapToInt(hex -> Integer.parseInt(hex, 16)).toArray();
            int level = Integer.parseInt(parts[1]);
            BidiAlgorithm.Result result = BidiAlgorithm.resolve(codePoints, level);
            String levels = join(result.levels());
            StringBuilder removed = new StringBuilder();
            for (int i = 0; i < result.removed().length; i++) {
                removed.append(i > 0 ? "," : "").append(result.removed()[i] ? 1 : 0);
            }
            String order = Arrays.stream(BidiAlgorithm.reorderVisual(result.levels())).mapToObj(Integer::toString).collect(Collectors.joining(","));
            String actual = parts[0] + "|" + level + "|" + levels + "|" + removed + "|" + order;
            if (!actual.equals(line)) {
                mismatches.add(line + "\n  java: " + actual);
            }
        }
        assertEquals(List.of(), mismatches);
        assertEquals(1, BidiAlgorithm.paragraphLevel(new int[] {0x2067, 'a', 0x2069, 0x05D0}));
    }

    private static String join(byte[] values) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            builder.append(i > 0 ? "," : "").append(values[i]);
        }
        return builder.toString();
    }
}
