package com.maganati.reglet.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** cells.net.txt: culture, code, value and the .NET 10 result of the internal CellFormatter.Format (with ICU). */
class CellFormatterTest {
    @Test
    void matchesDotNet() throws IOException {
        List<String> lines;
        try (InputStream input = CellFormatterTest.class.getResourceAsStream("/parity/cells.net.txt")) {
            lines = new String(input.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
        }
        List<String> mismatches = new ArrayList<>();
        for (String line : lines) {
            String[] parts = line.split("\t", -1);
            Locale locale = Locale.forLanguageTag(parts[0]);
            String code = parts[1].isEmpty() ? null : parts[1];
            Object value;
            if (parts[2].startsWith("S:")) {
                value = parts[2].substring(2);
            } else if (parts[2].startsWith("B:")) {
                value = Boolean.parseBoolean(parts[2].substring(2));
            } else if (parts[2].startsWith("D:")) {
                value = LocalDateTime.parse(parts[2].substring(2));
            } else {
                value = Double.parseDouble(parts[2]);
            }
            String actual = CellFormatter.format(value, code, locale);
            if (!actual.equals(parts[3])) {
                mismatches.add(parts[0] + " | " + parts[1] + " | " + parts[2] + " | .NET [" + parts[3] + "] Java [" + actual + "]");
            }
        }
        assertEquals(List.of(), mismatches, mismatches.size() + " of " + lines.size());
    }

    /** Audit 6 (results of .NET at 34eac9c): fixed denominators of several digits, a quoted or escaped slash is no fraction. */
    @Test
    void fixedDenominatorsAndQuotedSlashes() {
        String[][] cases = {
            {"# ?/100", "1234.567", "1234 57/100"}, {"0 ?/16", "1234.567", "1234 9/16"}, {"# ?/10", "0.5", " 5/10"},
            {"# ?/1000", "1234.567", "1234 567/1000"}, {"0\\/0", "1234", "123/4"}, {"#\"/\"#", "1234", "123/4"},
        };
        for (String[] item : cases) {
            assertEquals(item[2], CellFormatter.format(Double.parseDouble(item[1]), item[0], Locale.ROOT), item[0]);
        }
    }
}
