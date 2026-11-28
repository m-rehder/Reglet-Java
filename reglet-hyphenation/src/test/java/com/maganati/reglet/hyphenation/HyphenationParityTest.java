package com.maganati.reglet.hyphenation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.HyphenationPatterns;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Every language: pattern count, minimums and the breaks of a word list, as .NET prints them (tools/port/dotnet-ref/hyphenation). */
class HyphenationParityTest {
    @Test
    void matchesDotNet() throws IOException {
        String[] words = resource("words.txt").strip().split("[ \n]+");
        StringBuilder actual = new StringBuilder();
        for (String language : HyphenationLanguages.available()) {
            HyphenationPatterns patterns = HyphenationLanguages.load(language);
            actual.append(language).append(' ').append(patterns.count()).append(' ').append(patterns.leftMinimum()).append(' ').append(patterns.rightMinimum()).append('\n');
            for (String word : words) {
                actual.append("  ").append(word).append(": ")
                        .append(patterns.breakPositions(word).stream().map(String::valueOf).collect(Collectors.joining(","))).append('\n');
            }
        }
        assertEquals(resource("languages.net.txt"), actual.toString());
    }

    private static String resource(String name) throws IOException {
        try (InputStream stream = HyphenationParityTest.class.getResourceAsStream("/parity/" + name)) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
