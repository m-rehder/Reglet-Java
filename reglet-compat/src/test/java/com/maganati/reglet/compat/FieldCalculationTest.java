package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.Field;
import com.maganati.reglet.FieldContext;
import com.maganati.reglet.FieldEvaluator;
import com.maganati.reglet.FieldResolver;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.facade.DocumentFormat;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Port of FieldCalculationChecks (AJ02): IF, MERGEFIELD, SEQ, REF, DOCPROPERTY, DOCVARIABLE and DATE. */
class FieldCalculationTest {
    private static String eval(String instruction, FieldContext context) {
        return FieldEvaluator.evaluate(instruction, context);
    }

    private static FieldContext merge(Map<String, String> values) {
        return FieldContext.create(null, null, values, null);
    }

    @Test
    void evaluatesConditionsAndNesting() {
        FieldContext empty = FieldContext.EMPTY;
        assertEquals("yes", eval("IF 1 = 1 \"yes\" \"no\"", empty));
        assertEquals("no", eval("IF 2 > 3 \"yes\" \"no\"", empty));
        assertEquals("same", eval("IF \"a\" = \"A\" \"same\" \"different\"", empty));
        assertEquals("yes", eval("IF 1 <> 2 \"yes\" \"no\"", empty));
        FieldContext country = merge(Map.of("Country", "DE"));
        assertEquals("Hello", eval("IF { MERGEFIELD Country } = \"DE\" \"Hello\" \"Bye\"", country));
        assertEquals("DE", eval("{ MERGEFIELD Country }", country));
        FieldContext hostile = merge(Map.of("Hostile", "a\" = \"a\" \"INJECTED\" \"", "Name", "Bob Ross"));
        assertEquals("no", eval("IF \"{ MERGEFIELD Hostile }\" = \"b\" \"yes\" \"no\"", hostile), "quotes in a value cannot end the operand");
        assertEquals("yes", eval("IF { MERGEFIELD Name } = \"Bob Ross\" \"yes\" \"no\"", hostile));
        assertEquals("no", eval("IF { MERGEFIELD Name } = \"Ada\" \"yes\" \"no\"", hostile));
    }

    @Test
    void evaluatesLookups() {
        FieldContext name = merge(Map.of("Name", "Ada"));
        assertEquals("Ada", eval("MERGEFIELD Name", name));
        assertEquals("Ada", eval("MERGEFIELD name", name));
        assertNull(eval("MERGEFIELD Unknown", name));
        assertEquals("ADA", eval("MERGEFIELD Name \\* Upper", name));
        FieldContext context = FieldContext.create(Map.of("Title", "Report"), Map.of("Version", "2.0"), null, Map.of("Target", "See page 3"));
        assertEquals("Report", eval("DOCPROPERTY Title", context));
        assertEquals("2.0", eval("DOCVARIABLE Version", context));
        assertEquals("See page 3", eval("REF Target", context));
        assertNull(eval("DOCPROPERTY Unknown", context));
        assertNull(eval("UNKNOWNCODE", FieldContext.EMPTY));
        assertNull(eval("PAGE", FieldContext.EMPTY), "PAGE without a page number has no value");
    }

    @Test
    void evaluatesSequencesAndLimits() {
        FieldContext context = new FieldContext(); // C# uses FieldContext.Empty; a fresh one keeps the counters out of other tests
        assertEquals("1", eval("SEQ Figure", context));
        assertEquals("2", eval("SEQ Figure", context));
        assertEquals("III", eval("SEQ Figure \\* ROMAN", context));
        assertEquals("5", eval("SEQ Other \\r 5", context));
        assertEquals("5", eval("SEQ Other \\c", context));
        FieldContext limits = new FieldContext();
        assertEquals("x", eval("{{{QUOTE x}}}", limits));
        assertNull(eval("{".repeat(200_000) + "QUOTE x" + "}".repeat(200_000), limits), "a too deep field cannot be calculated");
        assertEquals("MMMCMXCIX", eval("SEQ A \\r 3999 \\* ROMAN", limits));
        assertEquals("2147483647", eval("SEQ B \\r 2147483647 \\* ROMAN", limits));
        assertEquals("2147483647", eval("SEQ B", limits), "the counter does not overflow");
    }

    @Test
    void evaluatesDates() {
        FieldContext november = new FieldContext().withNow(OffsetDateTime.of(2026, 11, 3, 14, 5, 6, 0, ZoneOffset.UTC));
        assertEquals("2026-11-03", eval("DATE \\@ \"yyyy-MM-dd\"", november));
        assertEquals("03.11.2026 14:05", eval("DATE \\@ \"dd.MM.yyyy HH:mm\"", november));
        FieldContext march = new FieldContext().withNow(OffsetDateTime.of(2026, 3, 4, 14, 5, 6, 0, ZoneOffset.UTC));
        String[][] cases = {{"d.M.yyyy", "4.3.2026"}, {"H:m:s", "14:5:6"}, {"h:mm", "2:05"}, {"hh", "02"}, {"M", "3"}, {"d", "4"}, {"m", "5"}, {"s", "6"},
            {"HH:mm 'Uhr'", "14:05 Uhr"}, {"'d'", "d"}};
        for (String[] item : cases) {
            assertEquals(item[1], eval("DATE \\@ \"" + item[0] + "\"", march), item[0]);
        }
        PortableDocument document = new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new Field("DATE \\@ \"H:mm\""))));
        for (DocumentFormat format : List.of(DocumentFormat.DOCX, DocumentFormat.ODT, DocumentFormat.PDF)) {
            assertTrue(Packages.write(document, format).length > 0, format + ": a one-letter hour picture is written");
        }
    }

    @Test
    void resolvesAndWritesDocuments() {
        PortableDocument document = new PortableDocument(new DocumentMetadata().withTitle("Report"), new Section(List.<Block>of(
                new Paragraph(new Field("DOCPROPERTY Title")), new TableBlock(List.of(new TableRow(new TableCell(List.<Block>of(new Paragraph(new Field("SEQ Figure"))))))))));
        PortableDocument resolved = FieldResolver.resolve(document, FieldContext.fromMetadata(document.metadata()));
        assertEquals("Report", ((Field) ((Paragraph) resolved.sections().get(0).blocks().get(0)).inlines().get(0)).result());
        TableBlock table = (TableBlock) resolved.sections().get(0).blocks().get(1);
        assertEquals("1", ((Field) ((Paragraph) table.rows().get(0).cells().get(0).blocks().get(0)).inlines().get(0)).result(), "a field in a table cell");
        assertNull(((Field) ((Paragraph) document.sections().get(0).blocks().get(0)).inlines().get(0)).result(), "the original stays unchanged");
        PortableDocument title = new PortableDocument(new DocumentMetadata().withTitle("Report"), new Section(new Paragraph(new Field("DOCPROPERTY Title"))));
        String docx = Packages.readText(Packages.write(title, DocumentFormat.DOCX), "word/document.xml");
        assertTrue(docx.contains("DOCPROPERTY Title") && docx.contains("<w:t>Report</w:t>"));
        assertTrue(Packages.readText(Packages.write(title, DocumentFormat.ODT), "content.xml").contains("Report"));
        byte[] pdf = Packages.write(new PortableDocument(new DocumentMetadata(), new Section(new Paragraph(new Field("SEQ Figure")))), DocumentFormat.PDF);
        assertTrue(PdfStreams.decompress(pdf).contains("(1) Tj"));
    }
}
