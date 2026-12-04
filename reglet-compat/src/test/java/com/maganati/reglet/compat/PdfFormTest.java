package com.maganati.reglet.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.maganati.reglet.Block;
import com.maganati.reglet.DocumentMetadata;
import com.maganati.reglet.FormField;
import com.maganati.reglet.FormFieldKind;
import com.maganati.reglet.HeaderFooter;
import com.maganati.reglet.Length;
import com.maganati.reglet.Paragraph;
import com.maganati.reglet.PortableDocument;
import com.maganati.reglet.Section;
import com.maganati.reglet.TableBlock;
import com.maganati.reglet.TableCell;
import com.maganati.reglet.TableRow;
import com.maganati.reglet.TextRun;
import com.maganati.reglet.WriteResult;
import com.maganati.reglet.WriteWarning;
import com.maganati.reglet.facade.DocumentFormat;
import com.maganati.reglet.facade.DocumentWriter;
import com.maganati.reglet.internal.xml.XElement;
import com.maganati.reglet.pdf.PdfDocumentWriter;
import com.maganati.reglet.pdf.PdfSignatureOptions;
import com.maganati.reglet.pdf.PdfSignatureReader;
import com.maganati.reglet.pdf.PdfWriteOptions;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Port of PdfFormChecks: form fields (ADR-0024), the AcroForm in the PDF and the warnings of DOCX and ODT. */
class PdfFormTest {
    private static Paragraph text(String text) {
        return new Paragraph(new TextRun(text));
    }

    private static PortableDocument document(Block... blocks) {
        return new PortableDocument(new DocumentMetadata(), new Section(List.of(blocks)));
    }

    private record Written(String pdf, List<WriteWarning> warnings) {}

