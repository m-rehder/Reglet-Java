package com.maganati.reglet.examples;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Runs the whole gallery: every file is validated and read back by the runner; here the spot checks of build/run-examples.sh. */
class GalleryTest {
    @Test
    void runsEveryExample(@TempDir Path output) throws IOException {
        assertEquals(0, Gallery.run(new String[] {"--out", output.toString()}, Gallery.all()));
        for (String file : List.of("basics-hello-world.docx", "basics-hello-world.odt", "basics-hello-world.pdf", "basics-one-model-four-formats.html",
            "showcase-invoice.pdf", "showcase-report.docx", "showcase-business-letter.odt", "pdf-digital-signature.pdf",
            "workbooks-calculation.xlsx", "workbooks-open-document-spreadsheet.ods", "layout-positioned-area.pdf", "validation-validate-files.txt")) {
            assertTrue(Files.isRegularFile(output.resolve(file)), file);
        }
        assertTrue(Files.readString(output.resolve("validation-validate-files.txt")).contains("broken.docx: DOCX, not valid"),
            "The planted fault is found.");
    }

    @Test
    void namesAreUnique() {
        assertEquals(Gallery.all().size(), new HashSet<>(Gallery.all().stream().map(Example::fileName).toList()).size());
    }
}
