package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.internal.NetFormat;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Page operations, rewriting and inspection against tools/port/dotnet-ref/pdf/ops.cs.example (same input files, byte-identical output). */
class PdfPageOperationsTest {
    private static ByteArrayInputStream in(String name) throws IOException {
        return new ByteArrayInputStream(PdfWriterTest.resource(name));
    }

    private interface Operation {
        void run(ByteArrayOutputStream output) throws IOException;
    }

    private static void assertSame(String expected, Operation operation) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        operation.run(output);
        assertArrayEquals(PdfWriterTest.resource(expected), output.toByteArray(), expected);
    }

    @Test
    void operationsMatchDotNet() throws IOException {
        assertSame("ops-extract.net.pdf", o -> PdfPageOperations.extract(in("pdf-sample.net.pdf"), 2, 3, o));
        assertSame("ops-pick.net.pdf", o -> PdfPageOperations.extract(in("read-lo-sample.pdf"), List.of(2, 1, 2), o));
        assertSame("ops-merge.net.pdf", o -> PdfPageOperations.merge(List.of(in("pdf-sample.net.pdf"), in("pdf-fonts.net.pdf"), in("read-lo-sample.pdf")), o));
        assertSame("ops-rewrite.net.pdf", o -> PdfRewriter.rewrite(in("pdf-fonts.net.pdf"), o, new DocumentMetadata().withTitle("Neu").withAuthor("Jemand")
                .withLanguage("de-DE").withCreated(OffsetDateTime.of(2026, 11, 28, 8, 0, 0, 0, ZoneOffset.UTC)), null));
        assertSame("ops-plain.net.pdf", o -> PdfRewriter.rewrite(in("read-lo-sample.pdf"), o));
    }

    @Test
    void inspectionMatchesDotNet() throws IOException {
        StringBuilder text = new StringBuilder();
        for (String name : List.of("pdf-sample.net.pdf", "pdf-fonts.net.pdf", "pdf-svg.net.pdf", "read-lo-sample.pdf", "read-lo-word-like.pdf")) {
            for (PdfInspectedPage page : PdfInspection.read(in(name)).pages()) {
                text.append(name).append(' ').append(NetFormat.roundTrip(page.width())).append(' ').append(NetFormat.roundTrip(page.height()));
                for (PdfInspectedFont f : page.fonts()) {
                    text.append(" F:").append(f.baseName()).append('/').append(f.subtype()).append('/').append(f.isEmbedded() ? "True" : "False").append('/')
                            .append(f.isSubset() ? "True" : "False");
                }
                for (PdfInspectedImage i : page.images()) {
                    text.append(" I:").append(i.pixelWidth()).append('x').append(i.pixelHeight());
                }
                text.append('\n');
            }
        }
        assertEquals(new String(PdfWriterTest.resource("ops-inspect.net.txt"), StandardCharsets.UTF_8), text.toString());
    }
}
