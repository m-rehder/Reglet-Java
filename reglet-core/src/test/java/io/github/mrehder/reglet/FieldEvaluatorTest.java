package io.github.mrehder.reglet;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** fields.net.txt is the .NET 10 output of FieldEvaluator.Evaluate for every line of fields.txt with the same context. */
class FieldEvaluatorTest {
    private static List<String> lines(String name) throws IOException {
        try (InputStream input = FieldEvaluatorTest.class.getResourceAsStream("/parity/" + name)) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
    }

    @Test
    void matchesDotNet() throws IOException {
        FieldContext context = new FieldContext()
            .withMergeValues(Map.of("Name", "ada lovelace", "COUNT", "12"))
            .withProperties(Map.of("Title", "Report ÄB"))
            .withBookmarks(Map.of("bm", "  hello world"))
            .withNow(OffsetDateTime.of(2026, 3, 9, 7, 5, 4, 0, ZoneOffset.ofHours(1)))
            .withPageNumber(3);
        List<String> actual = new ArrayList<>();
        for (String line : lines("fields.txt")) {
            String value = FieldEvaluator.evaluate(line, context);
            actual.add(value == null ? "<null>" : value);
        }
        assertEquals(lines("fields.net.txt"), actual);
    }
}