    private static Written write(PortableDocument document) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = new PdfDocumentWriter().write(document, buffer, PdfWriteOptions.DEFAULT);
        return new Written(buffer.toString(StandardCharsets.ISO_8859_1), result.warnings());
    }

    private static String messages(List<WriteWarning> warnings) {
        return warnings.stream().map(WriteWarning::message).collect(Collectors.joining("|"));
    }

    private static List<FormField> fields(List<Block> blocks) {
        return blocks.stream().filter(FormField.class::isInstance).map(FormField.class::cast).toList();
    }

    private static FormField field(List<FormField> fields, String name) {
        return fields.stream().filter(field -> field.name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void rejectsInvalidFields() {
        List<Supplier<FormField>> makers = List.of(
                () -> new FormField(FormFieldKind.TEXT, ""),
                () -> new FormField(FormFieldKind.TEXT, "a.b"),
                () -> new FormField(FormFieldKind.DROP_DOWN, "d"),
                () -> new FormField(FormFieldKind.DROP_DOWN, "d", null, null, List.of()),
                () -> new FormField(FormFieldKind.DROP_DOWN, "d", null, null, List.of("a", "")),
                () -> new FormField(FormFieldKind.TEXT, "t", null, null, List.of("a")),
                () -> new FormField(FormFieldKind.TEXT, "t", Length.ZERO, null, null),
                () -> new FormField(FormFieldKind.DROP_DOWN, "d", null, null, List.of("a")).withValue("b"),
                () -> new FormField(FormFieldKind.TEXT, "t").withMaxLength(0));
        for (Supplier<FormField> make : makers) {
            assertThrows(IllegalArgumentException.class, make::get);
        }
        assertThrows(NullPointerException.class, () -> new FormField(null, "t")); // C#: an undefined enum value
        FormField box = new FormField(FormFieldKind.CHECK_BOX, "c");
        assertTrue(box.width().points() == 12 && box.height().points() == 12, "a check box is 12 pt by default");
        FormField text = new FormField(FormFieldKind.TEXT, "t");
        assertTrue(text.width().points() == 150 && text.height().points() == 20, "a text field is 150 by 20 pt by default");
    }

    @Test
    void writesAcroForm() throws IOException {
        Written written = write(document(text("Form"),
                new FormField(FormFieldKind.TEXT, "name").withValue("Maik").withMaxLength(20).withRequired(true).withToolTip("Your name"),
                new FormField(FormFieldKind.TEXT, "note").withMultiline(true).withReadOnly(true),
                new FormField(FormFieldKind.DROP_DOWN, "country", null, null, List.of("DE", "AT")).withValue("AT"),
                new FormField(FormFieldKind.CHECK_BOX, "agree").withChecked(true),
                new FormField(FormFieldKind.RADIO_BUTTON, "pay").withExportValue("card"),
                new FormField(FormFieldKind.RADIO_BUTTON, "pay").withExportValue("bank").withChecked(true),
                new TableBlock(List.of(new TableRow(new TableCell(new FormField(FormFieldKind.TEXT, "cell")))))));
        String pdf = written.pdf();
        assertTrue(written.warnings().isEmpty(), messages(written.warnings()));
        assertEquals(7, Xml.count(pdf, "/Subtype /Widget"));
        assertTrue(pdf.contains("/AcroForm") && pdf.contains("/DA (/Helv 0 Tf 0 g)") && pdf.contains("/DA (0 g /Helv 10 Tf)"), "AcroForm and fields name Helvetica");
        assertTrue(Xml.count(pdf, "/FT /Tx") == 3 && Xml.count(pdf, "/FT /Ch") == 1);
        assertEquals(2, Xml.count(pdf, "/FT /Btn"), "a check box and the radio group");
        assertTrue(pdf.contains("/T (name)") && pdf.contains("/T (pay)") && pdf.contains("/Kids ["));
        assertTrue(pdf.contains("/V /bank") && pdf.contains("/AS /bank") && pdf.contains("/AS /Off"));
        assertTrue(pdf.contains("/Opt [(DE) (AT) ]") && pdf.contains("/MaxLen 20") && pdf.contains("/TU (Your name)"));
        assertTrue(pdf.contains("/Ff 2 "), "required flag");
    }

    @Test
    void reportsProblems() throws IOException {
        Written written = write(document(new FormField(FormFieldKind.TEXT, "a"), new FormField(FormFieldKind.CHECK_BOX, "a"), new FormField(FormFieldKind.RADIO_BUTTON, "r"),
                new FormField(FormFieldKind.RADIO_BUTTON, "g").withExportValue("x"), new FormField(FormFieldKind.RADIO_BUTTON, "g").withExportValue("x")));
        String messages = messages(written.warnings());
        assertTrue(messages.contains("'a' is used twice"), messages);
        assertTrue(messages.contains("'r' has no export value"), messages);
        assertTrue(messages.contains("value 'x' of 'g' is used twice"), messages);
        assertEquals(2, Xml.count(written.pdf(), "/Subtype /Widget"));
    }

    @Test
    void worksWithSignature() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        new PdfDocumentWriter().write(document(text("x"), new FormField(FormFieldKind.TEXT, "name")), buffer,
                PdfWriteOptions.DEFAULT.withSignature(new PdfSignatureOptions(Internals.certificate(), Internals.key())));
        byte[] bytes = buffer.toByteArray();
        String pdf = new String(bytes, StandardCharsets.ISO_8859_1);
        assertTrue(pdf.contains("/SigFlags 3") && pdf.contains("/FT /Tx"));
        var signatures = PdfSignatureReader.read(bytes);
        assertTrue(signatures.size() == 1 && signatures.get(0).isValid(), signatures.toString());
    }

    private static PortableDocument roundTripDocument(FormField name) {
        return document(text("before"), name,
                new FormField(FormFieldKind.TEXT, "note").withMultiline(true).withValue("one\ntwo").withReadOnly(true),
                new FormField(FormFieldKind.TEXT, "empty"),
                new FormField(FormFieldKind.DROP_DOWN, "country", null, null, List.of("DE", "AT")).withValue("AT"),
                new FormField(FormFieldKind.CHECK_BOX, "agree").withChecked(true),
                new FormField(FormFieldKind.CHECK_BOX, "later"),
                new FormField(FormFieldKind.RADIO_BUTTON, "pay").withExportValue("card"),
                new FormField(FormFieldKind.RADIO_BUTTON, "pay").withExportValue("bank").withChecked(true),
                new TableBlock(List.of(new TableRow(new TableCell(new FormField(FormFieldKind.CHECK_BOX, "cell").withChecked(true))))),
                text("after"));
    }

    private static void checkReadFields(List<Block> read, DocumentFormat format) {
        List<FormField> fields = fields(read);
        assertEquals(8, fields.size(), "eight fields at the top level");
        FormField note = field(fields, "note");
        assertTrue(note.multiline() && note.readOnly() && "one\ntwo".equals(note.value()), note.value());
        assertNull(field(fields, "empty").value(), "a placeholder is not read as the value");
        FormField country = field(fields, "country");
        assertTrue(country.kind() == FormFieldKind.DROP_DOWN && country.options().equals(List.of("DE", "AT")) && "AT".equals(country.value()));
        assertTrue(field(fields, "agree").checked() && !field(fields, "later").checked());
        List<FormField> radios = fields.stream().filter(field -> field.name().equals("pay")).toList();
        assertTrue(radios.size() == 2 && radios.stream().allMatch(field -> field.kind() == FormFieldKind.RADIO_BUTTON) && "card".equals(radios.get(0).exportValue())
                && !radios.get(0).checked() && "bank".equals(radios.get(1).exportValue()) && radios.get(1).checked(), "the radio group");
        assertEquals(2, read.stream().filter(Paragraph.class::isInstance).count(), "only the two real paragraphs remain");
        TableBlock table = (TableBlock) read.stream().filter(TableBlock.class::isInstance).findFirst().orElseThrow();
        List<Block> cell = table.rows().get(0).cells().get(0).blocks();
        assertTrue(cell.size() == 1 && cell.get(0) instanceof FormField inner && inner.name().equals("cell") && inner.checked(), "a control in a table cell");
        List<Block> again = Packages.read(Packages.write(new PortableDocument(new DocumentMetadata(), new Section(read)), format), format).sections().get(0).blocks();
        assertEquals(8, fields(again).size(), "the second round trip keeps the fields");
    }

    @Test
    void roundTripsDocx() throws IOException {
        PortableDocument document = roundTripDocument(new FormField(FormFieldKind.TEXT, "name").withValue("Maik & <Co>").withToolTip("Your name").withFontSize(Length.fromPoints(12)));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, DocumentFormat.DOCX);
        assertEquals(2, result.warnings().stream().filter(warning -> warning.message().contains("radio button")).count(), messages(result.warnings()));
        byte[] bytes = buffer.toByteArray();
        String xml = Packages.readText(bytes, "word/document.xml");
        Xml.parse(xml);
        assertEquals(9, Xml.count(xml, "<w:sdt>"), "nine content controls");
        assertTrue(xml.contains("<w:dropDownList>") && xml.contains("w14:checkbox") && xml.contains("<w:text w:multiLine=\"1\"") && xml.contains("sdtContentLocked")
                && xml.contains("<w:showingPlcHdr"), "control types, lock and placeholder");
        List<Block> read = Packages.read(bytes, DocumentFormat.DOCX).sections().get(0).blocks();
        FormField name = field(fields(read), "name");
        assertTrue(name.kind() == FormFieldKind.TEXT && "Maik & <Co>".equals(name.value()) && "Your name".equals(name.toolTip()) && name.fontSize() != null
                && name.fontSize().points() == 12);
        checkReadFields(read, DocumentFormat.DOCX);
        // A date control and a control without type stay text.
        XElement date = Xml.parse("<w:sdt xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:sdtPr><w:date/></w:sdtPr>"
                + "<w:sdtContent><w:r><w:t>2026-11-17</w:t></w:r></w:sdtContent></w:sdt>");
        assertNull(Internals.call("com.maganati.reglet.docx.DocxFormControls", "tryRead", date), "a date control is not a form field");
    }

    @Test
    void roundTripsOdt() throws IOException {
        PortableDocument document = roundTripDocument(new FormField(FormFieldKind.TEXT, "name", Length.fromCentimeters(5), Length.fromCentimeters(0.8), null)
                .withValue("Maik & <Co>").withToolTip("Your name").withMaxLength(30));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        WriteResult result = DocumentWriter.write(document, buffer, DocumentFormat.ODT);
        assertTrue(!result.hasWarnings(), messages(result.warnings()));
        byte[] bytes = buffer.toByteArray();
        String xml = Packages.readText(bytes, "content.xml");
        Xml.parse(xml);
        assertTrue(xml.contains("<office:forms") && Xml.count(xml, "<draw:control ") == 9, "forms and nine placements");
        assertTrue(xml.contains("<form:textarea") && xml.contains("<form:listbox") && xml.contains("<form:checkbox") && xml.contains("<form:radio"));
        List<Block> read = Packages.read(bytes, DocumentFormat.ODT).sections().get(0).blocks();
        FormField name = field(fields(read), "name");
        assertTrue("Maik & <Co>".equals(name.value()) && "Your name".equals(name.toolTip()) && Integer.valueOf(30).equals(name.maxLength()));
        assertEquals(Length.fromCentimeters(5).points(), name.width().points(), 0.5);
        assertEquals(Length.fromCentimeters(0.8).points(), name.height().points(), 0.5);
        checkReadFields(read, DocumentFormat.ODT);
    }

    /** LibreOffice reads a text area as one line unless it says MultiLine, and saves it as form:text with line breaks or the property. */
    @Test
    void readsLibreOfficeMultiline() {
        byte[] source = Packages.write(document(new FormField(FormFieldKind.TEXT, "note").withMultiline(true).withValue("a\nb")), DocumentFormat.ODT);
        assertTrue(Packages.readText(source, "content.xml").contains("form:property-name=\"MultiLine\""), "a text area carries MultiLine for LibreOffice");
        FormField broken = patchedTextArea(source, " form:current-value=\"a&#10;b\"/>");
        assertTrue(broken.multiline() && "a\nb".equals(broken.value()), "A form:text with a line break in the value is a multi-line field.");
        FormField marked = patchedTextArea(source, " form:current-value=\"ab\"><form:properties><form:property form:property-name=\"MultiLine\" office:value-type=\"boolean\""
                + " office:boolean-value=\"true\"/></form:properties></form:text>");
        assertTrue(marked.multiline() && "ab".equals(marked.value()), "A form:text with the MultiLine property is a multi-line field.");
    }

    /** The text area of {@code source} as a form:text with its attributes, then {@code replacement}, read back. */
    private static FormField patchedTextArea(byte[] source, String replacement) {
        String data = Packages.readText(source, "content.xml");
        int start = data.indexOf("<form:textarea");
        int end = data.indexOf("</form:textarea>") + "</form:textarea>".length();
        String element = data.substring(start, end);
        String attributes = "<form:text" + element.substring("<form:textarea".length(), element.indexOf('>'));
        data = data.substring(0, start) + attributes + replacement + data.substring(end);
        List<FormField> fields = fields(Packages.read(Packages.replacePart(source, "content.xml", data), DocumentFormat.ODT).sections().get(0).blocks());
        assertEquals(1, fields.size());
        return fields.get(0);
    }

    @Test
    void odtBandsReport() throws IOException {
        WriteResult reported = DocumentWriter.write(document(new FormField(FormFieldKind.TEXT, "r").withRequired(true)), new ByteArrayOutputStream(), DocumentFormat.ODT);
        assertTrue(reported.warnings().stream().anyMatch(warning -> warning.message().contains("'Required' and 'FontSize' of the form field 'r'")), messages(reported.warnings()));
        PortableDocument document = new PortableDocument(new DocumentMetadata(),
                new Section(text("body")).withHeader(new HeaderFooter(List.<Block>of(new FormField(FormFieldKind.TEXT, "h")))));
        WriteResult result = DocumentWriter.write(document, new ByteArrayOutputStream(), DocumentFormat.ODT);
        assertTrue(result.warnings().stream().anyMatch(warning -> warning.message().contains("form fields in the header")), messages(result.warnings()));
    }
}
