package com.maganati.reglet.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.ReadResult;
import com.maganati.reglet.ReadWarning;
import com.maganati.reglet.html.HtmlDocumentWriter;
import com.maganati.reglet.internal.NetFormat;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The PDF reader against the .NET reference (tools/port/dotnet-ref/pdf/reader.cs.example). */
class PdfReaderTest {
    private static String kindName(PdfAnnotationKind kind) {
        return switch (kind) {
            case TEXT -> "Text";
            case HIGHLIGHT -> "Highlight";
            case STAMP -> "Stamp";
            case FREE_TEXT -> "FreeText";
        };
    }

    private static String html(ReadResult result) throws IOException {
        ByteArrayOutputStream html = new ByteArrayOutputStream();
        new HtmlDocumentWriter().write(result.document(), html);
        return Base64.getEncoder().encodeToString(html.toByteArray());
    }

    private static String nullToEmpty(Object value) {
        return value == null ? "" : value.toString();
    }

    static String dump(byte[] bytes) throws IOException {
        StringBuilder dump = new StringBuilder();
        PdfDocumentReader reader = new PdfDocumentReader();
        ReadResult plain = reader.read(new ByteArrayInputStream(bytes));
        for (ReadWarning warning : plain.warnings()) {
            dump.append("!!! ").append(warning.message()).append('\n');
        }
        dump.append("=== html\n").append(html(plain)).append('\n');
        ReadResult recovered = reader.read(new ByteArrayInputStream(bytes), PdfReadOptions.DEFAULT.withRecoverStructure(true).withRecoverFormulas(true));
        for (ReadWarning warning : recovered.warnings()) {
            dump.append("??? ").append(warning.message()).append('\n');
        }
        dump.append("=== recovered\n").append(html(recovered)).append('\n');
        dump.append("=== pages\n").append(Base64.getEncoder().encodeToString(String.join("\u001E", reader.readPageTexts(new ByteArrayInputStream(bytes))).getBytes(StandardCharsets.UTF_8)))
                .append('\n');
        for (PdfAnnotation a : reader.readAnnotations(new ByteArrayInputStream(bytes))) {
            dump.append(("@@@ " + kindName(a.kind()) + " " + a.page() + " " + NetFormat.roundTrip(a.x()) + " " + NetFormat.roundTrip(a.y()) + " " + NetFormat.roundTrip(a.width()) + " "
                    + NetFormat.roundTrip(a.height()) + " " + nullToEmpty(a.content()) + " | " + nullToEmpty(a.author()) + " | " + nullToEmpty(a.subject()) + " | "
                    + nullToEmpty(a.color()) + " | " + nullToEmpty(a.icon())).replace("\n", "\\n")).append('\n');
        }
        DocumentMetadata meta = plain.document().metadata();
        List<String> custom = new ArrayList<>();
        if (meta.customProperties() != null) {
            for (Map.Entry<String, String> entry : meta.customProperties().entrySet()) {
                custom.add(entry.getKey() + "=" + entry.getValue());
            }
        }
        dump.append("=== meta\n").append(nullToEmpty(meta.title())).append('|').append(nullToEmpty(meta.author())).append('|').append(nullToEmpty(meta.subject())).append('|')
                .append(nullToEmpty(meta.creator())).append('|').append(meta.keywords() != null ? String.join(",", meta.keywords()) : "").append('|')
                .append(meta.created() != null ? PdfAWriter.roundTrip(meta.created()) : "").append('|').append(String.join(",", custom)).append('\n');
        return dump.toString();
    }

    @ParameterizedTest
    @ValueSource(strings = {"pdf-sample.net.pdf", "pdf-fonts.net.pdf", "pdf-svg.net.pdf", "read-lo-sample.pdf", "read-lo-word-like.pdf"})
    void readsLikeDotNet(String name) throws IOException {
        byte[] bytes = PdfWriterTest.resource(name);
        String expected = new String(PdfWriterTest.resource(name + ".net.txt"), StandardCharsets.UTF_8);
        String actual = dump(bytes);
        Files.writeString(Path.of("target", name + ".java.txt"), actual);
        String[] left = expected.split("\n", -1);
        String[] right = actual.split("\n", -1);
        for (int i = 0; i < Math.min(left.length, right.length); i++) {
            String a = left[i];
            String b = right[i];
            if (!a.equals(b) && a.length() > 200 && b.length() > 200) {
                // Base64 lines: compare the decoded text for a readable difference.
                a = decodeOrSelf(a);
                b = decodeOrSelf(b);
            }
            assertEquals(a, b, name + " line " + (i + 1));
        }
        assertEquals(left.length, right.length, name + " line count");
    }

    private static String decodeOrSelf(String line) {
        try {
            return new String(Base64.getDecoder().decode(line), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            return line;
        }
    }
}
