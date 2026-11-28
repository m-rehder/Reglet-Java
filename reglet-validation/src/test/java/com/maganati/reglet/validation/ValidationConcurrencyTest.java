package com.maganati.reglet.validation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Validations derive their patterns privately: the schema does not grow, and parallel checks agree (C# ValidationChecks). */
class ValidationConcurrencyTest {
    @Test
    void parallelOdfValidationsShareTheSchema() throws IOException {
        byte[] odt = Files.readAllBytes(Path.of("src/test/resources/parity/cases/ok.odt"));
        assertEquals(0, validate(odt));
        int before = OdfSchemas.document("1.3").patterns().count();
        List<Integer> counts = IntStream.range(0, 8).parallel().mapToObj(index -> validate(odt)).toList();
        assertEquals(List.of(0, 0, 0, 0, 0, 0, 0, 0), counts);
        assertEquals(before, OdfSchemas.document("1.3").patterns().count());
    }

    private static int validate(byte[] data) {
        try {
            return new DocumentValidator().validate(new ByteArrayInputStream(data)).issues().size();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }
}
