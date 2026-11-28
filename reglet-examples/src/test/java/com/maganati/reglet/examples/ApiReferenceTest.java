package com.maganati.reglet.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.spi.ToolProvider;
import org.junit.jupiter.api.Test;

/**
 * {@code docs/api-reference.md} is the output of {@link ApiReference} for the current sources. With
 * {@code -Dapi.write=true} the test writes the file instead of comparing it.
 */
class ApiReferenceTest {
    @Test
    void referenceIsUpToDate() throws IOException {
        Path generated = Path.of("target", "api-reference.md");
        Files.createDirectories(generated.getParent());
        List<String> arguments = new ArrayList<>();
        StringBuilder modules = new StringBuilder();
        for (String[] module : ApiReference.MODULES) {
            arguments.add("--module-source-path");
            arguments.add(module[1] + "=" + Path.of("..", module[0], "src", "main", "java"));
            modules.append(modules.isEmpty() ? "" : ",").append(module[1]);
        }
        arguments.addAll(List.of("--module", modules.toString(), "-doclet", ApiReference.class.getName(),
            "-docletpath", Path.of("target", "test-classes").toString(), "-quiet", "--output", generated.toString()));

        StringWriter log = new StringWriter();
        int exit = ToolProvider.findFirst("javadoc").orElseThrow()
            .run(new PrintWriter(log), new PrintWriter(log), arguments.toArray(String[]::new));
        assertEquals(0, exit, "javadoc failed:\n" + log);

        String text = Files.readString(generated, StandardCharsets.UTF_8);
        assertTrue(text.contains("#### DocumentWriter"), "the reference lists the facade");
        Path target = Path.of("..", "docs", "api-reference.md");
        if (Boolean.getBoolean("api.write")) {
            Files.writeString(target, text, StandardCharsets.UTF_8);
            return;
        }
        String current = Files.exists(target) ? Files.readString(target, StandardCharsets.UTF_8) : "";
        assertTrue(current.equals(text), "docs/api-reference.md is out of date; regenerate it with -Dapi.write=true (see its header). New version: " + generated);
    }
}
